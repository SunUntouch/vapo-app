package sunny.app.sb.vapo.workflow

import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.LimitRefusal
import sunny.app.sb.vapo.device.LimitRefusedException
import sunny.app.sb.vapo.device.OwedOff
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.history.EventKind
import sunny.app.sb.vapo.history.RunLog

/** A device target this close counts as the wanted one. */
private const val TARGET_TOLERANCE_C = 0.5

/** State of the workflow execution for the UI. */
sealed interface RunState {
    data object Idle : RunState

    data class Running(
        val workflow: Workflow,
        val stepIndex: Int,
        /** Remaining time of the current step (wait/pump), null while heating up. */
        val remainingSec: Int? = null,
        /** Position in the execution plan (repeats unrolled) and its length, for the progress. */
        val planIndex: Int = stepIndex,
        val planSize: Int = workflow.steps.size,
        /** Paused by the user: time stands still, the pump is off. */
        val paused: Boolean = false,
        /** A [WorkflowStep.WaitForTap] waits for "continue". */
        val waitingForTap: Boolean = false,
    ) : RunState {
        val step: WorkflowStep get() = workflow.steps[stepIndex]

        /** Only the user brings it on, paused or at a "continue": that has no end of its own. */
        val waitsForUser: Boolean get() = paused || waitingForTap

        /**
         * What the user should do before "continue" ("put on the other balloon"), null = nothing or not waiting. Part of
         * the state, not only an event: whoever looks later has to see it as well (inbox/vapo-app#145).
         */
        val waitingText: String? get() = (step as? WorkflowStep.WaitForTap)?.text?.takeIf { waitingForTap && it.isNotBlank() }
    }

    data class Finished(val workflow: Workflow) : RunState
    data class Cancelled(val workflow: Workflow) : RunState
    data class Failed(val workflow: Workflow, val reason: RunFailure) : RunState
}

/** Why a workflow failed; the UI turns it into text. */
sealed interface RunFailure {
    data class Unsupported(val model: DeviceModel, val missing: Set<Capability>) : RunFailure
    data object Disconnected : RunFailure
    /** The workflow has a [WorkflowStep.Unknown]; nothing was sent to the device. */
    data object UnknownStep : RunFailure
    data class HeatTimeout(val celsius: Double) : RunFailure
    /** A boost mode of the workflow cannot stay below the safety limit (inbox/vapo-app#135). */
    data class AboveLimit(val refusal: LimitRefusal) : RunFailure
    /** The heat watch of the safety limits ended the run, because it switches the heater off (inbox/vapo-app#136). */
    data object SafetyOff : RunFailure
    /** Paused or waiting for "continue" for longer than the hose mode heats without a draw (inbox/vapo-app#136). */
    data object HoseIdle : RunFailure
    /** The device did not switch its heater on for a "heat to" step, although it was asked several times. */
    data object HeaterStaysOff : RunFailure
    /**
     * The heater went off while the run was paused or waited for "continue" (the device's own switch-off, or by hand),
     * and the next step needs it hot (inbox/vapo-app#150).
     */
    data object HeaterOffInWait : RunFailure
    /**
     * Somebody switched the heater off while a step was running, in the app or at the device; the device's own switch-off
     * looks the same. Off means off: no later step may heat again (inbox/vapo-app#162).
     */
    data object HeaterSwitchedOff : RunFailure
    /** With its repeats the workflow has more than [MAX_PLAN_STEPS] steps; nothing was sent to the device. */
    data object TooManySteps : RunFailure
    /** Unexpected error, e.g. a failed BLE write; [detail] is the technical message. */
    data class Error(val detail: String) : RunFailure
}

/**
 * Whether the connection a run started on ([startedOn], a [Vaporizer.connectionCount]) is gone: the
 * device is not connected, or it is connected again through a newer connection. The second part
 * catches a drop and an immediate reconnect that an observer of the [StateFlow]s never saw as
 * "disconnected" (inbox/vapo-app#92).
 */
internal fun connectionLost(state: ConnectionState, connections: Int, startedOn: Int): Boolean =
    state != ConnectionState.Connected || connections != startedOn

/** Ends a workflow with [failure]. */
class WorkflowException(val failure: RunFailure, cause: Throwable? = null) : Exception(failure.toString(), cause)

