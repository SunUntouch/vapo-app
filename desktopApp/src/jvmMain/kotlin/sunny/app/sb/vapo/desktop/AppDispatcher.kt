package sunny.app.sb.vapo.desktop

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher

/**
 * Runs the app's own work (device, workflows, files), one block after the other: on the Swing event thread like
 * `Dispatchers.Main`, until [leaveEventThread].
 *
 * That way out is needed when Windows logs off or shuts down (inbox/vapo-app#137). AWT's Windows thread then waits
 * for the end of the program, and the first call of the window code that needs an answer from it (Compose asks for
 * the window position all the time) blocks the event thread for good. Pump and heater could not be switched off there.
 */
class AppDispatcher : CoroutineDispatcher() {
    private val waiting = ConcurrentLinkedQueue<Runnable>()

    /** Held while a block runs, so the event thread and [ownThread] do not work at the same time. */
    private val running = ReentrantLock()

    @Volatile
    private var ownThread: ExecutorService? = null

    /** The event thread did not come back from its last block, so [ownThread] does not wait for it any more. */
    private var eventThreadStuck = false

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        // First into the queue, then the look at [ownThread]: whatever the event thread is too late for is seen there
        waiting.add(block)
        val own = ownThread
        if (own == null) SwingUtilities.invokeLater(::runNext) else own.execute(::runAll)
    }

    /** On the event thread. */
    private fun runNext() {
        running.lock()
        try {
            if (ownThread == null)
                waiting.poll()?.run()
        } finally {
            running.unlock()
        }
    }

    /** On [ownThread]. */
    private fun runAll() {
        val locked = !eventThreadStuck && running.tryLock(LONGEST_BLOCK_MS, TimeUnit.MILLISECONDS)
        if (!locked)
            eventThreadStuck = true
        try {
            while (true)
                (waiting.poll() ?: break).run()
        } finally {
            if (locked)
                running.unlock()
        }
    }

    /** From now on everything runs on a thread of its own, also what still waits for the event thread. */
    @Synchronized
    fun leaveEventThread() {
        if (ownThread != null)
            return
        val own = Executors.newSingleThreadExecutor { Thread(it, "vapo-without-window").apply { isDaemon = true } }
        ownThread = own
        own.execute(::runAll)
    }

    private companion object {
        /** So long a block on the event thread may still take before it counts as stuck. */
        const val LONGEST_BLOCK_MS = 300L
    }
}
