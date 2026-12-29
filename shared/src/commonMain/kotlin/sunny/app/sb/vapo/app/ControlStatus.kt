package sunny.app.sb.vapo.app

import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.device.coolingDown
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.workflow.RecorderState
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.balloon
import sunny.app.sb.vapo.workflow.describe

/** Which button the third slot of the control notification shows. */
/**
 * The main button of the control notification and the island. With the heater off it disconnects
 * (heating up starts in the app, on the tile or in a widget): HyperOS does not tell the app when the
 * island is swiped away, so this button is the way to end the connection from there.
 */
enum class ControlMainAction { Disconnect, HeaterOff, StopWorkflow, ContinueWorkflow }

/**
 * Everything the platform needs to draw the ongoing control notification, already in the active
 * language and temperature unit. Pure data, so the texts are testable without Android.
 */
data class ControlStatus(
    val title: String,
    val text: String,
    /** Short state for the HyperOS island, e.g. "172 → 185 °C · heating …" (current → target). */
    val shortState: String,
    val heaterOn: Boolean,
    val mainAction: ControlMainAction,
    /** −/+ make sense only while connected and the target is known. */
    val canAdjust: Boolean,
) {
    /** The same status with the hint to unlock the phone instead of the temperatures (inbox/vapo-app#87). */
    fun withUnlockHint(s: Strings): ControlStatus = copy(text = s.unlockToHeat, shortState = s.unlockToHeat)
}

/**
 * Builds the [ControlStatus] for [model] in [state]. A running workflow or recording is mentioned in
 * the title, and a running workflow turns the main button into "stop workflow".
 *
 * Without a connection (e.g. while the controller reconnects, inbox/vapo-app#86) [state] is only the
 * last known one: the status then shows the connection and [retryInSec] instead of old temperatures,
 * offers no −/+, and the main button disconnects (or stops a running workflow), even if the heater
 * was on when the connection dropped.
 */
fun buildControlStatus(
    model: DeviceModel,
    connection: ConnectionState,
    state: VaporizerState,
    run: RunState,
    recording: RecorderState,
    s: Strings,
    unit: TempUnit,
    /** Own name of the device (see KnownDevice.customName); null = the model name. */
    label: String? = null,
    /** Seconds until the next automatic connection attempt (see VapoController.retryInSec). */
    retryInSec: Int? = null,
): ControlStatus {
    val connected = connection == ConnectionState.Connected
    val running = run as? RunState.Running
    val status = heaterStatus(state, s)
    val target = state.targetTemp
    val temps = if (!connected) connectionLine(connection, s, retryInSec) else temperatureLine(state, s, unit)
    val step = running?.let {
        " · " + when {
            it.waitingForTap -> s.waitingLine(it)
            it.paused -> s.pausedLabel
            else -> s.runStepLine(it, it.step.describe(s, unit))
        }
    }.orEmpty()
    return ControlStatus(
        title = statusTitle(label ?: s.modelName(model), running, recording),
        text = if (connected) "$temps · $status$step" else temps,
        // Without a connection the island shows the connection line too
        shortState = if (connected) shortState(state, status, s, unit) else temps,
        heaterOn = connected && state.heaterOn,
        mainAction = mainAction(connected, state, running),
        canAdjust = connected && target != null,
    )
}

/** The device [name], with the running workflow or a recording mark behind it. */
private fun statusTitle(name: String, running: RunState.Running?, recording: RecorderState): String = when {
    running != null -> "$name · ▶ ${running.workflow.name}"
    recording is RecorderState.Recording -> "$name · ⏺"
    else -> name
}

/** "heater off" / "ready" / "cooling" / "heating" for [state], without the leading " · ". */
private fun heaterStatus(state: VaporizerState, s: Strings): String = when {
    !state.heaterOn -> s.heaterOffSuffix
    state.setpointReached -> s.readySuffix
    state.coolingDown -> s.coolingSuffix
    else -> s.heatingSuffix
}.removePrefix(" · ")

/** The connection state, plus the countdown [retryInSec] while disconnected. */
private fun connectionLine(connection: ConnectionState, s: Strings, retryInSec: Int?): String =
    s.connection(connection) +
        retryInSec?.takeIf { connection == ConnectionState.Disconnected }?.let { " · " + s.retryIn(it) }.orEmpty()

/** "current → target" while connected; only the target when the device reports no current temperature. */
private fun temperatureLine(state: VaporizerState, s: Strings, unit: TempUnit): String {
    val target = state.targetTemp
    val current = state.currentTemp
    return when {
        // The Venty reports no current temperature: show the target only
        current == null && target != null -> s.targetLine(s.degrees(target, unit))
        current != null && target != null -> "${s.degrees(current, unit)} → ${s.degrees(target, unit)}"
        else -> s.degreesOrDash(current, unit)
    }
}

/** Island text while connected: "156 → 226 °C · heater off"; without a current temperature (Venty) only the target. */
private fun shortState(state: VaporizerState, status: String, s: Strings, unit: TempUnit): String {
    val target = state.targetTemp
    val current = state.currentTemp
    return when {
        current != null && target != null -> "${s.degreesNumber(current, unit)} → ${s.degrees(target, unit)} · $status"
        target != null -> "${s.degrees(target, unit)} · $status"
        else -> status
    }
}

/** What the main button does, see [ControlMainAction]. */
private fun mainAction(connected: Boolean, state: VaporizerState, running: RunState.Running?): ControlMainAction = when {
    // Not connected: nothing to switch off or continue on the device
    !connected && running != null -> ControlMainAction.StopWorkflow
    !connected -> ControlMainAction.Disconnect
    // Waiting for "continue" or paused: the main button continues, otherwise it stops
    running != null && (running.waitingForTap || running.paused) -> ControlMainAction.ContinueWorkflow
    running != null -> ControlMainAction.StopWorkflow
    state.heaterOn -> ControlMainAction.HeaterOff
    else -> ControlMainAction.Disconnect
}

/** "Waiting for continue", with "Balloon 2 of 4" in front while a balloon change is awaited. */
fun Strings.waitingLine(run: RunState.Running): String =
    run.balloon?.let { balloonOf(it.number, it.total) + " · " }.orEmpty() + waitingForTap

/**
 * "Step 2/5: [label]" for the running step, or "Balloon 2 of 4: [label]" while a start with n
 * balloons fills or waits for a balloon (see [balloon]).
 */
fun Strings.runStepLine(run: RunState.Running, label: String): String =
    run.balloon?.let { "${balloonOf(it.number, it.total)}: $label" }
        ?: stepOf(run.stepIndex + 1, run.workflow.steps.size, label)