/**
 * Runs [Workflow]s on a [Vaporizer], only one at a time.
 *
 * Safety rules:
 * - After a pump step the pump is **always** switched off again, also on cancel, and also when the
 *   switch-on itself was cancelled or failed (it may have reached the device).
 * - With [Workflow.heaterOffAtEnd] the heater is switched off at the end, on cancel and on failure.
 * - If the connection drops, the workflow ends with [RunState.Failed] at once, also while paused or
 *   waiting for "continue", and also when the device is connected again right away: it never goes on
 *   by itself on a device that may have restarted meanwhile. Nothing is written to a device without a
 *   connection.
 * - A heater that somebody switches off ends the workflow ([RunFailure.HeaterSwitchedOff]), so no later step heats again.
 * - Every switch-off goes through [OwedOff]: one that could not be sent, or that the device does not
 *   confirm, is repeated and caught up with on the next connection (inbox/vapo-app#98, #134).
 * - A workflow with a step this version does not know ([WorkflowStep.Unknown]) does not start at all: running the rest
 *   could leave out the step that switches the heater or the pump off (inbox/vapo-app#140). The same for one that is too
 *   long ([Workflow.hasTooManySteps]).
 * - When the safety limits or the idle switch-off of the hose switch the heater off, they [end] the workflow as well: its
 *   next step would heat again.
 * - A heater that went off while the run was paused or waited for "continue" stays off: the run fails instead of pumping
 *   cold air, unless its next step heats again anyway, see [awaitUser].
 * - Waiting for a temperature is limited to [MAX_HEAT_WAIT_MS]. When a step has to switch the heater on ("heat to",
 *   "heater on", a heat mode), it is checked right after that it is on, see [verifyHeaterOn].
 * - Every target the workflow writes is **checked**: if the device still reports the old value,
 *   it is written again (up to [TARGET_ATTEMPTS] times, without holding up the step), and read once
 *   more [TARGET_RECHECK_MS] later in case the device dropped it, see [verifyTarget].
 *
 * Everything it does goes into the [log] (run log of the session), with millisecond times.
 */
