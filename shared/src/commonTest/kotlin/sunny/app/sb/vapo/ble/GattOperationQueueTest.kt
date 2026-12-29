package sunny.app.sb.vapo.ble

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import sunny.app.sb.vapo.util.runCatchingCancellable

/** The rules of [GattOperationQueue] against a [FakeStack] that is as picky as Android's `BluetoothGatt`. */
class GattOperationQueueTest {

    private companion object {
        const val TIMEOUT_MS = 5_000L
        const val STATUS_ERROR = 133
        val TARGET = write("target")
        val PUMP_OFF = write("pump-off")

        fun write(characteristic: String) = GattOperationKey(GattOperationKind.Write, characteristic)
        fun read(characteristic: String) = GattOperationKey(GattOperationKind.Read, characteristic)
    }

    /**
     * One link of `BluetoothGatt`: refuses an operation while another one is running and stays busy until
     * that one is answered. The test decides when (and whether) an answer comes.
     */
    private class FakeStack(scope: CoroutineScope) {
        val started = mutableListOf<GattOperationKey>()
        var busyWith: GattOperationKey? = null
        val unusable = mutableListOf<String?>()
        val queue = GattOperationQueue(scope, TIMEOUT_MS) { unusable += it.message }

        suspend fun run(key: GattOperationKey): ByteArray? = queue.run(key.characteristic, key) { start(key) }

        private fun start(key: GattOperationKey): Boolean {
            if (busyWith != null) return false
            busyWith = key
            started += key
            return true
        }

        /** The device answers the running operation. */
        fun answer(status: Int = 0, value: ByteArray? = null) {
            val key = checkNotNull(busyWith) { "nothing is running" }
            busyWith = null
            queue.onAnswer(key, status, value)
        }
    }

    private fun TestScope.stack() = FakeStack(backgroundScope)

    @Test
    fun runsOneAfterTheOtherInOrder() = runTest {
        val stack = stack()
        val keys = listOf(TARGET, read("a"), PUMP_OFF)
        val jobs = keys.map { key -> launch { stack.run(key) } }
        keys.indices.forEach { i ->
            runCurrent()
            assertEquals(keys.take(i + 1), stack.started)
            stack.answer()
        }
        jobs.forEach { it.join() }
        assertTrue(stack.unusable.isEmpty())
    }

    @Test
    fun returnsTheValueAndReportsAFailedStatus() = runTest {
        val stack = stack()
        val value = async { stack.run(read("a")) }
        runCurrent()
        stack.answer(value = byteArrayOf(1, 2))
        assertContentEquals(byteArrayOf(1, 2), value.await())

        launch { stack.answer(STATUS_ERROR) }
        val error = assertFailsWith<BleException> { stack.run(TARGET) }
        assertEquals("target failed (status 133)", error.message)
        // A failed status is an answer: the link stays usable
        assertTrue(stack.unusable.isEmpty())
        launch { stack.answer() }
        stack.run(PUMP_OFF)
    }

    /** The bug of inbox/vapo-app#133: "stop" cancels a running write, its clean-up sends "pump off". */
    @Test
    fun switchOffAfterACancelledWriteIsSentOnceTheWriteIsAnswered() = runTest {
        val stack = stack()
        var pumpOff: Result<ByteArray?>? = null
        val workflow = launch {
            try {
                stack.run(TARGET)
            } finally {
                withContext(NonCancellable) { pumpOff = runCatchingCancellable { stack.run(PUMP_OFF) } }
            }
        }
        runCurrent()
        workflow.cancel()
        runCurrent()
        assertEquals(listOf(TARGET), stack.started, "Android is still busy with the target write")

        stack.answer()
        runCurrent()
        assertEquals(listOf(TARGET, PUMP_OFF), stack.started)
        assertNull(pumpOff, "the answer to the target write does not confirm the switch-off")
        stack.answer()
        workflow.join()
        assertEquals(true, pumpOff?.isSuccess)
    }

    @Test
    fun aCancelledCallerReturnsAtOnce() = runTest {
        val stack = stack()
        val job = launch { stack.run(TARGET) }
        runCurrent()
        job.cancel()
        job.join()
        assertEquals(0, currentTime)
    }

    @Test
    fun aWaitingOperationOfACancelledCallerIsNeverStarted() = runTest {
        val stack = stack()
        launch { stack.run(TARGET) }
        val waiting = launch { stack.run(write("pump-on")) }
        val next = launch { stack.run(PUMP_OFF) }
        runCurrent()
        waiting.cancel()
        runCurrent()
        stack.answer()
        runCurrent()
        assertEquals(listOf(TARGET, PUMP_OFF), stack.started)
        stack.answer()
        next.join()
    }

    @Test
    fun aCancelledCallerStartsNothingOnAFreeLine() = runTest {
        val stack = stack()
        launch {
            try {
                awaitCancellation()
            } finally {
                stack.run(write("pump-on"))
            }
        }.also { runCurrent() }.cancel()
        runCurrent()
        assertTrue(stack.started.isEmpty())
        // The line is free again
        launch { stack.run(PUMP_OFF) }
        runCurrent()
        assertEquals(listOf(PUMP_OFF), stack.started)
        stack.answer()
    }

