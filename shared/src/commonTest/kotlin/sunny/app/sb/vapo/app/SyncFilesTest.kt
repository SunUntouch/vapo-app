package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.storage.VapoJson
import sunny.app.sb.vapo.storage.TextStore
import sunny.app.sb.vapo.testing.FaultyTextStore
import sunny.app.sb.vapo.testing.MemoryBackupFolder
import sunny.app.sb.vapo.testing.SyncedPair
import sunny.app.sb.vapo.testing.SyncedPair.Companion.MINUTE
import sunny.app.sb.vapo.testing.SyncedPair.Companion.YEAR
import sunny.app.sb.vapo.testing.SyncedPair.Companion.sessionOf

/**
 * What the backup files need so that the sync loses nothing (inbox/vapo-app#141): whole curves, and the newest file being found when a
 * clock is or was wrong. Changes on both devices are in [SyncConflictTest].
 */
class SyncFilesTest {

    // ---------------------------------------------------------------- curves

    /** A disk that takes its time: the list is new at once, the curve comes later. */
    @Test
    fun aBackupRightAfterASessionHasTheWholeCurve() = runTest {
        val gate = object : TextStore {
            val disk = FaultyTextStore()
            override suspend fun read(name: String) = disk.read(name)
            override suspend fun write(name: String, content: String) {
                kotlinx.coroutines.delay(500)
                disk.write(name, content)
            }
            override suspend fun delete(name: String) = disk.delete(name)
            override suspend fun list() = disk.list()
        }
        val repo = SessionRepository(gate, backgroundScope).apply { load() }
        for (seconds in listOf(60, 600))
        {
            repo.save(sessionOf("s", 1_000, seconds))
            val backup = Backup.create(1, sunny.app.sb.vapo.settings.AppSettings(), emptyList(), repo)
            assertEquals(1_000L + seconds * 1_000L, backup.curves.single().endedAt)
            assertEquals(backup.curves.single().endedAt, backup.sessions.single().endedAt)
            assertNull(backup.sessions.single().curveUntil)
        }
    }

    @Test
    fun aCurveThatCouldNotBeWrittenIsCompletedByALaterBackup() = runTest {
        for (whole in listOf(true, false))
        {
            val pair = SyncedPair(backgroundScope).start()
            val store = pair.phone.store
            val start = pair.phone.clock()
            if (!whole)
                pair.phone.sessions.save(sessionOf("s", start, 60))
            pair.phone.sessions.flush()
            store.failingWrites = { "session-" in it }
            pair.phone.sessions.save(sessionOf("s", start, 600))
            pair.settle()
            assertEquals(start + 600_000, pair.pc.session("s").endedAt, "the key figures are there already")
            store.failingWrites = { false }
            pair.settle()
            assertEquals(sessionOf("s", start, 600), pair.pc.sessions.get("s"))
            assertNull(pair.pc.session("s").curveUntil)
            assertTrue(pair.pc.session("s").hasCurve)
        }
    }

    /** What the app did before: the PC has the figures of the whole session with the curve of its first part. */
    @Test
    fun aHalfCurveFromAnOlderAppIsRepaired() = runTest {
        val pair = SyncedPair(backgroundScope).start()
        val start = pair.phone.clock()
        val whole = sessionOf("s", start, 600)
        pair.phone.sessions.save(whole)
        pair.pc.sessions.save(whole)
        pair.pc.sessions.flush()
        pair.pc.store.write("session-s.json", VapoJson.encodeToString(sunny.app.sb.vapo.history.Session.serializer(), sessionOf("s", start, 60)))
        pair.settle()
        assertEquals(whole, pair.pc.sessions.get("s"))
        assertEquals(whole, pair.phone.sessions.get("s"))
        assertNull(pair.pc.session("s").curveUntil)
    }

    /** The PC keeps fewer curves than the phone: it must not fetch the older ones again and again. */
    @Test
    fun trimmedCurvesAreNotFetchedAgain() = runTest {
        val phone = SyncedPair(backgroundScope).start().phone
        for (i in 1..30)
            phone.sessions.save(sessionOf("s$i", i * 1_000_000L, 60))
        val backup = phone.backup()
        val pc = SessionRepository(FaultyTextStore(), backgroundScope, keepCurves = { SessionRepository.MIN_KEEP_CURVES }).apply { load() }
        assertEquals(30, pc.syncIn(backup.sessions, backup.curves, emptyList()).added)
        assertEquals(SessionRepository.MIN_KEEP_CURVES, pc.summaries.value.count { it.hasCurve })
        assertTrue(pc.syncIn(backup.sessions, backup.curves, emptyList()).isEmpty)
    }