class WorkflowRunner(
    private val scope: CoroutineScope,
    /**
     * Milliseconds of a clock that keeps running while the phone sleeps; steps end at a fixed time on
     * it. The virtual time in tests.
     */
    private val clock: () -> Long = { sunny.app.sb.vapo.util.realtimeMillis() },
    /** Run log of the session; null = no logging (tests). */
    private val log: RunLog? = null,
    /** Keeps switch-offs until the device reports them; the app shares one with the controller. */
    private val owedOff: OwedOff = OwedOff(clock),
    /**
     * A run (its job from [start]) decides about the pump or the heater from now on: a step has switched it on,
     * or the run will switch the heater off at its end. Timers from before the run must not interfere then.
     */
    private val onTakenOver: (run: Job, part: SwitchPart) -> Unit = { _, _ -> },
) {

    private val _state = MutableStateFlow<RunState>(RunState.Idle)
    val state: StateFlow<RunState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Notices from [WorkflowStep.Notify] for snackbar/notification (text written by the user). */
    val events: SharedFlow<String> = _events.asSharedFlow()

    private var job: Job? = null

    /** The job of the run whose steps are being executed; [job] is already the next one while this one ends. */
    private var currentRun: Job? = null

    private val _startedRuns = MutableStateFlow(0)

    /** Counts the runs that started, so that a new run is told from the one before, also of the same workflow. */
    val startedRuns: StateFlow<Int> = _startedRuns.asStateFlow()

    /** Checks the last target written by the workflow; a newer write replaces it. */
    private var verifyJob: Job? = null

    /** Checks that the heater went on; a newer switch-on replaces it. */
    private var heaterCheck: Job? = null

    /** The heater went off while the run waited for the user, and no step has decided about it since, see [awaitUser]. */
    private var wentCold = false

    /** A step switched the heater on and none has switched it off since, see [watchHeater]. */
    private var wantsHeat = false

    /** The run that [end] has ended, and why. */
    private var endedFor: Pair<Job, RunFailure>? = null

    /** Pause requested by the user; the running steps wait while it is set. */
    private val paused = MutableStateFlow(false)

    /** Counts "continue" taps; a [WorkflowStep.WaitForTap] waits for the next one. */
    private val taps = MutableStateFlow(0)

    val isRunning: Boolean get() = _state.value is RunState.Running

    /** Pauses the running workflow: countdowns stop and a running pump is switched off. */
    fun pause() {
        if (isRunning && !paused.value) {
            paused.value = true
            log?.add(EventKind.Pause)
        }
        refresh()
    }

    /** Continues after [pause]; a paused pump step switches the pump on again. */
    fun resume() {
        if (paused.value)
            log?.add(EventKind.Resume)
        paused.value = false
        refresh()
    }

    /** "Continue" for a [WorkflowStep.WaitForTap] (also ends a pause). */
    fun continueTap() {
        if (isRunning)
            log?.add(EventKind.TapContinue)
        paused.value = false
        taps.value++
        refresh()
    }

    /** Puts the pause flag into the running state right away (the UI shows it at once). */
    private fun refresh() {
        val st = _state.value as? RunState.Running ?: return
        _state.value = st.copy(paused = paused.value)
    }

    /**
     * Starts [workflow] on [device]. A running workflow is cancelled first.
     * If the device lacks required capabilities, the workflow ends immediately with [RunState.Failed].
     *
     * Returns the job of exactly this run, for callers that wait for its end. A switch-off still owed to
     * the device stays owed until a step switches that part on again.
     */
    fun start(workflow: Workflow, device: Vaporizer): Job {
        val previous = job
        return scope.launch {
            // Finish the old workflow completely first (including clean-up), otherwise its
            // "heater off" could interfere with the new one.
            previous?.cancelAndJoin()
            run(workflow, device)
        }.also { job = it }
    }

    fun cancel() {
        job?.cancel()
    }

    /**
     * Ends the running workflow because of [reason]: with the same clean-up as [cancel], but it counts as failed, so
     * the control page and the run log say why. Returns that workflow, null if none is running.
     */
    fun end(reason: RunFailure): Workflow? {
        val running = _state.value as? RunState.Running ?: return null
        endedFor = currentRun?.let { it to reason }
        job?.cancel()
        return running.workflow
    }

    /**
     * Cancels the running workflow now and returns a waiter for its clean-up (heater off, "cancelled"
     * in the run log): it waits at most [timeoutMs] and returns false when the clean-up did not finish
     * in time. The job is taken at the call, so a workflow started later is never waited for or cancelled.
     */
    fun cancelForCleanup(timeoutMs: Long = CANCEL_TIMEOUT_MS): suspend () -> Boolean {
        val running = job ?: return { true }
        running.cancel()
        return { withTimeoutOrNull(timeoutMs) { running.join() } != null }
    }

    /** Resets a finished state (finished/failed/cancelled) back to [RunState.Idle]. */
    fun dismiss() {
        if (!isRunning) _state.value = RunState.Idle
    }

    @Suppress("SuspendFunSwallowedCancellation", "TooGenericExceptionCaught") // rethrown / see the last catch
    private suspend fun run(workflow: Workflow, device: Vaporizer) {
        paused.value = false
        if (workflow.hasUnknownStep) {
            _state.value = RunState.Failed(workflow, RunFailure.UnknownStep)
            return
        }
        if (workflow.hasTooManySteps) {
            _state.value = RunState.Failed(workflow, RunFailure.TooManySteps)
            return
        }
        val missing = workflow.requiredCapabilities - device.capabilities
        if (missing.isNotEmpty()) {
            _state.value = RunState.Failed(workflow, RunFailure.Unsupported(device.model, missing))
            return
        }
        val ownJob = currentCoroutineContext().job
        currentRun = ownJob
        wentCold = false
        wantsHeat = false
        _startedRuns.value++
        try {
            // Not before: from here on finish() is certain
            if (workflow.heaterOffAtEnd)
                takenOver(SwitchPart.Heater)
            coroutineScope {
                // A dropped connection ends the workflow with a failure (coroutineScope rethrows it).
                // Not "wait for Disconnected": the controller reconnects at once, so the watcher may
                // only get to look at "connecting" or even at the next connection (inbox/vapo-app#92).
                val startedOn = device.connectionCount.value
                if (connectionLost(device.connectionState.value, startedOn, startedOn))
                    throw WorkflowException(RunFailure.Disconnected)
                val watcher = launch {
                    combine(device.connectionState, device.connectionCount) { st, n -> connectionLost(st, n, startedOn) }
                        .first { it }
                    throw WorkflowException(RunFailure.Disconnected)
                }
                val heaterWatch = launch { watchHeater(device) }
                val plan = workflow.executionPlan()
                log?.add(EventKind.RunStart, number = plan.size.toLong(), text = workflow.name)
                plan.forEachIndexed { p, planned -> execute(workflow, planned.index, planned.step, device, p, plan.size, this) }
                // The last check must not hold up the end (heater off)
                verifyJob?.cancel()
                // A run that leaves the heater on has not done its work before it is
                if (workflow.heaterOffAtEnd)
                    heaterCheck?.cancel()
                else
                    heaterCheck?.join()
                watcher.cancel()
                heaterWatch.cancel()
            }
            finish(workflow, device)
            log?.add(EventKind.RunFinished, text = workflow.name)
            _state.value = RunState.Finished(workflow)
        } catch (e: CancellationException) {
            finish(workflow, device)
            val reason = endedFor?.takeIf { it.first === ownJob }?.second
            if (reason == null) {
                log?.add(EventKind.RunCancelled, text = workflow.name)
                _state.value = RunState.Cancelled(workflow)
            } else {
                log?.addFailure(reason)
                _state.value = RunState.Failed(workflow, reason)
            }
            throw e
        } catch (e: WorkflowException) {
            finish(workflow, device)
            log?.addFailure(e.failure)
            _state.value = RunState.Failed(workflow, e.failure)
        } catch (e: Throwable) {
            // Errors too (seen before: NoClassDefFoundError in a logger): on the PC the app lives on after
            // one, so without this the run would stay "running" and the heater on. Not rethrown: the
            // process has to live to see the switch-off confirmed.
            finish(workflow, device)
            log?.add(EventKind.RunFailed, text = e.message ?: e.toString())
            _state.value = RunState.Failed(workflow, RunFailure.Error(e.message ?: e.toString()))
        }
    }

    /**
     * Runs one step. [background] is the workflow's scope: the target checks run there, beside the
     * step, and end with the workflow.
     */
    private suspend fun execute(
        workflow: Workflow, index: Int, step: WorkflowStep, device: Vaporizer, planIndex: Int, planSize: Int,
        background: CoroutineScope,
    ) {
        @Suppress("SuspendFunSwallowedCancellation") // false positive: CancellationException is rethrown or the block is NonCancellable
        fun running(remaining: Int? = null, waitingForTap: Boolean = false) {
            _state.value = RunState.Running(workflow, index, remaining, planIndex, planSize, paused.value, waitingForTap)
        }
        // A pause between steps holds before the next one starts
        awaitNotPaused(device) { running() }
        running()
        val stepStartedAt = clock()
        log?.add(EventKind.StepStart, number = index.toLong(), step = step)
        when (step) {
            is WorkflowStep.SetTarget -> {
                // What the device really gets (Venty max. 210 °C, less with a safety limit in a boost
                // mode), otherwise we would wait for a value it never reaches.
                awaitAllowedMode(device)
                val target = device.allowedTarget(step.celsius)
                sendTarget(device, target, null, stepStartedAt, background)
                ensureHeaterOn(device, background)
                if (step.waitUntilReached) {
                    val reached = withTimeoutOrNull(MAX_HEAT_WAIT_MS) { awaitReached(device, step.celsius, target) }
                    if (reached == null) throw WorkflowException(RunFailure.HeatTimeout(target))
                }
            }
            is WorkflowStep.Heater ->
                if (step.on) ensureHeaterOn(device, background, writeAlways = true)
                else heaterOff(device)
            is WorkflowStep.SetHeatMode ->
                if (step.mode == HeatMode.Off) heaterOff(device)
                else heatIn(step.mode, device)
            is WorkflowStep.Wait -> countdown(device, step.seconds * 1_000L, onPause = { running(it) }) { running(it) }
            is WorkflowStep.Pump -> {
                // Target changes while pumping that were already sent (by index in "during")
                val sent = mutableSetOf<Int>()
                pumpFor(device, step.seconds * 1_000L, onPause = { running(it) }) { remaining ->
                    running(remaining)
                    sendDueTargets(device, step.during, step.seconds - remaining, sent, stepStartedAt, background)
                }
                // The step ended normally (pump already off, so the write does not lengthen it):
                // send what a late tick after the phone slept skipped
                sendDueTargets(device, step.during, Int.MAX_VALUE, sent, stepStartedAt, background)
            }
            is WorkflowStep.FillBalloon -> {
                // Like a pump step, but with the measured (millisecond) time of the balloon
                val sent = mutableSetOf<Int>()
                // Whole seconds of the balloon (rounded down): the ticks fall on the remaining
                // whole seconds, so this way a change is never sent early, at most a fraction late
                val length = (step.ms / 1_000).toInt()
                pumpFor(device, step.ms, onPause = { running(it) }) { remaining ->
                    running(remaining)
                    sendDueTargets(device, step.during, length - remaining, sent, stepStartedAt, background)
                }
                // The step ended normally (pump already off): send what no tick reached. The ticks
                // fall on the remaining whole seconds, so with a fractional balloon time (40.5 s) a
                // change in its last started second only becomes due at the end; also a late tick
                // after the phone slept, and changes behind the end that older versions stored.
                sendDueTargets(device, step.during, Int.MAX_VALUE, sent, stepStartedAt, background)
            }
            is WorkflowStep.Notify -> _events.tryEmit(step.text)
            is WorkflowStep.WaitForTap -> {
                // Tell the user (snackbar, notification, watch), then wait for "continue"
                if (step.text.isNotBlank())
                    _events.tryEmit(step.text)
                val before = taps.value
                running(waitingForTap = true)
                awaitUser(device) { taps.first { it > before } }
            }
            // Unrolled by the execution plan; never executed itself
            is WorkflowStep.Repeat -> Unit
            // [run] refuses such a workflow; should one get here, it ends with the usual clean-up
            is WorkflowStep.Unknown -> throw WorkflowException(RunFailure.UnknownStep)
        }
    }

    /**
     * Pumps for [durationMs]; a pause switches the pump off, continuing switches it on again.
     *
     * The switch-on is inside the `try`: cancelled or failed right then, it may still have reached the
     * device, and the pump would run without a limit (inbox/vapo-app#134). The switch-off goes through
     * [OwedOff]: without a connection nothing is written (seen 17.12.2026: "Pump OFF" during a reconnect
     * ended in "Characteristic not found"), it follows as soon as the device is back.
     */
    private suspend fun pumpFor(device: Vaporizer, durationMs: Long, onPause: (Int) -> Unit, onTick: suspend (Int) -> Unit) {
        failIfWentCold()
        try {
            pumpOn(device)
            countdown(
                device,
                durationMs,
                onPause = { remaining -> onPause(remaining); owedOff.switchOff(device, SwitchPart.Pump) },
                onResume = { pumpOn(device) },
                onTick = onTick,
            )
        } finally {
            owedOff.switchOff(device, SwitchPart.Pump)
        }
    }

    private suspend fun pumpOn(device: Vaporizer) {
        takeOver(device, SwitchPart.Pump).send { setPump(true) }
        takenOver(SwitchPart.Pump)
    }

    /** A mode the safety limit does not allow ends the workflow with the reason. */
    private suspend fun Vaporizer.setModeWithinLimit(mode: HeatMode) = try {
        setHeatMode(mode)
    } catch (e: LimitRefusedException) {
        log?.addLimit(LimitRefusal.LOG_MODE, e.refusal)
        throw WorkflowException(RunFailure.AboveLimit(e.refusal), e)
    }

    /** Waits until the device reports [target], the target sent for [celsius], as reached. */
    private suspend fun awaitReached(device: Vaporizer, celsius: Double, target: Double) {
        // Also what is allowed now: a lower limit or a boost mode chosen meanwhile lowers it
        while (true) {
            val s = device.state.first {
                device.refusalOf(it.heatMode) != null || isReached(it, target) || isReached(it, device.allowedTarget(celsius))
            }
            if (device.refusalOf(s.heatMode) == null)
                return
            awaitAllowedMode(device)
        }
    }

    /**
     * A mode the safety limit refuses, chosen on the device, is about to be corrected ([Vaporizer.leaveMode]). What
     * it allows meanwhile (the lowest target) is no answer to what a step may heat to, so this waits for the
     * correction. If that does not work, the workflow ends with the reason.
     */
    private suspend fun awaitAllowedMode(device: Vaporizer) {
        val refusal = device.refusalOf(device.state.value.heatMode) ?: return
        withTimeoutOrNull(MODE_CORRECTION_MS) { device.state.first { device.refusalOf(it.heatMode) == null } }
            ?: run {
                log?.addLimit(LimitRefusal.LOG_MODE, refusal)
                throw WorkflowException(RunFailure.AboveLimit(refusal))
            }
    }

    private fun takenOver(part: SwitchPart) {
        currentRun?.let { onTakenOver(it, part) }
    }

    /** A step switches [part] on; without a connection the workflow fails and an open switch-off stays owed. */
    private fun takeOver(device: Vaporizer, part: SwitchPart): OwedOff.SwitchOn =
        owedOff.takeOver(device, part) ?: throw WorkflowException(RunFailure.Disconnected)

    /**
     * Switches the heater on if it is off; with [writeAlways] "on" is also sent to a heater that is on. A switch-off that
     * was still owed is dropped; its "off" may be on the way without showing in the state yet, so "on" is sent then too.
     * Whether the heater really went on is checked in [background], beside the step.
     */
    private suspend fun ensureHeaterOn(device: Vaporizer, background: CoroutineScope, writeAlways: Boolean = false) {
        val on = takeOver(device, SwitchPart.Heater)
        val wasOff = on.isOffBefore()
        if (wasOff || writeAlways)
            on.send { setHeater(true) }
        if (wasOff) {
            heaterCheck?.cancel()
            heaterCheck = background.launch { verifyHeaterOn(device, on) { setHeater(true) } }
        }
        wentCold = false
        wantsHeat = true
        takenOver(SwitchPart.Heater)
    }

    /**
     * Heats in [mode]. Whether the heater went on is checked before the next step: a "heat to" that finds it off switches
     * it on in normal mode. That costs no time, [Vaporizer.setHeatMode] returns with the answer of the device.
     */
    private suspend fun heatIn(mode: HeatMode, device: Vaporizer) {
        val on = takeOver(device, SwitchPart.Heater)
        val wasOff = on.isOffBefore()
        on.send { setModeWithinLimit(mode) }
        wentCold = false
        takenOver(SwitchPart.Heater)
        if (wasOff)
            verifyHeaterOn(device, on) { setModeWithinLimit(mode) }
        // Only now: until the heater is on, the check above looks after it
        wantsHeat = true
    }

    /** Whether this "on" has to switch a heater on. One that is on already needs no check: if it goes off, somebody wanted that. */
    private fun OwedOff.SwitchOn.isOffBefore() = offOnItsWay || !device.state.value.heaterOn

    private suspend fun heaterOff(device: Vaporizer) {
        heaterCheck?.cancel()
        wentCold = false
        wantsHeat = false
        owedOff.switchOff(device, SwitchPart.Heater)
    }

    /**
     * Ends the run when the heater goes off without a step having asked for it: by the button on the device, or by the
     * device's own switch-off, which looks the same (inbox/vapo-app#162). A switch-off in the app ends it at once through
     * [end]. A run that has not heated yet goes on: a "heater off in … minutes" planned before it may have done that.
     * While the run waits for the user it only counts for the next step that needs the heat, see [awaitUser].
     *
     * The heater has to stay off for [HEATER_OFF_SETTLE_MS]: when a step switches it off and the next one on again, the
     * reports arrive late, and a change of the mode may look like "off" for a moment.
     */
    private suspend fun watchHeater(device: Vaporizer) {
        while (true) {
            device.state.first { it.heaterOn }
            device.state.first { !it.heaterOn }
            if (withTimeoutOrNull(HEATER_OFF_SETTLE_MS) { device.state.first { it.heaterOn } } != null)
                continue
            // Off by a step, not switched on by one, or a lost "on" that is still being repeated
            if (!wantsHeat || heaterCheck?.isActive == true)
                continue
            if (isWaitingForUser)
                wentCold = true
            else
                throw WorkflowException(RunFailure.HeaterSwitchedOff)
        }
    }

    private val isWaitingForUser: Boolean
        get() = (_state.value as? RunState.Running)?.let { it.paused || it.waitingForTap } == true

    /**
     * Runs [wait], in which only the user brings the run on, and notes whether the heater went off meanwhile. After half
     * an hour the device switches itself off, and the run would then pump cold air and still end as "finished"
     * (inbox/vapo-app#150). It is not switched on again unasked, because someone may have switched it off by hand.
     *
     * It has to be on at some time during the wait, not already at its start: right after a "heat to" step the device has
     * not reported it yet. A heater that is off all the time does not count, rinsing with cold air stays possible.
     */
    private suspend fun awaitUser(device: Vaporizer, wait: suspend () -> Unit) = coroutineScope {
        var wasOn = device.state.value.heaterOn
        val watch = launch {
            device.state.first { it.heaterOn }
            wasOn = true
        }
        wait()
        watch.cancel()
        if (wasOn && !device.state.value.heaterOn)
            wentCold = true
    }

    /** Before a step that needs the heat, or goes on with it, see [awaitUser]. */
    private fun failIfWentCold() {
        if (wentCold)
            throw WorkflowException(RunFailure.HeaterOffInWait)
    }

    /**
     * A switch-on is one Bluetooth write and can get lost like any other: before inbox/vapo-app#136 the step then waited
     * [MAX_HEAT_WAIT_MS] with a cold heater. So [on] is written again with [write] while the device reports off, and after
     * [HEATER_ATTEMPTS] writes the workflow fails with [RunFailure.HeaterStaysOff].
     *
     * Only until the heater was reported on once, and only while nobody has decided about the heater since: a heater
     * that someone switched off must stay off.
     */
    private suspend fun verifyHeaterOn(device: Vaporizer, on: OwedOff.SwitchOn, write: suspend Vaporizer.() -> Unit) {
        for (attempt in 1..HEATER_ATTEMPTS) {
            if (withTimeoutOrNull(HEATER_CONFIRM_MS) { device.state.first { it.heaterOn } } != null)
                return
            // Its report may have got lost instead
            device.refreshSwitches()
            if (device.state.value.heaterOn || !on.isCurrent)
                return
            log?.add(EventKind.Error, number = attempt.toLong(), text = LOG_HEATER_STILL_OFF)
            if (attempt < HEATER_ATTEMPTS)
                writeAgain("heater on") { on.sendAgain(write) }
        }
        throw WorkflowException(RunFailure.HeaterStaysOff)
    }

    /**
     * Sends the target changes while pumping that are due [elapsed] seconds after the pump started
     * and not yet in [sent] (indexes into [during]). "Due" instead of "exactly now": a late tick
     * must not lose a change.
     *
     * Like [WorkflowStep.SetTarget], a change also switches the heater on if it is off: a workflow
     * that starts right with a balloon (no "heat to" step before it) used to pump cold air and its
     * changes only moved the target of a heater that stayed off. Pumping without changes still
     * leaves the heater as it is (rinsing with cold air stays possible).
     */
    private suspend fun sendDueTargets(
        device: Vaporizer, during: List<TimedTarget>, elapsed: Int, sent: MutableSet<Int>,
        stepStartedAt: Long, background: CoroutineScope,
    ) {
        during.forEachIndexed { i, t ->
            if (i !in sent && t.atSec <= elapsed) {
                sent += i
                val celsius = device.allowedTarget(t.celsius)
                sendTarget(device, celsius, t.atSec, stepStartedAt, background)
                ensureHeaterOn(device, background)
            }
        }
    }

    /**
     * Writes a target of the workflow, logs it ([plannedSec] = second inside a pump/balloon step, null
     * for "heat to") and starts its check in [background]. The first write stays in the step: if it
     * fails, the workflow fails as before.
     */
    private suspend fun sendTarget(
        device: Vaporizer, celsius: Double, plannedSec: Int?, stepStartedAt: Long, background: CoroutineScope,
    ) {
        val before = device.state.value.targetTemp
        // A newer target replaces the check of the older one (it would write an outdated value)
        verifyJob?.cancel()
        device.setTargetTemp(celsius)
        log?.add(EventKind.TargetSent, celsius, plannedSec?.toLong(), ms = clock() - stepStartedAt)
        verifyJob = background.launch { verifyTarget(device, celsius, before) }
    }

    /**
     * Checks that the device took [celsius] and kept it (inbox/vapo-app#6).
     *
     * Found on 19.11.2026: a change inside a balloon never arrived, although the write did not fail
     * (the temperature stayed flat at the old target). The run logs of 21.11.-02.12.2026 showed it in
     * about 7 % of the changes inside a balloon (Volcano): the write is acknowledged, the read-back
     * still shows the old value, the second write takes. So:
     * 1. [confirmTarget]: wait for the device to report the value, write again while it keeps the old one.
     * 2. [TARGET_RECHECK_MS] later, read the target again ([Vaporizer.refreshTargetTemp]): a device
     *    that dropped the value after confirming it would otherwise go unnoticed, because the Volcano
     *    never notifies a target the app wrote. If the old value is back, write once more and confirm
     *    again (no second recheck, so a stubborn device cannot keep the check busy forever).
     *
     * If the device reports a third value at any point, someone else changed the target meanwhile (by
     * hand, the device buttons): theirs wins, no retry. Limit: a hand change back to exactly the old
     * value within the recheck time looks like a dropped value and is overwritten.
     *
     * Runs beside the step, so a slow check never lengthens a pump step. Errors of a retry or a read
     * are logged, they do not end the workflow.
     */
    private suspend fun verifyTarget(device: Vaporizer, celsius: Double, before: Double?) {
        val start = clock()
        val confirmedAt = confirmTarget(device, celsius, before, start, firstAttempt = 1)
            ?: return
        delay(TARGET_RECHECK_MS)
        try {
            device.refreshTargetTemp()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log?.add(EventKind.Error, text = "recheck target: ${e.message ?: e}")
            return
        }
        val now = device.state.value.targetTemp
        when {
            near(now, celsius) ->
                log?.add(EventKind.TargetStillSet, celsius, ms = clock() - start)
            isOverridden(now, before) ->
                log?.add(EventKind.TargetOverridden, celsius, reported = now)
            else ->
            {
                log?.add(EventKind.TargetReverted, celsius, reported = now)
                val attempt = confirmedAt + 1
                log?.add(EventKind.TargetRetry, celsius, attempt.toLong())
                writeAgain("target") { device.setTargetTemp(celsius) }
                confirmTarget(device, celsius, before, start, firstAttempt = attempt)
            }
        }
    }

    /**
     * Waits up to [Vaporizer.targetConfirmMs] for the device to report [celsius]; while it still reports
     * the old value, writes it again, up to [TARGET_ATTEMPTS] writes counted from [firstAttempt] (that
     * write was already made by the caller). Returns the attempt that was confirmed, or null if someone
     * else changed the target or the device never took it.
     */
    private suspend fun confirmTarget(
        device: Vaporizer, celsius: Double, before: Double?, start: Long, firstAttempt: Int,
    ): Int? {
        val lastAttempt = firstAttempt + TARGET_ATTEMPTS - 1
        for (attempt in firstAttempt..lastAttempt) {
            val confirmed = withTimeoutOrNull(device.targetConfirmMs) { device.state.first { near(it.targetTemp, celsius) } }
            if (confirmed != null) {
                log?.add(EventKind.TargetConfirmed, celsius, attempt.toLong(), ms = clock() - start)
                return attempt
            }
            val now = device.state.value.targetTemp
            if (isOverridden(now, before)) {
                log?.add(EventKind.TargetOverridden, celsius, reported = now)
                return null
            }
            log?.add(EventKind.TargetMismatch, celsius, attempt.toLong(), reported = now)
            if (attempt == lastAttempt) {
                log?.add(EventKind.TargetGaveUp, celsius, reported = now)
                return null
            }
            log?.add(EventKind.TargetRetry, celsius, (attempt + 1).toLong())
            writeAgain("target") { device.setTargetTemp(celsius) }
        }
        return null
    }

    /** A retry [write] of [what]; its error is logged, it does not end the workflow (a [WorkflowException] does). */
    private suspend fun writeAgain(what: String, write: suspend () -> Unit) {
        try {
            write()
        } catch (e: CancellationException) {
            throw e
        } catch (e: WorkflowException) {
            throw e
        } catch (e: Exception) {
            log?.add(EventKind.Error, text = "retry $what: ${e.message ?: e}")
        }
    }

    /** The device reports a third value, neither the old one ([before]) nor ours: someone else set it. */
    private fun isOverridden(now: Double?, before: Double?): Boolean =
        now != null && before != null && !near(now, before)

    /** Same target within the display rounding (the Volcano reports tenths, the UI whole degrees). */
    private fun near(a: Double?, b: Double): Boolean = a != null && abs(a - b) < TARGET_MATCH

    /** Suspends while paused; [onPause] runs once when a pause is noticed. */
    private suspend fun awaitNotPaused(device: Vaporizer, onPause: suspend () -> Unit) {
        if (!paused.value)
            return
        onPause()
        awaitUser(device) { paused.first { !it } }
    }

    /**
     * Target reached? By the current temperature if the device reports one. The Venty never reports
     * it (always 0x8000), so there the device's own "setpoint reached" flag for this target counts.
     */
    private fun isReached(s: VaporizerState, target: Double): Boolean {
        val cur = s.currentTemp
        if (cur != null) return abs(cur - target) <= TEMP_TOLERANCE
        val tgt = s.targetTemp ?: return false
        return s.heaterOn && s.setpointReached && abs(tgt - target) < TARGET_TOLERANCE_C
    }

    /**
     * Counts [durationMs] down against a **fixed end time** on [clock]. The step therefore lasts exactly
     * [durationMs], however long the work of a tick takes (BLE writes) and even if the phone slept in
     * between. Before, every second added up "1 s wait + tick work", and the wait stood still in deep
     * sleep: with the screen off a pump step could run far too long (burst balloons).
     *
     * [onTick] gets the remaining whole seconds whenever they change; seconds missed after a late
     * wake-up are skipped. A pause is noticed at once and stops the time ([onPause] / [onResume]
     * around it); the remaining time is kept. Ends the run if the heater went off in the pause ([awaitUser]).
     */
    private suspend fun countdown(
        device: Vaporizer,
        durationMs: Long,
        onPause: suspend (Int) -> Unit = {},
        onResume: suspend () -> Unit = {},
        onTick: suspend (Int) -> Unit,
    ) {
        failIfWentCold()
        var end = clock() + durationMs
        var shown = -1
        var lastWake = clock()
        while (true) {
            if (paused.value) {
                val left = (end - clock()).coerceAtLeast(0)
                awaitUser(device) {
                    onPause(wholeSeconds(left))
                    paused.first { !it }
                }
                failIfWentCold()
                onResume()
                // The time stood still: the rest starts counting again from now
                end = clock() + left
                lastWake = clock()
            }
            // Woke up much later than the planned ~1 s (phone asleep, app busy): worth knowing
            val wake = clock()
            if (wake - lastWake > TICK_GAP_MS)
                log?.add(EventKind.TickGap, ms = wake - lastWake)
            lastWake = wake
            val left = end - clock()
            if (left <= 0)
                return
            val remaining = wholeSeconds(left)
            if (remaining != shown) {
                shown = remaining
                onTick(remaining)
            }
            // Sleep until the next whole second (or the end), measured after the tick's work;
            // a pause request wakes up early
            val rest = end - clock()
            if (rest <= 0)
                return
            val untilNextSecond = rest - (wholeSeconds(rest) - 1) * 1_000L
            withTimeoutOrNull(untilNextSecond) { paused.first { it } }
        }
    }

    /** Milliseconds as whole seconds, rounded up (0.2 s left still shows "1 s"). */
    private fun wholeSeconds(ms: Long): Int = ((ms + 999) / 1_000).toInt()

    /**
     * Switches the heater off at the end, on cancel and on failure ([Workflow.heaterOffAtEnd]). If that
     * does not work now, [OwedOff] keeps at it, so the heater does not stay on until the device's own
     * auto-off (inbox/vapo-app#98).
     */
    private suspend fun finish(workflow: Workflow, device: Vaporizer) {
        if (workflow.heaterOffAtEnd)
            owedOff.switchOff(device, SwitchPart.Heater)
    }

    companion object {
        /** Longest wait for a cancelled workflow's clean-up when the user disconnects (ms). */
        const val CANCEL_TIMEOUT_MS = 5_000L

        /** Deviation below which a temperature counts as reached (°C). */
        const val TEMP_TOLERANCE = 1.5

        /** Maximum waiting time while heating up. */
        const val MAX_HEAT_WAIT_MS = 20 * 60 * 1000L

        /** Longest wait for the way out of a mode the safety limit refuses: one attempt with lost writes takes about 8 s. */
        const val MODE_CORRECTION_MS = 15_000L

        /**
         * Time after a confirmed target until it is read again (a device that drops it after confirming).
         * Long enough to be a real second look, short enough to fix it early in a 40 s balloon.
         */
        const val TARGET_RECHECK_MS = 2_000L

        /** Writes of one target at most per confirmation round (the first one plus retries). */
        const val TARGET_ATTEMPTS = 3

        /** Targets closer than this count as the same (°C). */
        const val TARGET_MATCH = 0.6

        /** Time the device gets to report the heater on before it is asked; the Volcano reports it in some 10 ms. */
        const val HEATER_CONFIRM_MS = 1_000L

        /**
         * A heater that nobody switched off for the run has to stay off this long before it ends the run. Longer than
         * [HEATER_CONFIRM_MS], so that an "on" that got lost is noticed first.
         */
        const val HEATER_OFF_SETTLE_MS = 2_000L

        /** Writes of one "heater on" at most (the first one plus retries). */
        const val HEATER_ATTEMPTS = 3

        /** Run log (an `Error` entry, readable by older versions): still off after "on"; number = attempt. */
        const val LOG_HEATER_STILL_OFF = "heater-still-off"

        /** A countdown wake-up this much later than the last one is logged as a gap. */
        const val TICK_GAP_MS = 2_500L
    }
}
