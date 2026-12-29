package sunny.app.sb.vapo.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.OwedOff
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.workflow.WorkflowRunner

/**
 * The demo device the guided tour (#18) runs on: takes the place of the user's device and gives it back.
 *
 * @param staysOnWhenLeft [disconnect] would leave the heater or the pump of a real device on
 */
internal class TourDevice(
    private val scope: CoroutineScope,
    private val active: StateFlow<Vaporizer?>,
    private val workflowRunner: WorkflowRunner,
    private val owedOff: OwedOff,
    private val search: DeviceSearch,
    private val staysOnWhenLeft: () -> Boolean,
    private val connectTo: (FoundDevice) -> Unit,
    private val disconnect: () -> Unit,
) {
    private val _isTourActive = MutableStateFlow(false)
    val isTourActive: StateFlow<Boolean> = _isTourActive.asStateFlow()

    fun setTourActive(isActive: Boolean) {
        _isTourActive.value = isActive
    }

    fun connect(): Boolean {
        if (staysOnWhenLeft())
            return false
        connectTo(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, DEMO_RSSI, DeviceModel.VolcanoHybrid))
        return true
    }

    fun end(returnTo: FoundDevice?) {
        scope.launch {
            leave()
            _isTourActive.value = false
            search.forgetDemoDevices()
            if (returnTo != null && active.value == null)
                connectTo(returnTo)
        }
    }

    /**
     * Ends what a tour left on the active demo device: the workflow, the pump and the heater (the
     * simulation keeps its state like a real device, so the next demo session would start hot), then
     * disconnects it. A real device is not touched.
     */
    private fun leave() {
        val device = active.value ?: return
        if (!DemoBlePlatform.isDemo(device.address))
            return
        workflowRunner.cancel()
        if (device.connectionState.value == ConnectionState.Connected) {
            // disconnect() waits for both
            owedOff.owe(device, SwitchPart.Pump)
            owedOff.owe(device, SwitchPart.Heater)
        }
        disconnect()
    }

    private companion object {
        /** Signal shown for the demo device the tour connects (it is never listed, the value only fills the field). */
        const val DEMO_RSSI = -40
    }
}

/** Switches [VapoController.tutorialActive]. */
fun VapoController.setTutorialActive(active: Boolean) = tourDevice.setTourActive(active)

/**
 * Connects the demo Volcano the tour runs on, unless it is the active device already. A real device that was
 * connected meanwhile (widget, shortcut) is left as by [VapoController.disconnect]. Returns false and changes nothing if that
 * would leave it switched on: nobody asked for it, so nobody would notice (inbox/vapo-app#149).
 */
fun VapoController.connectTutorialDevice(): Boolean = tourDevice.connect()

/**
 * Ends the tour in the controller's scope (it outlives the screen): cleans up the demo device
 * (workflow, pump and heater off, disconnected), then connects [returnTo] again, the real device that was connected
 * before the tour, if any. A real device that was connected meanwhile stays instead.
 */
fun VapoController.endTutorial(returnTo: FoundDevice?) = tourDevice.end(returnTo)
