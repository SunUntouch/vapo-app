package sunny.app.sb.vapo.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.app.SafetySettings
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.usage.UsageTracker
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRepository
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * Fault injection for the app's own files (inbox/vapo-app#94): settings, workflows, history index
 * and usage statistics read from a damaged file at start. Nothing may crash, and a damaged file is
 * set aside and reported once before the defaults are written over it (inbox/vapo-app#100).
 */
class DamagedFilesTest {

    /** Damaged contents: 0 bytes, blank, cut off, wrong JSON type, wrong field type, binary garbage. */
    private val damaged = listOf(
        "",
        "   \n",
        """{"version":1,"workflows":[{"name":"Sta""",
        "[]",
        "null",
        """{"version":"one","sessions":{},"pumpBurstSec":"x","screens":[]}""",
        "\u0000\u0001� PK\u0003\u0004",
    )

    private fun session(id: String, day: Int) = Session(
        id, "addr", "Volcano", DeviceModel.VolcanoHybrid,
        1_796_551_200_000L + day * 86_400_000L, 1_796_551_200_000L + day * 86_400_000L + 60_000,
        samples = listOf(Sample(0, heater = true), Sample(60)),
    )

    /** Loads every store from [text] and checks that it falls back to its empty state. */
    private suspend fun TestScope.loadAll(text: String, scope: CoroutineScope) {
        val settings = SettingsRepository(InMemoryTextStore(mapOf(SettingsRepository.FILE to text)), scope).apply { load() }
        assertEquals(AppSettings().pumpBurstSec, settings.settings.value.pumpBurstSec)

        val defaults = listOf(Workflow(id = "d", name = "Default"))
        val workflows = WorkflowRepository(InMemoryTextStore(mapOf(WorkflowRepository.FILE to text)), scope, defaults = { defaults }).apply { load() }
        assertEquals(defaults, workflows.workflows.value)

        val sessions = SessionRepository(InMemoryTextStore(mapOf(SessionRepository.INDEX to text)), scope).apply { load() }
        assertTrue(sessions.loaded.value)
        assertTrue(sessions.summaries.value.isEmpty())

        val usage = UsageTracker(InMemoryTextStore(mapOf(UsageTracker.FILE to text)), scope).apply { load() }
        assertTrue(usage.stats.value.isEmpty)
        runCurrent()
    }

    @Test
    fun noStoreCrashesOnADamagedFile() = runTest {
        for (text in damaged)
            loadAll(text, backgroundScope)
    }

    @Test
    fun loadingAloneDoesNotOverwriteADamagedFile() = runTest {
        val text = damaged[2]
        val stores = List(3) { InMemoryTextStore() }
        stores[0].files[SettingsRepository.FILE] = text
        stores[1].files[WorkflowRepository.FILE] = text
        stores[2].files[UsageTracker.FILE] = text
        SettingsRepository(stores[0], backgroundScope).load()
        WorkflowRepository(stores[1], backgroundScope).load()
        UsageTracker(stores[2], backgroundScope).load()
        runCurrent()
        assertEquals(text, stores[0].files[SettingsRepository.FILE])
        assertEquals(text, stores[1].files[WorkflowRepository.FILE])
        assertEquals(text, stores[2].files[UsageTracker.FILE])
    }

    /** [original] is still somewhere in [store] (under any name), so it could be recovered by hand. */
    private fun assertKept(store: InMemoryTextStore, original: String) =
        assertTrue(original in store.files.values, "the damaged file is gone: ${store.files.keys}")

    /**
     * A settings file that cannot be read gives the defaults, which also switches the safety limits
     * off without a word; the first change of any setting then writes the defaults over the file,
     * so what was in it (devices, balloons, limits) is lost for good.
     */
    @Test
    fun aDamagedSettingsFileIsKeptBeforeItIsOverwritten() = runTest {
        val good = VapoJson.encodeToString(AppSettings.serializer(), AppSettings(pumpBurstSec = 9, safety = SafetySettings(maxTargetOn = true)))
        val original = good.dropLast(good.length / 3)
        val store = InMemoryTextStore(mapOf(SettingsRepository.FILE to original))
        val repo = SettingsRepository(store, backgroundScope).apply { load() }
        repo.update { it.copy(pumpBurstSec = 4) }
        runCurrent()
        assertTrue("\"pumpBurstSec\": 4" in store.files.getValue(SettingsRepository.FILE), "the change was written")
        assertKept(store, original)
    }

    /** Same for the workflows: the next save writes the example workflows plus the new one over them. */
    @Test
    fun aDamagedWorkflowsFileIsKeptBeforeItIsOverwritten() = runTest {
        val original = """{"version":1,"workflows":[{"id":"w1","name":"Mine","steps":[{"type":"pump","""
        val store = InMemoryTextStore(mapOf(WorkflowRepository.FILE to original))
        val repo = WorkflowRepository(store, backgroundScope, defaults = { emptyList() }).apply { load() }
        repo.save(Workflow(id = "w2", name = "New", steps = listOf(WorkflowStep.SetTarget(180.0))))
        runCurrent()
        assertTrue("w2" in store.files.getValue(WorkflowRepository.FILE), "the new workflow was written")
        assertKept(store, original)
    }

    /**
     * A damaged history index loads as "no history"; the next recorded session writes an index
     * with only that session, so the key figures of all earlier sessions (kept for years for the
     * statistics) are gone, and their curve files stay behind unused.
     */
    @Test
    fun aDamagedHistoryIndexIsKeptBeforeItIsOverwritten() = runTest {
        val store = InMemoryTextStore()
        val first = SessionRepository(store, backgroundScope).apply { load() }
        first.save(session("a", 0))
        first.save(session("b", 1))
        runCurrent()
        val index = store.files.getValue(SessionRepository.INDEX)
        assertTrue("\"b\"" in index, "both sessions are stored before the damage")
        val original = index.take(index.length / 2)
        store.files[SessionRepository.INDEX] = original

        val repo = SessionRepository(store, backgroundScope).apply { load() }
        repo.save(session("c", 2))
        runCurrent()
        assertTrue("\"c\"" in store.files.getValue(SessionRepository.INDEX), "the new session was written")
        assertKept(store, original)
    }

    /** The usage statistics start again from zero and are written over the damaged file. */
    @Test
    fun aDamagedUsageFileIsKeptBeforeItIsOverwritten() = runTest {
        val original = """{"firstVersion":"0.44.0","actions":{"backup.create":3"""
        val store = InMemoryTextStore(mapOf(UsageTracker.FILE to original))
        val usage = UsageTracker(store, backgroundScope).apply { load() }
        usage.action("backup.create")
        usage.background()
        runCurrent()
        assertTrue("backup.create" in store.files.getValue(UsageTracker.FILE), "the statistics were written")
        assertKept(store, original)
    }

    /** A start with a damaged settings file: a fresh [DamagedFiles] as the app builds it. */
    private suspend fun TestScope.start(store: InMemoryTextStore): DamagedFiles {
        val damagedFiles = DamagedFiles(store).apply { load() }
        SettingsRepository(store, backgroundScope, damagedFiles).load()
        WorkflowRepository(store, backgroundScope, defaults = { emptyList() }, damaged = damagedFiles).load()
        runCurrent()
        return damagedFiles
    }

    @Test
    fun theMessageIsShownExactlyOnce() = runTest {
        val original = """{"pumpBurstSec": 9, "safety": {"maxTargetOn": tr"""
        val store = InMemoryTextStore(mapOf(SettingsRepository.FILE to original))

        val first = start(store)
        assertEquals(setOf(StoredData.Settings), first.pending.value, "the damaged settings are reported")
        assertEquals(original, store.files["settings.json.damaged"])

        // Closed before the message was seen: the next start shows it again, without a second copy
        val second = start(store)
        assertEquals(setOf(StoredData.Settings), second.pending.value)
        assertEquals(1, store.files.keys.count { it.endsWith(DamagedFiles.SUFFIX) || ".damaged-" in it })

        second.dismiss()
        assertTrue(second.pending.value.isEmpty())
        // Still damaged, nothing written over it yet: already set aside, so no new message
        assertTrue(start(store).pending.value.isEmpty(), "the message is not shown a second time")
        assertEquals(original, store.files["settings.json.damaged"])
    }

    @Test
    fun anEarlierDamagedCopyIsNotOverwritten() = runTest {
        val earlier = "{ an older damaged file"
        val original = """{"version":1,"workflows":[{"id":"w1"""
        val store = InMemoryTextStore(mapOf(WorkflowRepository.FILE to original, "workflows.json.damaged" to earlier))
        val damagedFiles = start(store)
        assertEquals(setOf(StoredData.Workflows), damagedFiles.pending.value)
        assertEquals(earlier, store.files["workflows.json.damaged"])
        assertEquals(original, store.files["workflows.json.damaged-2"])

        // Seen, and the file is still damaged at the next start (nothing saved yet): the second copy
        // is found again, so no third copy and no second message (emulator, 19.12.2026)
        damagedFiles.dismiss()
        assertTrue(start(store).pending.value.isEmpty(), "the message is not shown a second time")
        assertEquals(2, store.files.keys.count { it.startsWith("workflows.json.damaged") })
    }

    @Test
    fun readableAndMissingFilesAreNotReported() = runTest {
        val store = InMemoryTextStore(mapOf(SettingsRepository.FILE to VapoJson.encodeToString(AppSettings.serializer(), AppSettings())))
        val damagedFiles = start(store)
        assertTrue(damagedFiles.pending.value.isEmpty())
        assertTrue(store.files.keys.none { "damaged" in it }, "nothing set aside: ${store.files.keys}")
    }

    @Test
    fun aDamagedNoticeFileOnlyLosesTheReminder() = runTest {
        val store = InMemoryTextStore(mapOf(DamagedFiles.NOTICE_FILE to "[\"Sett"))
        val damagedFiles = DamagedFiles(store).apply { load() }
        assertTrue(damagedFiles.pending.value.isEmpty())
    }
}
