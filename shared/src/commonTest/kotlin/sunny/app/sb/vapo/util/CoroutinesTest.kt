package sunny.app.sb.vapo.util

import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

/** [runCatchingCancellable]: failures become a [Result], cancellation stays a cancellation. */
class CoroutinesTest {

    @Test
    fun returnsTheValue() = runTest {
        assertEquals(7, runCatchingCancellable { 7 }.getOrNull())
    }

    @Test
    fun wrapsAnException() = runTest {
        val result = runCatchingCancellable { error("boom") }
        assertIs<IllegalStateException>(result.exceptionOrNull())
    }

    @Test
    fun rethrowsACancellationException() = runTest {
        assertFailsWith<CancellationException> {
            runCatchingCancellable { throw CancellationException("cancelled") }
        }
    }

    @Test
    fun doesNotCatchErrors() = runTest {
        assertFailsWith<AssertionError> { runCatchingCancellable { throw AssertionError("fatal") } }
    }

    @Test
    fun aCancelledCoroutineStopsInsteadOfCarryingOn() = runTest {
        val started = CompletableDeferred<Unit>()
        var reachedNextStep = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            runCatchingCancellable {
                started.complete(Unit)
                awaitCancellation()
            }
            reachedNextStep = true
        }
        started.await()
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(false, reachedNextStep)
    }

    @Test
    fun theUnsafeVariantWouldCarryOn() = runTest {
        // Documents why the helper exists: plain runCatching swallows the cancellation.
        val started = CompletableDeferred<Unit>()
        var reachedNextStep = false
        val job = async(start = CoroutineStart.UNDISPATCHED) {
            @Suppress("SuspendFunSwallowedCancellation")
            runCatching {
                started.complete(Unit)
                awaitCancellation()
            }
            reachedNextStep = true
        }
        started.await()
        job.cancel()
        job.join()
        assertTrue(reachedNextStep)
    }
}
