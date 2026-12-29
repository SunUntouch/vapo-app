package sunny.app.sb.vapo.app

import kotlin.math.round
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.history.EventKind
import sunny.app.sb.vapo.i18n.TempUnit

/*
 * What a single button does (control page, notification, widget, tile): decided from the state the device
 * reports now, carried out by the commands of the controller.
 */

/** Pump on/off toggle (control page, notification, widget); only for devices with a pump. */
fun VapoController.togglePump() {
    val device = activeDevice.value ?: return
    if (Capability.Pump !in device.capabilities)
        return
    setPumpManual(!device.state.value.pumpOn)
}

/** Heater on/off toggle (notification button). */
fun VapoController.toggleHeater() {
    val device = activeDevice.value ?: return
    setHeaterOn(!device.state.value.heaterOn)
}

/**
 * Changes the target by [delta] steps of 1 degree in [unit] (e.g. from the notification's −/+).
 * Works on the rounded displayed value, like the ±1 buttons of the control page.
 */
fun VapoController.stepTarget(delta: Int, unit: TempUnit) {
    val device = activeDevice.value ?: return
    val target = device.state.value.targetTemp ?: return
    val shown = round(unit.fromC(target))
    val next = unit.toC(shown + delta).coerceIn(device.tempRange.start, device.tempRange.endInclusive)
    forgetPresetTarget()
    runLog.add(EventKind.ManualTarget, next)
    command { setTargetTemp(next) }
}

/** Ends a running balloon measurement and stops the pump, without using the time. */
fun VapoController.cancelBalloonMeasure() {
    finishBalloonMeasure()
}