    @Test
    fun anAnswerOfAnotherOperationDoesNotCount() = runTest {
        val stack = stack()
        val off = async { stack.run(PUMP_OFF) }
        runCurrent()
        stack.queue.onAnswer(TARGET, 0)
        stack.queue.onAnswer(read(PUMP_OFF.characteristic), 0)
        stack.queue.onAnswer(GattOperationKey(GattOperationKind.DescriptorWrite, PUMP_OFF.characteristic, "cccd"), 0)
        runCurrent()
        assertFalse(off.isCompleted)
        stack.answer()
        off.await()
        // Nothing is running: ignored
        stack.queue.onAnswer(PUMP_OFF, 0)
    }

    @Test
    fun noAnswerEndsTheLinkAndFailsAllWaitingOperationsAtOnce() = runTest {
        val stack = stack()
        supervisorScope {
            val stuck = async { stack.run(TARGET) }
            val waiting = List(3) { async { stack.run(PUMP_OFF) } }
            advanceTimeBy(TIMEOUT_MS - 1)
            runCurrent()
            assertTrue(stack.unusable.isEmpty())

            assertEquals("target: timeout", assertFailsWith<BleException> { stuck.await() }.message)
            waiting.forEach { assertFailsWith<BleException> { it.await() } }
            assertEquals(TIMEOUT_MS, currentTime, "the waiting ones do not wait for a timeout each")
        }
        assertEquals(listOf<String?>("target: timeout"), stack.unusable)
        assertEquals(listOf(TARGET), stack.started)
    }

    /** The caller must already see the link as gone, or it would try its switch-off again on it. */
    @Test
    fun theLinkIsGivenUpBeforeTheCallerHearsOfIt() = runTest {
        val events = mutableListOf<String>()
        val queue = GattOperationQueue(backgroundScope, TIMEOUT_MS) { events += "given up" }
        val job = launch(Dispatchers.Unconfined) {
            assertFailsWith<BleException> { queue.run("target", TARGET) { true } }
            events += "caller"
        }
        job.join()
        assertEquals(listOf("given up", "caller"), events)
    }

    @Test
    fun aCancelledOperationWithoutAnswerEndsTheLinkToo() = runTest {
        val stack = stack()
        val job = launch { stack.run(TARGET) }
        runCurrent()
        job.cancel()
        assertFailsWith<BleException> { stack.run(PUMP_OFF) }
        assertEquals(TIMEOUT_MS, currentTime)
        assertEquals(1, stack.unusable.size)
    }

    /** After a timeout a new link gets a new queue: the late answer of the old one cannot confirm anything there. */
    @Test
    fun aLateAnswerDoesNotConfirmAnOperationOnTheNextLink() = runTest {
        val old = stack()
        assertFailsWith<BleException> { old.run(PUMP_OFF) }
        val next = stack()
        val off = async { next.run(PUMP_OFF) }
        runCurrent()
        old.answer()
        runCurrent()
        assertFalse(off.isCompleted)
        next.answer()
        off.await()
        // The old one stays closed, whatever arrives
        assertFailsWith<BleException> { old.run(PUMP_OFF) }
        assertEquals(listOf(PUMP_OFF), old.started)
    }

    /** Android refuses only while it waits for an answer; none is coming here, so only a new link helps. */
    @Test
    fun aRefusedStartEndsTheLink() = runTest {
        val stack = stack()
        stack.busyWith = write("unknown to the queue")
        val error = assertFailsWith<BleException> { stack.run(PUMP_OFF) }
        assertEquals("pump-off could not be started", error.message)
        assertEquals(1, stack.unusable.size)
    }

    @Test
    fun anExceptionFromTheStartFreesTheLine() = runTest {
        val stack = stack()
        assertFailsWith<IllegalStateException> { stack.queue.run("a", read("a")) { error("no permission") } }
        launch { stack.run(PUMP_OFF) }
        runCurrent()
        assertEquals(listOf(PUMP_OFF), stack.started)
        stack.answer()
    }

    @Test
    fun aDisconnectFailsRunningWaitingAndLaterOperations() = runTest {
        val stack = stack()
        supervisorScope {
            val running = async { stack.run(TARGET) }
            val waiting = async { stack.run(PUMP_OFF) }
            runCurrent()
            stack.queue.close(BleException("Disconnected (status 8)"))
            listOf(running, waiting).forEach {
                assertEquals("Disconnected (status 8)", assertFailsWith<BleException> { it.await() }.message)
            }
        }
        // An answer that was on its way when the link broke
        stack.answer()
        assertFailsWith<BleException> { stack.run(PUMP_OFF) }
        assertEquals(listOf(TARGET), stack.started)
        assertEquals(0, currentTime)
        assertTrue(stack.unusable.isEmpty(), "the owner ended the link itself")
    }
}
