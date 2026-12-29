package sunny.app.sb.vapo.ble

import kotlin.concurrent.Volatile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/** What a GATT operation does; Android has one callback per kind. */
internal enum class GattOperationKind { Read, Write, DescriptorWrite }

/** Tells which operation a callback belongs to: its kind and the characteristic (and descriptor) it was for. */
internal data class GattOperationKey(
    val kind: GattOperationKind,
    val characteristic: String,
    val descriptor: String? = null,
)

/**
 * Lets the operations (read, write, enable notifications) of **one** GATT link run one after the other.
 *
 * Android accepts one operation per link and refuses every other one until the callback of the running
 * one has arrived. The usual victim was a switch-off: the user taps "stop" while a target temperature is
 * being written, the caller of that write is cancelled, and "pump off" comes next (inbox/vapo-app#133).
 * So the rules are:
 *
 * - **A started operation keeps the line until its answer arrives**, also when its caller is cancelled.
 *   The cancelled caller itself returns at once; a guard in [scope] waits in its place.
 * - **An operation whose caller is cancelled while it still waits in line is never started.**
 * - **An answer only counts for the operation it belongs to** ([GattOperationKey]).
 * - **No answer within [timeoutMs], or a refused start, ends the link** ([onUnusable]). Android stays busy
 *   with an unanswered operation until the link ends (its own limit is 30 s), so nothing else could be sent
 *   anyway, not even a switch-off. And a late answer could not be told from the answer to the next operation
 *   on the same characteristic (the Venty has only one). A new link starts clean.
 *
 * Because of the last rule nobody waits longer than [timeoutMs] behind a stuck operation. A queue
 * belongs to one link and cannot be used again after [close]; the next link gets a new one, so an answer
 * or a waiting operation never crosses over.
 *
 * [onUnusable] must not block and has to end the link. [scope] must not be cancelled while the link is in
 * use: the guards run there.
 */
internal class GattOperationQueue(
    private val scope: CoroutineScope,
    private val timeoutMs: Long,
    private val onUnusable: (BleException) -> Unit,
) {
    private class Answer(val status: Int, val value: ByteArray?)

    private class Operation(val key: GattOperationKey) {
        val answer = CompletableDeferred<Answer>()
    }

    /** The line itself. Fair: whoever came first is next. Released by the guard, not by the caller. */
    private val line = Mutex()

    @Volatile private var running: Operation? = null
    @Volatile private var closedBecause: BleException? = null

    /**
     * Waits for its turn, runs [start] (false = the system refused it) and waits for the answer with
     * this [key]. Returns the value of the answer (reads only). [name] is for error messages.
     */
    suspend fun run(name: String, key: GattOperationKey, start: () -> Boolean): ByteArray? {
        line.lock()
        val operation = Operation(key)
        var guarded = false
        try {
            // lock() does not look at the cancellation when the line is free
            currentCoroutineContext().ensureActive()
            // First "running", then the check: close() does it the other way round, so one of the two sees the other
            running = operation
            closedBecause?.let { throw it }
            if (!start()) {
                val error = BleException("$name could not be started")
                giveUp(name, operation, error)
                throw error
            }
            guard(name, operation)
            guarded = true
        } finally {
            if (!guarded)
                release()
        }

        val answer = operation.answer.await()
        if (answer.status != GATT_OK)
            throw BleException("$name failed (status ${answer.status})")
        return answer.value
    }

    /** Waits for the end of the started [operation] in place of its caller, then lets the next one in. */
    private fun guard(name: String, operation: Operation) {
        scope.launch {
            try {
                withTimeoutOrNull(timeoutMs) { operation.answer.join() }
                if (!operation.answer.isCompleted)
                    giveUp(name, operation, BleException("$name: timeout"))
            } finally {
                release()
            }
        }
    }

    /**
     * The link takes no more operations: asks the owner to end it, then fails [operation]. In this order,
     * so its caller already sees that the connection is gone and does not try again on it.
     */
    private fun giveUp(name: String, operation: Operation, error: BleException) {
        if (closedBecause == null)
            closedBecause = BleException("Link given up after: $name", error)
        onUnusable(error)
        operation.answer.completeExceptionally(error)
    }

    private fun release() {
        running = null
        line.unlock()
    }

    /** An answer from the system. Ignored if the running operation is another one, or none is running. */
    fun onAnswer(key: GattOperationKey, status: Int, value: ByteArray? = null) {
        running?.takeIf { it.key == key }?.answer?.complete(Answer(status, value))
    }

    /** The link is gone: the running operation, all waiting and all later ones fail with [error]. */
    fun close(error: BleException) {
        if (closedBecause == null)
            closedBecause = error
        running?.answer?.completeExceptionally(error)
    }

    private companion object {
        /** `BluetoothGatt.GATT_SUCCESS`. */
        const val GATT_OK = 0
    }
}
