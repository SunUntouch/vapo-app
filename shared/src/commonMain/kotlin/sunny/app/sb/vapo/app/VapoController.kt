package sunny.app.sb.vapo.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.util.runCatchingCancellable
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.ble.BleLog
import sunny.app.sb.vapo.history.EventKind
import sunny.app.sb.vapo.history.RunLog
import sunny.app.sb.vapo.history.addBleEntry
import sunny.app.sb.vapo.history.followDevice
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.ble.LoggingBleConnection
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.LimitRefusal
import sunny.app.sb.vapo.device.LimitRefusedException
import sunny.app.sb.vapo.device.OffEvent
import sunny.app.sb.vapo.device.OwedOff
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.device.VentyDevice
import sunny.app.sb.vapo.device.VolcanoDevice
import sunny.app.sb.vapo.device.switchOffIn
import sunny.app.sb.vapo.workflow.IncompatibilityReason
import sunny.app.sb.vapo.workflow.RunFailure
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRecorder
import sunny.app.sb.vapo.workflow.WorkflowRunner
import sunny.app.sb.vapo.workflow.incompatibilityReasons
import sunny.app.sb.vapo.workflow.WorkflowStep
import sunny.app.sb.vapo.sim.DemoBlePlatform

/**
 * Central app logic, independent of platform and UI: scanning, connecting, executing commands.
 *
 * - Lives as long as the app (Android: in VapoApplication), so connections survive a screen
 *   rotation or an activity restart.
 * - The UI only observes StateFlows and calls methods; it does no Bluetooth itself.
 * - Errors are not thrown into the UI but end up in [message] (snackbar) as typed [AppMessage].
 *
 * The class itself holds the active device, connecting and leaving it, the commands to it and the message. What has a
 * state and rules of its own is a part ([ConnectionLoop], [DeviceSearch], [KeepAlive], [AfterConnecting],
 * [RecordingMode], [TourDevice], [ImportInbox], [TimedPump], [HeaterOffLater] ...); the class connects the parts.
 * What the UI asks of a part is mostly an extension function in the file of that part ([startRecording],
 * [offerImport]), and so are small actions without a state ([togglePump], [runVoice]).
 *
 * Currently exactly one device is active at a time. Several in parallel would be possible because
 * every device has its own connection; [activeDevice] would just have to become a list.
 */
