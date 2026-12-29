package sunny.app.sb.vapo.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.testing.FaultyTextStore

/**
 * A failed save neither crashes the app nor gets lost (inbox/vapo-app#138). An exception that leaves the queue
 * fails these tests: `runTest` reports uncaught ones, like the crash on Android.
 */
class SaveQueueTest {

    private val store = FaultyTextStore()
    private val problems = StorageProblems()

    private fun TestScope.queue(scope: CoroutineScope = backgroundScope) = SaveQueue(store, scope, StoredData.History, problems)

    private fun SaveQueue.save(name: String, text: String) {
        put(name) { text }
        start()
    }

    /** Waits past the first repetition. */
    private fun TestScope.passFirstRetry() = advanceTimeBy(SaveQueue.FIRST_RETRY_MS + 1)

    @Test
    fun aFullDiskIsToldOnceAndSavedLater() = runTest {
        store.failingWrites = { true }
        val repo = SettingsRepository(store, backgroundScope, problems = problems).apply { load() }
        repo.update { it.copy(pumpBurstSec = 7) }
        runCurrent()
        assertTrue(problems.notice.value.isEmpty, "the first failure alone is no news")
        passFirstRetry()
        assertEquals(setOf(StoredData.Settings), problems.notice.value.unsaved)

        problems.dismiss()
        repo.update { it.copy(pumpBurstSec = 8) }
        advanceTimeBy(5 * SaveQueue.RETRY_MS)
        assertTrue(problems.notice.value.isEmpty, "told once while it goes on")

        // The user makes room: the next repetition saves the newest state without another change
        store.failingWrites = { false }
        advanceTimeBy(SaveQueue.RETRY_MS + 1)
        assertTrue("\"pumpBurstSec\": 8" in store.files.getValue(SettingsRepository.FILE))

        // The next failure is news again
        store.failingWrites = { true }
        repo.update { it.copy(pumpBurstSec = 9) }
        passFirstRetry()
        assertEquals(setOf(StoredData.Settings), problems.notice.value.unsaved)
    }

    /** An OutOfMemoryError while a long curve becomes text; common code knows it only as an [Error] (inbox/vapo-app#151). */
    @Test
    fun tooLittleMemoryIsAFailedSaveAndNotACrash() = runTest {
        val queue = queue().apply { open() }
        var isMemoryFull = true
        queue.put("curve") { if (isMemoryFull) throw AssertionError("Java heap space") else "1" }
        queue.save("index", "2")
        passFirstRetry()
        assertEquals(setOf(StoredData.History), problems.notice.value.unsaved)
        assertEquals(mapOf("index" to "2"), store.files, "the others are saved all the same")
        isMemoryFull = false
        advanceTimeBy(SaveQueue.RETRY_MS + 1)
        assertEquals(mapOf("curve" to "1", "index" to "2"), store.files)
        assertTrue(problems.notice.value.isEmpty)
    }

    @Test
    fun aSuccessfulSaveTakesBackTheUnseenMessage() = runTest {
        val queue = queue().apply { open() }
        store.failingWrites = { true }
        queue.save("a", "1")
        passFirstRetry()
        assertEquals(setOf(StoredData.History), problems.notice.value.unsaved)
        store.failingWrites = { false }
        queue.save("b", "1")
        runCurrent()
        assertTrue(problems.notice.value.isEmpty)
        assertEquals(mapOf("a" to "1", "b" to "1"), store.files, "the next save also writes what had failed")
    }

    @Test
    fun theNewestContentWinsAndTheOrderStays() = runTest {
        val queue = queue()
        queue.save("curve-1", "a")
        queue.save("index", "1")
        queue.save("curve-2", "b")
        queue.save("index", "2")
        runCurrent()
        assertEquals(0, store.attempts, "not open yet")
        queue.open()
        runCurrent()
        assertEquals(listOf("curve-1", "curve-2", "index"), store.log)
        assertEquals("2", store.files["index"])
    }

    @Test
    fun anOldFailedContentNeverReplacesANewerOne() = runTest {
        val queue = queue().apply { open() }
        store.failingWrites = { true }
        queue.save("index", "old")
        runCurrent()
        store.failingWrites = { false }
        queue.save("index", "new")
        advanceTimeBy(5 * SaveQueue.RETRY_MS)
        assertEquals("new", store.files["index"])
        assertEquals(listOf("index"), store.log)
    }

    /** Deleting is what makes room on a full disk, so it must not wait behind a write that fails. */
    @Test
    fun aFailingFileDoesNotHoldUpTheOthers() = runTest {
        val queue = queue().apply { open() }
        queue.save("curve-old", "x")
        runCurrent()
        store.failingWrites = { it == "curve-new" }
        queue.put("curve-new") { "y" }
        queue.remove("curve-old")
        queue.put("index") { "1" }
        queue.flush()
        assertEquals(mapOf("index" to "1"), store.files)
        store.failingWrites = { false }
        passFirstRetry()
        assertEquals("y", store.files["curve-new"])
    }

    @Test
    fun closedForGoodAfterAFailedLoad() = runTest {
        val queue = queue()
        queue.save("index", "1")
        queue.close()
        queue.awaitLoaded()
        queue.save("index", "2")
        queue.remove("curve")
        queue.flush()
        advanceTimeBy(5 * SaveQueue.RETRY_MS)
        assertEquals(0, store.attempts)
    }

    /** Ending the app is no failure: the coroutine ends, nothing is reported or repeated. */
    @Test
    fun cancellingIsNotAFailure() = runTest {
        val job = Job()
        val queue = queue(CoroutineScope(coroutineContext + job)).apply { open() }
        queue.put("index") { awaitCancellation() }
        val caller = launch { queue.flush() }
        runCurrent()
        caller.cancelAndJoin()
        assertTrue(caller.isCancelled)
        advanceTimeBy(5 * SaveQueue.RETRY_MS)
        assertTrue(problems.notice.value.isEmpty)
        // The write itself is not lost
        queue.save("index", "1")
        runCurrent()
        assertEquals("1", store.files["index"])
        job.cancel()
    }
}
