package sunny.app.sb.vapo.history

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.app.AutoBackup
import sunny.app.sb.vapo.app.AutoBackupResult
import sunny.app.sb.vapo.app.AutoBackupSettings
import sunny.app.sb.vapo.app.Backup
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.storage.DamagedFiles
import sunny.app.sb.vapo.storage.StoredData
import sunny.app.sb.vapo.storage.Tombstone
import sunny.app.sb.vapo.testing.FaultyTextStore
import sunny.app.sb.vapo.testing.MemoryBackupFolder
import sunny.app.sb.vapo.testing.SyncedPair.Companion.sessionOf

/** The history index is made anew from the curve files when it is lost, e.g. in a power failure (inbox/vapo-app#142, F13). */
class HistoryRebuildTest {
    private var store = FaultyTextStore()
    private val a = sessionOf("a", 1_000_000, 600)
    private val b = sessionOf("b", 9_000_000, 300)

    private suspend fun TestScope.start(damaged: DamagedFiles = DamagedFiles(store)): SessionRepository =
        SessionRepository(store, backgroundScope, damaged = damaged, clock = { 20_000_000 }).apply {
            damaged.load()
            load()
            runCurrent()
        }

    /** Sessions "a" with a note and "b", both on the disk. */
    private suspend fun TestScope.used(): SessionRepository = start().apply {
        save(a)
        save(b)
        annotate("a", "fruity", 4)
        flush()
    }

    @Test
    fun theSessionsComeBackFromTheirCurves() = runTest {
        // Missing, empty, only zeros (what a power failure leaves on some file systems), cut off
        val lost = listOf(null, "", "\u0000".repeat(500), """{"version":1,"sessions":[{"id":"a","addr""")
        for (index in lost)
        {
            used()
            if (index == null) store.delete(SessionRepository.INDEX) else store.write(SessionRepository.INDEX, index)
            val damaged = DamagedFiles(store)
            val repo = start(damaged)
            assertEquals(listOf(b.summary(), a.summary()), repo.summaries.value, "$index")
            assertEquals(a, repo.get("a"))
            assertEquals(setOf(StoredData.History), damaged.rebuilt.value)
            // The new index is on the disk, so the next start has nothing to tell any more once the message was seen
            damaged.dismiss()
            val next = DamagedFiles(store)
            assertEquals(2, start(next).summaries.value.size)
            assertEquals(emptySet(), next.rebuilt.value + next.pending.value)
        }
    }

    @Test
    fun aNewInstallationHasNothingToRebuild() = runTest {
        val damaged = DamagedFiles(store)
        assertEquals(emptyList(), start(damaged).summaries.value)
        assertEquals(emptySet(), damaged.rebuilt.value)
        assertEquals(emptyMap(), store.files)
    }

    @Test
    fun aCurveThatIsDamagedDoesNotKeepTheOthersAway() = runTest {
        used()
        store.delete(SessionRepository.INDEX)
        store.write("session-b.json", "{ damaged")
        assertEquals(listOf("a"), start().summaries.value.map { it.id })
        assertEquals("{ damaged", store.files["session-b.json"], "it can still be recovered by hand")
    }

    /** The file of a deleted session could not be deleted; with the index its marker is lost as well. */
    @Test
    fun aDeletedSessionDoesNotComeBack() = runTest {
        val repo = used()
        store.failingWrites = { it == "session-a.json" }
        repo.delete("a")
        repo.flush()
        assertTrue("session-a.json" in store.files.keys, "still there when the app ends")
        // The app has ended: the repository above must not try again
        store = FaultyTextStore(store.files.toMap())
        assertEquals(listOf("b"), start().summaries.value.map { it.id })
        store.delete(SessionRepository.INDEX)
        assertEquals(listOf("b"), start().summaries.value.map { it.id })
    }

    @Test
    fun theOtherDevicesMarkerStillDeletesARebuiltSession() = runTest {
        used()
        store.delete(SessionRepository.INDEX)
        val repo = start()
        repo.syncIn(emptyList(), emptyList(), listOf(Tombstone("a", 19_000_001, known = listOf(19_000_000, 0), until = a.endedAt)))
        assertEquals(listOf("b"), repo.summaries.value.map { it.id })
    }

    /** A curve the index knows nothing about can be a session it could not take any more: not deleted by a normal start. */
    @Test
    fun aNormalStartDeletesOnlyWhatIsSurelyLeftOver() = runTest {
        used()
        val curve = store.files.getValue("session-a.json")
        store.write("session-x.json", curve.replace("\"a\"", "\"x\""))
        start()
        assertEquals(setOf("session-a.json", "session-b.json", "session-x.json"), store.files.keys.filter { it.startsWith("session-") }.toSet())
    }

    @Test
    fun mergingTheLastBackupBringsNotesAndStarsBack() = runTest {
        val backup = Backup.create(1, AppSettings(), emptyList(), used())
        store.delete(SessionRepository.INDEX)
        val repo = start()
        repo.annotate("b", "mine", 0)
        val withNoteOnB = backup.sessions.map { if (it.id == "b") it.copy(note = "of the backup", changedAt = 5) else it }
        repo.mergeIn(withNoteOnB, backup.curves)
        val summary = assertNotNull(repo.summaries.value.firstOrNull { it.id == "a" })
        assertEquals(backup.sessions.first { it.id == "a" }, summary)
        assertEquals(a, repo.get("a"))
        assertEquals("mine", repo.summaries.value.first { it.id == "b" }.note, "a note given here stays")
        assertEquals(0, repo.mergeIn(withNoteOnB, backup.curves), "nothing left to take")
    }