class VapoController(
    private val platform: BlePlatform,
    private val scope: CoroutineScope,
    /** Setting "keep the device on while the app is connected" (read on every check). */
    keepAliveEnabled: () -> Boolean = { false },
    /** Setting "end the recording when the heater is switched off" (read on every check). */
    recordStopOnHeaterOff: () -> Boolean = { false },
    /** Stop time of the balloon chosen for the manual pump (ms), null = no limit; read on every switch-on. */
    private val manualPumpLimitMs: () -> Long? = { null },
    /** Recording option: pauses at least this long become "wait for tap"; null = real time. */
    recordLongPauseAsTapSec: () -> Int? = { null },
    /** Settings of the hose mode (read on every use). */
    hoseSettings: () -> HoseSettings = { HoseSettings() },
    /** Clock for step lengths, recordings and the heater-off delay (keeps running in deep sleep). */
    clock: () -> Long = { sunny.app.sb.vapo.util.realtimeMillis() },
    /** Setting "record a run log" (read on every event). */
    runLogEnabled: () -> Boolean = { true },
    /** Optional safety limits (#11): target limit and heat watch (read on every use). */
    private val safetySettings: () -> SafetySettings = { SafetySettings() },
) {
    /** All BLE traffic for the debug view. */
    val bleLog = BleLog()

    /**
     * Run log of the current session (workflow steps and writes, what the device reports, manual
     * commands, errors); the session recorder stores it with the session.
     */
    val runLog = RunLog(runLogEnabled)

    /**
     * Switch-offs of pump and heater that the device has not confirmed yet (inbox/vapo-app#134). Every
     * switch-off of the app goes through it, and every deliberate switch-on takes it back first.
     */
    val owedOff = OwedOff(clock, log = { runLog.add(EventKind.Error, text = it) })

    /** Executes workflows (command chains) on the active device. */
    val workflowRunner = WorkflowRunner(scope, clock, runLog, owedOff, ::takenOverByRun)

    /** Recording mode: records the operation as a workflow. */
    val recorder = WorkflowRecorder(scope, clock = clock, longPauseAsTapSec = recordLongPauseAsTapSec)

    /** Search for devices nearby. */
    internal val search = DeviceSearch(platform, scope, ::report)

    val foundDevices: StateFlow<List<FoundDevice>> get() = search.found
    val scanning: StateFlow<Boolean> get() = search.scanning

    private val _active = MutableStateFlow<Vaporizer?>(null)
    val activeDevice: StateFlow<Vaporizer?> = _active.asStateFlow()

    private val _closing = MutableStateFlow<Vaporizer?>(null)

    /**
     * Device the user just disconnected while its workflow is still cancelling (heater off, run log).
     * Null otherwise. The session recorder keeps the session open for it.
     */
    val closingDevice: StateFlow<Vaporizer?> = _closing.asStateFlow()

    /** Hose mode of the Volcano: hit countdown and counter, stairs, idle switch-off. */
    val hose = HoseMode(this, scope, hoseSettings, clock, { sunny.app.sb.vapo.util.currentTimeMillis() })

    private val _message = MutableStateFlow<AppMessage?>(null)
    /** Latest message for the UI (snackbar); acknowledge with [clearMessage]. */
    val message: StateFlow<AppMessage?> = _message.asStateFlow()

    /** Safety limits (#11): writes targets above the limit back and watches long heating without operation. */
    val safety = SafetyWatch(this, scope, safetySettings, clock)

    private val timedPump = TimedPump(scope, clock, owedOff, ::report)

    private val heaterOffLater = HeaterOffLater(scope, clock, owedOff)

    /**
     * A step of [run] switched [part] on: timers from before must not switch it off any more. Not already at the
     * start of the workflow: a run stopped before that step would leave the pump or the heater on for good.
     */
    private fun takenOverByRun(run: Job, part: SwitchPart) = when (part) {
        SwitchPart.Pump -> timedPump.cancelLimit()
        SwitchPart.Heater -> heaterOffLater.takenBy(run)
    }

    /** Start and end of a recording with [recorder]. */
    internal val recording = RecordingMode(recorder, _active, workflowRunner, bleLog, ::report, recordStopOnHeaterOff)

    /**
     * Workflow draft of a recording that ended automatically (heater switched off, if the setting says so).
     * The UI opens it in the editor and calls [consumeAutoRecorded].
     */
    val autoRecorded: StateFlow<Workflow?> get() = recording.autoRecorded

    init {
        val keepAlive = KeepAlive(keepAliveEnabled, workflowRunner.state, owedOff, clock, bleLog)
        scope.launch { keepAlive.follow(_active) }
        scope.launch { owedOff.follow(_active) }
        scope.launch { owedOff.events.collect(::reportOff) }
        scope.launch { recording.followHeater() }
        scope.launch { runLog.followDevice(_active) }
        bleLog.addListener(runLog::addBleEntry)
    }

    /** Tells the user about a switch-off the device did not confirm, and when it is off after all. */
    private fun reportOff(event: OffEvent) {
        when (event) {
            is OffEvent.Unconfirmed -> _message.value = AppMessage.SwitchOffOpen(event.part)
            is OffEvent.OffLate -> _message.value = AppMessage.SwitchedOffLate(event.part)
            is OffEvent.TakenOver -> _message.compareAndSet(AppMessage.SwitchOffOpen(event.part), null)
        }
    }

    /**
     * Searches for devices for some seconds. Only known models end up in [foundDevices]; devices
     * seen several times are merged by address (RSSI updated).
     */
    fun startScan() = search.start()

    fun stopScan() = search.stop()

    /** Clears the list and searches again, e.g. after switching the demo devices on or off. */
    fun rescan() = search.restart()

    private val _connectionChoices = MutableStateFlow(0)

    /**
     * Counts [connect], [reconnect] and [disconnect], i.e. what the user decided about the connection; the automatic
     * attempts of the connection loop do not count.
     */
    val connectionChoices: StateFlow<Int> = _connectionChoices.asStateFlow()

    /**
     * Creates the matching device object, makes it the active device and connects. A model this version does not
     * know only gives a message; the active device keeps its connection then.
     */
    fun connect(found: FoundDevice) {
        if (found.model == DeviceModel.Unknown) {
            _message.value = AppMessage.UnknownModel(found.name)
            return
        }
        _connectionChoices.update { it + 1 }
        stopScan()
        val previous = _active.value
        // Same device already active (e.g. reopened from the overview): keep its connection
        if (previous != null && previous.address == found.address)
            return
        // Only one active device: a different one ends the previous connection first
        if (previous != null)
            disconnect()
        val conn = LoggingBleConnection(platform.connectionTo(found.address), bleLog, found.name)
        val device = when (found.model) {
            DeviceModel.VolcanoHybrid -> VolcanoDevice(found.address, found.name, conn, scope) { safetySettings().maxTargetFor(found.address, found.model) }
            DeviceModel.Venty -> VentyDevice(
                found.address, found.name, conn, scope, oweHeaterOff = { owedOff.switchOffIn(scope, it, SwitchPart.Heater) },
            ) { safetySettings().maxTargetFor(found.address, found.model) }
            DeviceModel.Unknown -> return
        }
        _presetTarget.value = null
        _active.value = device
        connectionLoop.start(device)
    }

    private val _presetTarget = MutableStateFlow<Double?>(null)

    /**
     * Target temperature chosen while the device is not connected yet (°C). It is shown on the control
     * page and sent to the device as soon as the connection stands.
     */
    val presetTarget: StateFlow<Double?> = _presetTarget.asStateFlow()

    /**
     * For every newer choice of a target: "connected" comes a moment before [applyPresetTarget], so the older one can still be
     * about to be sent.
     */
    internal fun forgetPresetTarget() {
        _presetTarget.value = null
    }

    /** Keeps the active device connected until [disconnect]. */
    private val connectionLoop = ConnectionLoop(platform, scope, _active, bleLog, ::report, onConnected = ::applyPresetTarget)

    /** Seconds until the next automatic connection attempt; null while connected or connecting. */
    val retryInSec: StateFlow<Int?> get() = connectionLoop.retryInSec

    /**
     * True while the active device cannot be reached because Bluetooth is switched off; the
     * connection loop then makes no attempts and connects as soon as Bluetooth is back.
     */
    val waitingForBluetooth: StateFlow<Boolean> get() = connectionLoop.waitingForBluetooth

    /**
     * Sends a target chosen before the connection stood, then forgets it, also when the device refused it: the user is told and
     * sees the target of the device. Kept for longer it would come back after the next connection loss, over a newer choice
     * (inbox/vapo-app#156). Only when the connection is gone again, the next one gets it.
     */
    private suspend fun applyPresetTarget(device: Vaporizer) {
        val preset = _presetTarget.value ?: return
        try {
            val target = preset.coerceIn(device.tempRange.start, device.tempRange.endInclusive)
            runLog.add(EventKind.ManualTarget, target, text = "preset")
            device.setTargetTemp(target)
            _presetTarget.compareAndSet(preset, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (device.connectionState.value == ConnectionState.Connected)
                _presetTarget.compareAndSet(preset, null)
            commandFailed(e)
        }
    }

    /** Connects again right now ("connect now" button), restarting the background loop. */
    fun reconnect() {
        _connectionChoices.update { it + 1 }
        val device = _active.value ?: return
        connectionLoop.start(device, reportFirstFailure = true)
    }

    /**
     * Sets the target temperature: sent to the device when connected, otherwise remembered as
     * [presetTarget] and sent on connect. Returns when done (for conflated live sending).
     */
    suspend fun setTargetNow(celsius: Double) {
        val device = _active.value ?: return
        val v = celsius.coerceIn(device.tempRange.start, device.tempRange.endInclusive)
        if (device.connectionState.value == ConnectionState.Connected) {
            forgetPresetTarget()
            runLog.add(EventKind.ManualTarget, v)
            commandAndWait { setTargetTemp(v) }
        } else _presetTarget.value = v
    }

    /** Fire-and-forget variant of [setTargetNow] (quick-select chips, slider). */
    fun setTarget(celsius: Double) {
        scope.launch { setTargetNow(celsius) }
    }

    /** The demo device of the guided tour. */
    internal val tourDevice = TourDevice(scope, _active, workflowRunner, owedOff, search, ::staysOnWhenLeft, ::connect, ::disconnect)

    /**
     * A guided tour runs on a demo device (#18): its session is not recorded, its workflow runs and
     * the usage statistics are not counted, and the device search lists the demo devices.
     */
    val tutorialActive: StateFlow<Boolean> get() = tourDevice.isTourActive

    /**
     * [disconnect] would leave the heater or the pump of a real device on: switched on by hand without a planned
     * switch-off, or by a workflow that does not switch the heater off at its end.
     */
    private val staysOnWhenLeft: Boolean
        get() {
            val device = _active.value?.takeUnless { DemoBlePlatform.isDemo(it.address) } ?: return false
            val run = workflowRunner.state.value as? RunState.Running
            val heaterGoesOff = run?.workflow?.heaterOffAtEnd == true || heaterOffLater.isPending || owedOff.isOwed(device.address, SwitchPart.Heater)
            // Only a pump step switches the pump off when the run ends; in another step it was switched on by hand
            val runPumps = run?.step is WorkflowStep.Pump || run?.step is WorkflowStep.FillBalloon
            val pumpGoesOff = runPumps || timedPump.isRunning || owedOff.isOwed(device.address, SwitchPart.Pump)
            return device.state.value.let { it.heaterOn && !heaterGoesOff || it.pumpOn && !pumpGoesOff }
        }

    /**
     * Disconnects the active device and stops reconnecting; the UI returns to the start screen at once.
     *
     * The connection itself stays a little longer (at most [WorkflowRunner.CANCEL_TIMEOUT_MS] +
     * [SETTLE_TIMEOUT_MS]): a running workflow cleans up, a pump with a time limit and a heater with a
     * planned switch-off go off now, and every open switch-off gets its chance, because afterwards
     * nobody can stop them. Pump and heater switched on by hand without an end stay on.
     */
    fun disconnect() {
        _connectionChoices.update { it + 1 }
        val device = _active.value ?: return
        connectionLoop.stop()
        _presetTarget.value = null
        // The UI goes back to the start screen at once, but the session stays with the device until
        // the workflow has finished cancelling: its switch-off and "cancelled" belong to it (#106)
        _closing.value = device
        val awaitCleanup = workflowRunner.cancelForCleanup()
        timedPump.end(device)
        heaterOffLater.end(device)
        _active.value = null
        val previous = closingJob
        closingJob = scope.launch {
            try {
                awaitCleanup()
                settleOwed(device)
            } finally {
                _closing.compareAndSet(device, null)
                runCatchingCancellable { device.disconnect() }
            }
            // So that waiting for the last one waits for all of them (shutdown)
            previous?.join()
        }
    }

    /** The connection being closed by [disconnect], null = none so far. */
    private var closingJob: Job? = null

    /** Gives the open switch-offs of [device] at most [SETTLE_TIMEOUT_MS], also when a write hangs. */
    private suspend fun settleOwed(device: Vaporizer) {
        // In a job of its own: a write that has started cannot be cancelled, only left behind
        val work = scope.launch { owedOff.settle(device) }
        withTimeoutOrNull(SETTLE_TIMEOUT_MS) { work.join() }
        work.cancel()
    }

    /**
     * The heater is on and [disconnect] would leave it on: no workflow is running and no switch-off is planned or
     * owed. The desktop app asks before it closes then (inbox/vapo-app#137).
     */
    val heaterStaysOn: Boolean
        get() {
            val device = _active.value ?: return false
            return device.state.value.heaterOn && !workflowRunner.isRunning && !heaterOffLater.isPending &&
                !owedOff.isOwed(device.address, SwitchPart.Heater)
        }

    /**
     * Before the app ends (Windows: closing the window): like [disconnect], but waits until it is done,
     * at most [SHUTDOWN_TIMEOUT_MS]. Call it while Bluetooth still works, i.e. before the scope of the
     * controller is cancelled or the BLE helper is closed. Returns false if it was not done in time.
     * What the device has not confirmed is still in [owedOff] afterwards.
     *
     * More goes off than with [disconnect], because no app is left to do it later: a pump that runs without a
     * limit, and the heater under a running workflow, also one that would leave it on at its end.
     *
     * @param heaterOff switch the heater off in any case, see [heaterStaysOn]
     */
    suspend fun shutdown(heaterOff: Boolean = false): Boolean {
        stopScan()
        _active.value?.let { device ->
            val running = workflowRunner.isRunning
            if (running || device.state.value.pumpOn)
                owedOff.owe(device, SwitchPart.Pump)
            if (running || heaterOff)
                owedOff.owe(device, SwitchPart.Heater)
        }
        disconnect()
        val closing = closingJob ?: return true
        return withTimeoutOrNull(SHUTDOWN_TIMEOUT_MS) { closing.join() } != null
    }

    /** Starts [workflow] on the active device (a running workflow is replaced). */
    fun startWorkflow(workflow: Workflow) {
        startRun(workflow)
    }

    /** Starts [workflow] and returns the job of this run, null (with a message) if it cannot start now. */
    private fun startRun(workflow: Workflow): Job? {
        // The runner refuses it as well, but this says it at once on every page (e.g. after a start by voice).
        if (workflow.hasUnknownStep) {
            _message.value = AppMessage.WorkflowNotUnderstood(workflow.name)
            return null
        }
        if (workflow.hasTooManySteps) {
            _message.value = AppMessage.WorkflowTooLong(workflow.name)
            return null
        }
        val device = _active.value
        if (device == null || device.connectionState.value != ConnectionState.Connected) {
            _message.value = AppMessage.NoDevice
            return null
        }
        if (recorder.isRecording) {
            _message.value = AppMessage.BusyRecording
            return null
        }
        // The last gate for every way to start (voice, widget, shortcut): a workflow made for the other device
        // heats this one to temperatures nobody chose for it. A missing capability is reported by the runner.
        val otherDevice = workflow.incompatibilityReasons(device.model, device.capabilities).firstNotNullOfOrNull { it as? IncompatibilityReason.OtherModel }
        if (otherDevice != null) {
            _message.value = AppMessage.WorkflowOtherDevice(workflow.name, otherDevice.needed)
            return null
        }
        // Before anything heats, not at the step itself: the offsets rarely change on the way
        val refusal = workflow.steps.firstNotNullOfOrNull { step -> (step as? WorkflowStep.SetHeatMode)?.let { device.refusalOf(it.mode) } }
        if (refusal != null) {
            reportRefused(refusal, workflow.name)
            return null
        }
        // A balloon limit and a planned "heater off later" go on until the run switches that part itself
        timedPump.finishMeasure()
        if (workflow.steps.any { it is WorkflowStep.SetTarget })
            forgetPresetTarget()
        return workflowRunner.start(workflow, device)
    }

    /**
     * Runs a device command in the controller scope and reports errors to the UI.
     * Example: `controller.command { setTargetTemp(185.0) }`
     *
     * @param operation true = someone operated the app: the heat watch of the safety limits starts
     *   its time anew. False only for the app's own corrections (the safety limit itself).
     */
    fun command(operation: Boolean = true, block: suspend Vaporizer.() -> Unit) {
        val device = _active.value ?: return
        if (operation)
            safety.noteAppCommand()
        scope.launch {
            try {
                device.block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                commandFailed(e)
            }
        }
    }

    /** Reports a failed command to the UI and the run log. */
    private fun commandFailed(e: Exception) {
        if (e is LimitRefusedException) {
            reportRefused(e.refusal)
            return
        }
        runLog.add(EventKind.Error, text = e.detail())
        _message.value = AppMessage.CommandFailed(e.detail())
    }

    /** Tells the user why the safety limit does not allow a boost mode or an offset (inbox/vapo-app#135). */
    private fun reportRefused(refusal: LimitRefusal, workflow: String? = null) {
        val refused = AppMessage.LimitRefused(refusal, workflow)
        // A held +/- button tries every value of an offset: one line in the run log is enough for them all
        val last = _message.value as? AppMessage.LimitRefused
        if (last == null || !refusal.byOffset || !last.refusal.byOffset)
            runLog.addLimit(refusal.logText, refusal)
        _message.value = refused
    }

    /** Seconds until the manual pump stops by itself (balloon limit), null = no limit running. */
    val pumpAutoStopInSec: StateFlow<Int?> get() = timedPump.stopInSec

    /**
     * Full length of the running pump auto-stop in seconds (for a countdown ring, #56); only meaningful
     * while [pumpAutoStopInSec] is not null.
     */
    val pumpAutoStopTotalSec: StateFlow<Int?> get() = timedPump.stopTotalSec

    /**
     * Switches the pump by hand. With a balloon chosen for the manual mode ([manualPumpLimitMs])
     * the pump stops by itself after the balloon's stop time, measured from now on the sleep-proof
     * clock. Switching it off earlier (here, on the device or by a workflow) ends the limit.
     *
     * "On" for a pump that already runs with an end changes nothing about that end: a second tap on a widget that still
     * shows "off", or a voice command, must not fill the balloon for the full time once more (inbox/vapo-app#160).
     */
    fun setPumpManual(on: Boolean) {
        val device = _active.value ?: return
        if (on && timedPump.isPumping) {
            switchOn(device, SwitchPart.Pump) { setPump(true) }
            return
        }
        // Refused without a connection: a limit that is running has to stay
        if (on && !switchOn(device, SwitchPart.Pump) { setPump(true) })
            return
        timedPump.cancelLimit()
        runLog.add(EventKind.ManualPump, number = if (on) 1 else 0)
        if (!on) {
            switchOff(device, SwitchPart.Pump)
            return
        }
        manualPumpLimitMs()?.let { timedPump.startLimit(device, it, message = true) }
    }

    /**
     * Runs the pump for [ms] and switches it off again ("pump burst" button), on the same timer as the
     * balloon limit, without the "balloon full" message.
     */
    fun pumpFor(ms: Long) {
        val device = _active.value ?: return
        if (Capability.Pump !in device.capabilities || !switchOn(device, SwitchPart.Pump) { setPump(true) })
            return
        runLog.add(EventKind.ManualPump, number = 1, text = "burst")
        timedPump.startLimit(device, ms, message = false)
    }

    /**
     * A switch-on the user asked for, written with [write]; it takes back an open switch-off. Returns false
     * with a message when [device] is not connected: then nothing changes, the switch-off stays owed too.
     */
    private fun switchOn(device: Vaporizer, part: SwitchPart, write: suspend Vaporizer.() -> Unit): Boolean =
        switchOn(owedOff.takeOver(device, part), write)

    private fun switchOn(on: OwedOff.SwitchOn?, write: suspend Vaporizer.() -> Unit): Boolean {
        if (on == null) {
            _message.value = AppMessage.NoDevice
            return false
        }
        command { on.send(write) }
        return true
    }

    /** A switch-off the user asked for: repeated until the device reports it, told if that takes too long. */
    private fun switchOff(device: Vaporizer, part: SwitchPart) {
        safety.noteAppCommand()
        owedOff.switchOffIn(scope, device, part)
    }

    /**
     * Running balloon measurement: milliseconds the pump ran so far (updated ten times a second), null = none. Switched
     * off elsewhere, the time stands still and waits for "full" or "cancel".
     */
    val balloonMeasureMs: StateFlow<Long?> get() = timedPump.measureMs

    /** The time of the running measurement stands still, because the pump is off. */
    val balloonMeasureStands: StateFlow<Boolean> get() = timedPump.measureStands

    /**
     * The stored balloon the running measurement is for, null = a new one. Kept here with the measurement: the page
     * that started it may be gone when the balloon is full, e.g. after turning the phone (inbox/vapo-app#145).
     */
    val measuredBalloonId: String? get() = timedPump.measuredBalloonId

    /**
     * Starts measuring a balloon ([balloonId] = a stored one again, null = a new one): the pump runs until
     * [finishBalloonMeasure] ("full") or [cancelBalloonMeasure]. After
     * [sunny.app.sb.vapo.settings.BalloonProfile.MAX_MEASURE_MS] it stops by itself.
     */
    fun startBalloonMeasure(balloonId: String? = null) {
        val device = _active.value ?: return
        if (Capability.Pump !in device.capabilities || !switchOn(device, SwitchPart.Pump) { setPump(true) })
            return
        timedPump.startMeasure(device, balloonId)
    }

    /** "Full": stops the pump and returns the measured time in milliseconds (null = none running). */
    fun finishBalloonMeasure(): Long? = timedPump.finishMeasure()

    /**
     * Switches the heater explicitly [on] or off (no toggle): for taps whose meaning must not flip
     * when the state changed in between, e.g. after unlocking the phone (inbox/vapo-app#87). Every
     * heater switch of the app ends up here; it runs in the controller's scope, so leaving the screen
     * cannot cancel an "off".
     *
     * "Off" also ends a running workflow, or its next step would heat again (inbox/vapo-app#162); [offReason] is what
     * the run then gives as its reason. The switch-off is noted first, so a "heater on" of the workflow that is just
     * being sent is older and loses.
     */
    fun setHeaterOn(on: Boolean, offReason: RunFailure = RunFailure.HeaterSwitchedOff) {
        val device = _active.value ?: return
        if (on && !switchOn(device, SwitchPart.Heater) { setHeater(true) })
            return
        runLog.add(EventKind.ManualHeater, number = if (on) 1 else 0)
        if (!on) {
            afterConnecting.cancel()
            switchOff(device, SwitchPart.Heater)
            workflowRunner.end(offReason)
        }
    }

    /** Venty: heats in [mode]; [HeatMode.Off] is the same as switching the heater off. */
    fun setHeatMode(mode: HeatMode) {
        val device = _active.value ?: return
        // Before switchOn: a refused mode must not replace the wish before it
        val refusal = device.refusalOf(mode)
        when {
            refusal != null -> reportRefused(refusal)
            mode == HeatMode.Off -> setHeaterOn(false)
            else -> switchOn(device, SwitchPart.Heater) { setHeatMode(mode) }
        }
    }

    /**
     * Like [command], but runs in the caller's coroutine and returns when the command is done.
     * Used for live controls (e.g. brightness while dragging): the caller can conflate values and
     * only send the newest one once the previous write finished.
     */
    suspend fun commandAndWait(block: suspend Vaporizer.() -> Unit) {
        val device = _active.value ?: return
        safety.noteAppCommand()
        try {
            device.block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            commandFailed(e)
        }
    }

    /** "Connect and heat" or "connect and start", until the connection stands. */
    internal val afterConnecting = AfterConnecting(scope, _active, clock, ::connect)

    /**
     * Connects [found] (or keeps it, if active) and starts [workflow] once the connection stands
     * (launcher shortcut "start workflow"). Gives up after a while, see [AfterConnecting.run].
     */
    fun connectAndStart(found: FoundDevice, workflow: Workflow) = afterConnecting.run(found) { device ->
        if (afterConnecting.staysActive(device))
            startWorkflow(workflow)
    }

    /**
     * Connects [found] (or reconnects it, if active) and switches the heater on once the connection
     * stands (quick settings tile: one tap connects and heats).
     */
    fun connectAndHeat(found: FoundDevice) {
        if (_active.value?.address == found.address)
            reconnect()
        afterConnecting.run(found) { device ->
            // The user wants it hot: an open switch-off must not undo that right after connecting. Not taken
            // over before: if the connection never comes, the heater still has to go off some day
            val on = owedOff.takeOver(device, SwitchPart.Heater)
            var isTaken = false
            try {
                isTaken = afterConnecting.staysActive(device)
            } finally {
                // Also when a newer wish cancels this one meanwhile
                if (!isTaken)
                    on?.giveBack()
            }
            if (isTaken && switchOn(on) { setHeater(true) })
                runLog.add(EventKind.ManualHeater, number = 1)
        }
    }

    /** Countdown until the delayed "heater off" of [startThenHeaterOff]; null = none pending. */
    val heaterOffInSec: StateFlow<Int?> get() = heaterOffLater.inSec

    /** Minutes last chosen for the delayed heater off (offered again next time). */
    var lastHeaterOffDelayMin: Int = 5
        private set

    /**
     * Third start mode: runs [workflow] with the heater staying on at the end, keeps heating for
     * [minutes] after this run ended, then switches the heater off. Switching the heater off meanwhile
     * or starting another workflow drops the pending switch-off; [disconnect] carries it out at once.
     */
    fun startThenHeaterOff(workflow: Workflow, minutes: Int) {
        lastHeaterOffDelayMin = minutes
        val device = _active.value ?: return
        val run = startRun(workflow.copy(heaterOffAtEnd = false)) ?: return
        heaterOffLater.start(device, run, minutes)
    }

    /** What was opened or shared and waits for the user's answer. */
    internal val importInbox = ImportInbox(scope, ::report)

    /** Workflows offered for import (file, share, clipboard, QR); the UI asks which to take. */
    val pendingImport: StateFlow<List<Workflow>?> get() = importInbox.workflows

    /** A full backup that was opened and waits for "restore" (or cancel). */
    val pendingBackup: StateFlow<Backup?> get() = importInbox.backup

    /** An opened file is being read ([offerImportFile]); a large backup takes some seconds. */
    val readingFile: StateFlow<Boolean> get() = importInbox.readingFile

    /** Shows a message from outside the controller (e.g. the platform voice input). */
    fun report(message: AppMessage) {
        _message.value = message
    }

    fun clearMessage() {
        _message.value = null
    }

    private companion object {
        /** Longest time a connection stays open for switch-offs the device has not confirmed. */
        const val SETTLE_TIMEOUT_MS = 3_000L

        /** Longest time [shutdown] holds up the end of the app. */
        const val SHUTDOWN_TIMEOUT_MS = 6_000L
    }
}
