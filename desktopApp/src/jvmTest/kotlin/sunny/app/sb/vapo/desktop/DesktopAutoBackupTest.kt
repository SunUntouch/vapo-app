package sunny.app.sb.vapo.desktop

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.Backup
import sunny.app.sb.vapo.app.BackupSource
import sunny.app.sb.vapo.app.HistorySync
import sunny.app.sb.vapo.app.TutorialSettings
import sunny.app.sb.vapo.app.withSync
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.storage.FileTextStore
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.storage.writeTo
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRepository

/** The automatic backup into a folder on the PC (inbox/vapo-app#116). */
class DesktopAutoBackupTest {

    private val root: File = Files.createTempDirectory("vapo-autobackup").toFile()
    private val target = File(root, "Nextcloud").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val settings = SettingsRepository(FileTextStore(File(root, "data").apply { mkdirs() }), scope)
    private val messages = mutableListOf<AppMessage>()

    /** 2026-12-22 12:00 local-ish; the tests only need a fixed day. */
    private var now = 1_766_404_800_000L

    private val runner = DesktopAutoBackup(
        scope, CompletableDeferred(Unit), settings,
        createBackup = { at, current -> Backup.create(at, current, emptyList(), sessions = null) },
        report = { messages += it },
        clock = { now },
    )

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        root.deleteRecursively()
    }

    private fun switchOn(folder: File) {
        settings.update { it.copy(autoBackup = it.autoBackup.copy(enabled = true)) }
        runner.setFolder(folder)
    }

    private fun json(text: String) = JsonText(Json, String.serializer(), text)

    private suspend fun FileBackupFolder.content(name: String): String = assertNotNull(open(name)).decode(Json, String.serializer())

    @Test
    fun folderListsReadsWritesAndDeletes() = runBlocking {
        val folder = FileBackupFolder(target)
        assertEquals(8L, folder.write("a.json", json("äöü")))
        assertEquals(mapOf("a.json" to 8L), folder.list())
        assertEquals("äöü", folder.content("a.json"))
        assertNull(folder.open("missing.json"))
        folder.copy("a.json", "b.json")
        assertEquals("äöü", folder.content("b.json"))
        folder.delete("a.json")
        folder.delete("b.json")
        assertEquals(emptyMap(), folder.list())
    }

    /** The app can end in the middle of a write to a slow network folder: the good file of the day has to survive that. */
    @Test
    fun anUnfinishedWriteLeavesTheOldFileUntouched() = runBlocking {
        val folder = FileBackupFolder(target)
        folder.write("vapo-a.json", json("good"))
        // A folder with content in the place of the temporary file: writing it fails
        val inTheWay = File(target, "~vapo-a.json.tmp/x").apply { mkdirs() }
        assertFailsWith<IOException> { folder.write("vapo-a.json", json("new")) }
        assertEquals("good", folder.content("vapo-a.json"))
        inTheWay.parentFile.deleteRecursively()
        folder.write("vapo-a.json", json("new"))
        assertEquals("new", folder.content("vapo-a.json"))
        assertEquals(listOf("vapo-a.json"), target.list()?.toList())
    }

    /** The text is made while it is written: when the memory ends halfway, half a file is on the disk already (inbox/vapo-app#151). */
    @Test
    fun aTextThatCannotBeMadeToTheEndLeavesTheOldFileUntouched() = runBlocking {
        val halfway = object : AbstractList<String>() {
            override val size = 200_000
            override fun get(index: Int): String = if (index < 100_000) "0123456789" else throw OutOfMemoryError("stands for a full memory")
        }
        val text = JsonText(Json, ListSerializer(String.serializer()), halfway)
        val folder = FileBackupFolder(target)
        folder.write("vapo-a.json", json("good"))
        assertFailsWith<OutOfMemoryError> { folder.write("vapo-a.json", text) }
        assertEquals("good", folder.content("vapo-a.json"))
        // The same for a file chosen in the "save as" dialog
        assertFalse(FileTransfer.write(File(target, "vapo-a.json")) { text.writeTo(it) })
        assertEquals("good", folder.content("vapo-a.json"))
        assertEquals(listOf("vapo-a.json"), target.list()?.toList())
        assertTrue(FileTransfer.write(File(target, "vapo-a.json")) { json("new").writeTo(it) })
        assertEquals("new", folder.content("vapo-a.json"))
    }

    @Test
    fun temporaryFilesAreNotListedAndOldOnesAreRemoved() = runBlocking {
        val leftOver = File(target, "~vapo-old.json.tmp").apply { writeText("half") }
        leftOver.setLastModified(System.currentTimeMillis() - 2 * 60 * 60 * 1_000L)
        val ofAnotherPc = File(target, "~vapo-other.json.tmp").apply { writeText("half") }
        val folder = FileBackupFolder(target)
        assertEquals(emptyMap(), folder.list())
        folder.write("vapo-a.json", json("x"))
        assertFalse(leftOver.exists())
        assertTrue(ofAnotherPc.exists(), "it may be writing right now")
    }

    @Test
    fun firstRunWritesTheDayFileAndASecondUnchangedRunDoesNot() = runBlocking {
        switchOn(target)
        runner.run("start", force = false)
        val name = Backup.fileName(now, BackupSource.Desktop)
        val file = File(target, name)
        val written = assertNotNull(Backup.parse(file.readText()))
        assertEquals(now, written.createdAt)
        assertEquals(now, settings.settings.value.autoBackup.lastAt)
        // Same content later the same day: nothing is written (the file keeps the first time stamp)
        now += 60_000
        runner.run("session", force = false)
        assertEquals(now - 60_000, Backup.parse(file.readText())?.createdAt)
        assertEquals(emptyList(), messages)
    }

    /**
     * The session being recorded is stored every minute, but only its end is a reason to write and upload the backup. An app that
     * is killed before that catches up at the next start (inbox/vapo-app#142, F11).
     */
    @Test
    fun aRunningSessionIsBackedUpWhenItEndsOrAtTheNextStart() = runBlocking {
        val file = File(target, Backup.fileName(now, BackupSource.Desktop))
        val store = FileTextStore(File(root, "data"))
        val sessions = SessionRepository(store, scope).apply { load() }
        var running: String? = "s"
        fun runner(repo: SessionRepository) = DesktopAutoBackup(
            scope, CompletableDeferred(Unit), settings, report = { messages += it }, runningId = { running }, clock = { now },
            createBackup = { at, current -> Backup.create(at, current, emptyList(), repo) },
        )
        switchOn(target)
        val before = runner(sessions).apply { run("start", force = false) }
        fun written() = assertNotNull(Backup.parse(file.readText()))
        val first = written()
        for (minute in 1..5)
        {
            now += 60_000
            sessions.save(sessionOf("s", now - minute * 60_000L, minute * 60))
            before.run("background", force = false)
        }
        assertEquals(first, written(), "nothing but the running session has changed")
        // "Back up now" holds what there is so far, and the end is written after it all the same
        before.run("now", force = true)
        assertEquals(300, written().sessions.single().stats.durationSec)
        running = null
        now += 1_000
        before.run("session", force = false)
        assertEquals(now, written().createdAt)

        // Killed while the next one runs: no run after the last save
        running = "t"
        sessions.save(sessionOf("t", now, 60))
        before.run("background", force = false)
        assertEquals(listOf("s"), written().sessions.map { it.id })
        assertTrue(sessions.flush())
        running = null
        now += 1_000
        runner(SessionRepository(store, scope).apply { load() }).run("start", force = false)
        assertEquals(setOf("s", "t"), written().sessions.map { it.id }.toSet())
        assertEquals(60, written().curves.first { it.id == "t" }.durationSec)
    }

    private fun sessionOf(id: String, startedAt: Long, seconds: Int) = Session(
        id, "AA:BB", "Volcano", DeviceModel.VolcanoHybrid, startedAt, startedAt + seconds * 1_000L,
        samples = (0..seconds step 10).map { Sample(it, 180.0, 180.0, heater = true) },
    )

    @Test
    fun backupNowAlwaysWritesAndReports() = runBlocking {
        switchOn(target)
        runner.run("start", force = false)
        now += 60_000
        runner.run("now", force = true)
        val name = Backup.fileName(now, BackupSource.Desktop)
        assertEquals(now, Backup.parse(File(target, name).readText())?.createdAt)
        assertEquals(listOf<AppMessage>(AppMessage.AutoBackupWritten(name)), messages)
    }

    @Test
    fun missingFolderSetsTheErrorAndReportsItOnce() = runBlocking {
        switchOn(File(root, "gone"))
        runner.run("start", force = false)
        assertNotNull(settings.settings.value.autoBackup.lastError)
        runner.run("session", force = false)
        assertEquals(1, messages.count { it is AppMessage.AutoBackupFailed })
        // Once the folder is there, the next run works and clears the error
        File(root, "gone").mkdirs()
        runner.run("session", force = false)
        assertNull(settings.settings.value.autoBackup.lastError)
    }

    /** History or workflows that could not be read are missing in the app, not gone: today's good backup must stay (#138). */
    @Test
    fun noBackupWhileDataIsUnreadable() = runBlocking {
        switchOn(target)
        var complete = false
        val guarded = DesktopAutoBackup(
            scope, CompletableDeferred(Unit), settings,
            createBackup = { at, current -> Backup.create(at, current, emptyList(), sessions = null) },
            report = { messages += it },
            dataComplete = { complete },
            clock = { now },
        )
        guarded.run("start", force = false)
        assertEquals(emptyList(), messages, "the app has told it already")
        guarded.run("now", force = true)
        assertEquals(1, messages.count { it is AppMessage.AutoBackupFailed })
        assertEquals(emptyList(), target.list().orEmpty().toList())
        complete = true
        guarded.run("now", force = true)
        assertEquals(1, target.list().orEmpty().size)
    }

    /** A backup in the middle of a restore would miss curves that are not written yet (inbox/vapo-app#139). */
    @Test
    fun noBackupUntilARestoreIsComplete() = runBlocking {
        switchOn(target)
        val restoring = MutableStateFlow(true)
        // Unconfined: start() listens and has skipped its own run when it returns
        val guarded = DesktopAutoBackup(
            scope + Dispatchers.Unconfined, CompletableDeferred(Unit), settings,
            createBackup = { at, current -> Backup.create(at, current, emptyList(), sessions = null) },
            report = { messages += it }, restoring = restoring, clock = { now },
        )
        guarded.runOnClose()
        assertEquals(emptyList(), target.list().orEmpty().toList())
        guarded.start(emptyFlow())
        restoring.value = false
        withTimeout(10_000) {
            while (target.list().isNullOrEmpty())
                delay(20)
        }
    }

    /** An unreadable curve must neither end the app nor keep its window from closing (inbox/vapo-app#139). */
    @Test
    fun aBackupThatCannotBeMadeIsAFailedRun() = runBlocking {
        switchOn(target)
        val failing = DesktopAutoBackup(
            scope, CompletableDeferred(Unit), settings,
            createBackup = { _, _ -> error("curve in use") },
            report = { messages += it }, clock = { now },
        )
        failing.runOnClose()
        assertEquals("curve in use", settings.settings.value.autoBackup.lastError)
        assertEquals(1, messages.count { it is AppMessage.AutoBackupFailed })
        assertEquals(emptyList(), target.list().orEmpty().toList())
    }

    /** With the sync on, the phone's backup is read first and the own file already holds the result (#123). */
    @Test
    fun theSyncReadsThePhonesFileBeforeWritingTheOwnOne() = runBlocking {
        val store = FileTextStore(File(root, "synced").apply { mkdirs() })
        val workflows = WorkflowRepository(store, scope, defaults = { emptyList() }, clock = { now })
        val sessions = SessionRepository(store, scope, clock = { now })
        workflows.load()
        sessions.load()
        var tour = true
        val synced = DesktopAutoBackup(
            scope, CompletableDeferred(Unit), settings,
            createBackup = { at, current -> Backup.create(at, current, workflows.workflows.value, sessions, source = BackupSource.Desktop) },
            report = { messages += it },
            sync = HistorySync(
                BackupSource.Desktop, settings, workflows, sessions, runningId = { null }, copySuffix = { " (PC)" },
                report = { messages += it }, io = Dispatchers.IO, clock = { now },
            ),
            tourActive = { tour },
            clock = { now },
        )
        switchOn(target)
        settings.update { it.withSync { s -> s.switched(true, now) } }
        val phone = Backup(createdAt = now, workflows = listOf(Workflow(id = "a", name = "A")), source = BackupSource.Phone.key)
        File(target, Backup.fileName(now)).writeText(phone.encode())
        // During the guided tour neither reads nor writes
        synced.syncThenBackUp("start")
        assertEquals(1, target.list()?.size)
        tour = false
        // Nor after the app was closed in the middle of it, as long as the user has neither continued nor ended it (#141)
        settings.update { it.copy(tutorial = TutorialSettings(step = "Save")) }
        synced.syncThenBackUp("start")
        assertEquals(1, target.list()?.size)
        settings.update { it.copy(tutorial = TutorialSettings()) }
        synced.syncThenBackUp("start")
        val own = assertNotNull(Backup.parse(File(target, Backup.fileName(now, BackupSource.Desktop)).readText()))
        assertEquals(listOf("A"), own.workflows.map { it.name })
        assertEquals(1, messages.count { it is AppMessage.Synced })
    }

    @Test
    fun choosingAFolderStoresItsPathAndStartsFresh() {
        settings.update { it.copy(autoBackup = it.autoBackup.copy(lastAt = 5, lastError = "old")) }
        runner.setFolder(target)
        val auto = settings.settings.value.autoBackup
        assertEquals(target.absolutePath, auto.folderUri)
        assertEquals("Nextcloud", auto.folderName)
        assertEquals(0, auto.lastAt)
        assertNull(auto.lastError)
    }
}