    /** The automatic backup runs right after the start: the notes must not be gone from the folder as well. */
    @Test
    fun theBackupWithTheNotesIsKept() = runTest {
        val folder = MemoryBackupFolder()
        val auto = AutoBackupSettings()
        val before = Backup.create(20_000_000, AppSettings(), emptyList(), used())
        assertNull(assertNotNull(AutoBackup.run(folder, before, auto) as? AutoBackupResult.Written).kept)
        store.delete(SessionRepository.INDEX)
        val after = Backup.create(20_000_001, AppSettings(), emptyList(), start())
        val kept = assertNotNull((AutoBackup.run(folder, after, auto) as? AutoBackupResult.Written)?.kept)
        assertEquals("fruity", assertNotNull(Backup.parse(folder.files.getValue(kept))).sessions.first { it.id == "a" }.note)
        // And that is no reason for a copy every time
        assertNull((AutoBackup.run(folder, after, auto, force = true) as? AutoBackupResult.Written)?.kept)
    }

    /** Each of these was only in the index, so no later backup of this device has it any more. */
    @Test
    fun theLastGoodBackupIsKeptWhateverTheIndexAloneHeld() = runTest {
        used()
        store.delete(SessionRepository.INDEX)
        val rebuilt = start().summaries.value
        suspend fun keptOf(before: List<SessionSummary>, after: List<SessionSummary> = rebuilt): Boolean {
            val folder = MemoryBackupFolder()
            for ((at, sessions) in listOf(before, after).withIndex()) {
                val backup = Backup.create(20_000_000L + at, AppSettings(), emptyList(), null).copy(sessions = sessions)
                val result = assertNotNull(AutoBackup.run(folder, backup, AutoBackupSettings(), force = true) as? AutoBackupResult.Written)
                if (at == 1)
                    return result.kept != null
            }
            error("not reached")
        }
        fun with(change: SessionSummary.() -> SessionSummary) = rebuilt.map { if (it.id == "a") it.change() else it }

        // Notes and stars from before the sync have no change time (inbox/vapo-app#128)
        assertTrue(keptOf(with { copy(note = "fruity") }), "an old note")
        assertTrue(keptOf(with { copy(rating = 4) }), "old stars")
        assertTrue(keptOf(with { copy(endedAt = endedAt + 60_000, curveUntil = endedAt) }), "the figures of a session with half a curve")
        assertTrue(keptOf(rebuilt + rebuilt.first().copy(id = "old", hasCurve = false)), "a session without curve")

        assertFalse(keptOf(rebuilt), "nothing was lost")
        assertFalse(keptOf(with { copy(note = "fruity", rating = 4) }, with { copy(changedAt = 5) }), "removed by the user")
        assertFalse(keptOf(with { copy(note = "fruity") }, with { copy(note = "sweet", changedAt = 5) }), "changed by the user")
        assertFalse(keptOf(rebuilt, with { copy(endedAt = endedAt + 60_000) }), "the session went on")
    }

    @Test
    fun aCurveThatCannotBeReadDuringTheRebuildIsListedLater() = runTest {
        used()
        store.delete(SessionRepository.INDEX)
        store.unreadable = { it == "session-b.json" }
        val damaged = DamagedFiles(store)
        assertEquals(listOf("a"), start(damaged).summaries.value.map { it.id })
        assertEquals(listOf("a"), start(damaged).summaries.value.map { it.id }, "still not")
        damaged.dismiss()
        store.unreadable = { false }
        assertEquals(listOf("b", "a"), start(damaged).summaries.value.map { it.id })
        assertEquals(setOf(StoredData.History), damaged.rebuilt.value, "its note is missing as well")
        damaged.dismiss()
        assertEquals(listOf("b", "a"), start(damaged).summaries.value.map { it.id })
        assertEquals(emptySet(), damaged.rebuilt.value, "told once")
    }

    /** What happened to the session since then counts more than its old file. */
    @Test
    fun aCurveReadLaterDoesNotUndoADeletionOrARestore() = runTest {
        for (isRestore in listOf(false, true)) {
            store = FaultyTextStore()
            used()
            store.delete(SessionRepository.INDEX)
            store.unreadable = { it == "session-b.json" }
            val repo = start()
            if (isRestore)
                repo.replaceAll(repo.summaries.value, listOf(a))
            else
                repo.syncIn(emptyList(), emptyList(), listOf(Tombstone("b", 19_000_001, known = listOf(0), until = b.endedAt)))
            assertTrue(repo.flush())
            store.unreadable = { false }
            assertEquals(listOf("a"), start().summaries.value.map { it.id }, "restore: $isRestore")
            assertEquals(null, store.files["session-b.json"], "restore: $isRestore")
        }
    }

    /** The other program that keeps the file from being read also keeps it from being deleted. */
    @Test
    fun aReplacedSessionStaysAwayAlsoWhenItsFileCouldNotBeDeleted() = runTest {
        used()
        store.delete(SessionRepository.INDEX)
        store.unreadable = { it == "session-b.json" }
        store.failingWrites = store.unreadable
        val repo = start()
        repo.replaceAll(repo.summaries.value, listOf(a))
        // The app ends before it could repeat the deletion
        store = FaultyTextStore(store.files.toMap())
        assertTrue("session-b.json" in store.files.keys)
        assertEquals(listOf("a"), start().summaries.value.map { it.id })
    }
}
