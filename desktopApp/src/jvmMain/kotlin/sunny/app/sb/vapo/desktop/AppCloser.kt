package sunny.app.sb.vapo.desktop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import sunny.app.sb.vapo.device.SwitchPart

private const val TAG = "Closing"

/** How far closing the window has got, see [AppCloser]. */
sealed interface CloseStep {
    /** Not closing. */
    data object Open : CloseStep

    /** The heater would stay on: the user decides. */
    data object AskAboutHeater : CloseStep

    /** Pump and heater go off, then the device is disconnected. */
    data object SwitchingOff : CloseStep

    /** The device did not confirm that [parts] are off; the user decides whether to leave it at that. */
    data class NotConfirmed(val parts: Set<SwitchPart>) : CloseStep

    /** Data and backup are written, then the app ends. */
    data object Saving : CloseStep
}

/** What there is to do before the app ends, in the order [AppCloser] does it. */
interface CloseWork {
    /** The heater is on and closing would leave it on. */
    val heaterStaysOn: Boolean

    /** Parts the device has not confirmed to be off yet. */
    val notConfirmed: Set<SwitchPart>

    /** Switches off what must not go on without the app, with [heaterOff] also the heater, and disconnects. */
    suspend fun switchOff(heaterOff: Boolean)

    /** The user stays after [switchOff]: connects the device again, so what is open is caught up with. */
    fun comeBack()

    /** Writes the running session and everything that waits for being saved. */
    suspend fun save()

    /** The last automatic backup. */
    suspend fun backUp()

    /** The window code can be stuck from now on: everything goes on without the event thread and shows nothing. */
    fun withoutWindow()

    /** Ends the BLE helper and removes the tray icon. */
    suspend fun release()
}

/**
 * Closing the window of the desktop app (inbox/vapo-app#137). Before, the BLE helper was ended first and everything
 * else after it, so a workflow could not switch pump and heater off any more.
 *
 * - **Order:** switch off and disconnect while the helper still works, then save, then end the helper.
 * - **The window always closes:** each part has a time limit and an error in it is only logged. A part that hangs
 *   (a network folder that does not answer) is left behind, not waited for.
 * - **The user hears of it** when the device does not confirm the switch-off ([CloseStep.NotConfirmed]).
 * - Closing once more while a question is open takes the safe answer: switch off and quit, or just quit.
 *
 * @param scope the scope of the app on the Swing event thread; all methods except [endNow] belong there too
 * @param exit ends the app
 * @param lastResort called before saving: has to end the process some time later if [exit] is never reached
 */
class AppCloser(
    private val scope: CoroutineScope,
    private val work: CloseWork,
    private val exit: () -> Unit,
    private val lastResort: () -> Unit = {},
) {
    private val _step = MutableStateFlow<CloseStep>(CloseStep.Open)
    val step: StateFlow<CloseStep> = _step.asStateFlow()

    /** Everything is done or left behind; [endNow] has nothing to do any more. */
    @Volatile
    private var finished = false

    /** The user wants to close the window. */
    fun requestClose() {
        when (step.value) {
            CloseStep.Open -> if (work.heaterStaysOn) _step.value = CloseStep.AskAboutHeater else switchOffAndQuit(heaterOff = false)
            CloseStep.AskAboutHeater -> switchOffAndQuit(heaterOff = true)
            is CloseStep.NotConfirmed -> quit()
            CloseStep.SwitchingOff, CloseStep.Saving -> Unit
        }
    }

    /** "Cancel" in the question about the heater. */
    fun cancel() {
        _step.compareAndSet(CloseStep.AskAboutHeater, CloseStep.Open)
    }

    /** Closes; [heaterOff] is the answer to the question about the heater. Without a question it stays as it is. */
    fun switchOffAndQuit(heaterOff: Boolean) {
        _step.value = CloseStep.SwitchingOff
        scope.launch {
            within(SWITCH_OFF_MS, "switching off") { work.switchOff(heaterOff) }
            val open = work.notConfirmed
            if (open.isEmpty())
                quit()
            else
                _step.value = CloseStep.NotConfirmed(open)
        }
    }

    /** "Reconnect" after [CloseStep.NotConfirmed]: the window stays open. */
    fun stayOpen() {
        if (step.value !is CloseStep.NotConfirmed)
            return
        _step.value = CloseStep.Open
        work.comeBack()
    }

    /** Saves and ends the app; nothing stops it from here on. */
    fun quit() {
        if (step.value == CloseStep.Saving)
            return
        _step.value = CloseStep.Saving
        lastResort()
        scope.launch {
            within(SAVE_MS, "saving") { work.save() }
            within(BACKUP_MS, "the backup") { work.backUp() }
            within(RELEASE_MS, "ending the helper") { work.release() }
            finished = true
            exit()
        }
    }

    /**
     * The process is being ended from outside (Windows logs off or shuts down, `kill` on Linux): nobody can be asked,
     * so pump and heater go off, unless the user has just decided to leave the heater on. Blocks at most
     * [END_NOW_MS], Windows gives a program about 5 s. For a shutdown hook, not for the event thread.
     *
     * A device that does not answer must not cost the session as well: after [END_NOW_SWITCH_OFF_MS] the data is saved,
     * while the switch-off goes on for the time that is left.
     */
    fun endNow() {
        if (finished)
            return
        work.withoutWindow()
        val job = scope.launch {
            val switchOff = if (step.value == CloseStep.Saving) null
                else scope.launch { logged("switching off") { work.switchOff(heaterOff = true) } }
            withTimeoutOrNull(END_NOW_SWITCH_OFF_MS) { switchOff?.join() }
            logged("saving") { work.save() }
            switchOff?.join()
        }
        val done = runBlocking { withTimeoutOrNull(END_NOW_MS) { job.join() } } != null
        systemLog.note(TAG, "Ended from outside: " + if (done) "switched off and saved" else "not done within $END_NOW_MS ms")
    }

    /** Runs [block] for at most [limitMs]. In a job of its own, because a blocking file call cannot be cancelled. */
    private suspend fun within(limitMs: Long, what: String, block: suspend () -> Unit) {
        val job = scope.launch { logged(what, block) }
        if (withTimeoutOrNull(limitMs) { job.join() } == null)
            systemLog.note(TAG, "$what took longer than $limitMs ms, going on without it", warning = true)
        job.cancel()
    }

    @Suppress("TooGenericExceptionCaught") // whatever goes wrong, the next part has to run and the window has to close
    private suspend fun logged(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            systemLog.failure(TAG, "$what failed", e)
        }
    }

    companion object {
        /** More than the limit in the controller (6 s), only for the case that that one does not work. */
        const val SWITCH_OFF_MS = 8_000L
        const val SAVE_MS = 5_000L

        /** So a network folder that hangs cannot keep the app open. */
        const val BACKUP_MS = 5_000L
        const val RELEASE_MS = 5_000L

        const val END_NOW_MS = 4_500L

        /** So long saving waits for the switch-off in [endNow], so the session has its end; the rest is for saving. */
        const val END_NOW_SWITCH_OFF_MS = 3_000L

        /** Longest time from [quit] to the end of the process; the parts above need at most 15 s. */
        const val LAST_RESORT_MS = 20_000L
    }
}