    /**
     * The other device ended the session no later but has no curve any more (it keeps fewer): the one here stays, also while the
     * curve limit is lost ([sunny.app.sb.vapo.settings.HistorySettings.curveLimitLost], inbox/vapo-app#147). Merging a backup is no other.
     */
    @Test
    fun aWholeCurveStaysWhenTheOtherDeviceHasNone() = runTest {
        for (limit in listOf(SessionRepository.DEFAULT_KEEP_CURVES, Int.MAX_VALUE))
            for (shorter in listOf(0, 60))
            {
                val repo = SessionRepository(FaultyTextStore(), backgroundScope, keepCurves = { limit }).apply { load() }
                val whole = sessionOf("s", 1_000_000, 600)
                repo.save(whole)
                val here = repo.summaries.value.single()
                val there = sessionOf("s", 1_000_000, 600 - shorter).summary().copy(hasCurve = false, note = "new").changedFrom(here, 9_000_000)
                repo.mergeIn(listOf(there), emptyList())
                assertEquals(whole, repo.get("s"))
                repo.syncIn(listOf(there), emptyList(), emptyList())
                assertEquals("new", repo.summaries.value.single().note)
                assertEquals(here.stats, repo.summaries.value.single().stats)
                assertTrue(repo.summaries.value.single().hasCurve)
                assertEquals(whole, repo.get("s"))
            }
    }

    // ---------------------------------------------------------------- files dated in the future

    @Test
    fun aFileFromAWrongClockIsNotTheNewestForever() = runTest {
        val pair = SyncedPair(backgroundScope)
        pair.phone.clockError = 4 * YEAR
        pair.start().withWorkflow()
        val wrong = pair.folder.files.keys.filter { it.startsWith("vapo-backup") }.toSet()
        pair.phone.clockError = 0
        pair.phone.edit("w", "After the clock was set")
        pair.settle()
        assertEquals(listOf("After the clock was set"), pair.pc.names)
        // The new file survives also when only one is kept, and the wrong one is not touched
        AutoBackup.run(pair.folder, pair.phone.backup(), AutoBackupSettings(keep = 1), force = true)
        assertTrue(pair.folder.files.keys.containsAll(wrong + Backup.fileName(pair.now)))
    }

    @Test
    fun aClockThatIsBehindDeletesAndIgnoresNoGoodFile() = runTest {
        val now = 1_766_404_800_000L
        val files = (0..3).associate { Backup.fileName(now - it * 24 * 60 * MINUTE) to 10L }
        assertEquals(emptyList(), AutoBackup.toDelete(files, keep = 1, now = now - 4 * YEAR))
        assertEquals(3, AutoBackup.toDelete(files, keep = 1, now = now).size)
        val pair = SyncedPair(backgroundScope)
        pair.pc.clockError = -4 * YEAR
        pair.start().withWorkflow()
        assertEquals(listOf("Old"), pair.pc.names)
        // The other device may already have the next day
        val folder = MemoryBackupFolder()
        folder.files[Backup.fileName(now)] = "x"
        folder.files[Backup.fileName(now + 24 * 60 * MINUTE)] = "x"
        assertEquals(Backup.fileName(now + 24 * 60 * MINUTE), AutoBackup.otherFiles(folder, BackupSource.Desktop, now).first())
    }

    /** One clock is days behind: then the newest files look like those of a wrong clock and an older one is read. */
    @Test
    fun aClockThatIsBehindIsNoticedInsteadOfReadingAnOldFileInSilence() = runTest {
        for (behind in listOf(BackupSource.Phone, BackupSource.Desktop))
        {
            val pair = SyncedPair(backgroundScope)
            pair.start().withWorkflow()
            // Four days with a file each day
            repeat(4) { day ->
                pair.now += 24 * 60 * MINUTE
                pair.phone.edit("w", "Day $day")
                pair.settle()
            }
            assertTrue(pair.both.all { it.settings.settings.value.autoBackup.sync.skipped == null })
            val wrong = pair.both.first { it.source == behind }
            wrong.clockError = -3 * 24 * 60 * MINUTE
            // Not only asked for: also the sync at the start of the app says it, but only once
            val before = wrong.messages.size
            repeat(3) { wrong.round(force = false) }
            assertNotNull(wrong.settings.settings.value.autoBackup.sync.skipped, "$behind")
            assertEquals(1, wrong.messages.drop(before).count { it is AppMessage.SyncSkipped }, "$behind")
            wrong.round()
            assertTrue(wrong.messages.last() is AppMessage.SyncSkipped, "$behind")
            wrong.clockError = 0
            pair.phone.edit("w", "Clock set")
            pair.settle()
            assertEquals(null, wrong.settings.settings.value.autoBackup.sync.skipped)
            assertEquals(listOf("Clock set"), pair.pc.names)
        }
    }
}
