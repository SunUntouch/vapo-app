package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.device.effectiveTarget
import sunny.app.sb.vapo.device.limitedTarget
import sunny.app.sb.vapo.sim.DemoBlePlatform

/** Optional safety limits (#11): target limit per device and the heat watch. */
class SafetyTest {

    private val noHardware = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
        }
        override fun connectionTo(address: String): BleConnection = error("no hardware")
    }

    private val volcano = FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid)
    private val venty = FoundDevice(DemoBlePlatform.VENTY_ADDRESS, DemoBlePlatform.VENTY_NAME, -45, DeviceModel.Venty)

    private fun TestScope.controller(settings: () -> SafetySettings) =
        VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime }, safetySettings = settings)

    @Test
    fun limitPerDeviceWithModelDefaults() {
        assertNull(SafetySettings().maxTargetFor("AA", DeviceModel.VolcanoHybrid), "off by default")
        val on = SafetySettings(maxTargetOn = true, maxTargetC = mapOf("AA" to 190.0))
        assertEquals(190.0, on.maxTargetFor("AA", DeviceModel.VolcanoHybrid))
        assertEquals(210.0, on.maxTargetFor("BB", DeviceModel.VolcanoHybrid))
        assertEquals(200.0, on.maxTargetFor("BB", DeviceModel.Venty))
        assertNull(on.maxTargetFor("BB", DeviceModel.Unknown))
    }

    @Test
    fun boostCountsTowardsTheLimit() {
        val st = VaporizerState(targetTemp = 200.0, heatMode = HeatMode.Boost, boostOffset = 10, superBoostOffset = 20)
        assertEquals(210.0, st.effectiveTarget())
        assertEquals(190.0, limitedTarget(st, 200.0, 40.0))
        // Superboost adds both offsets (10 + 20)
        assertEquals(170.0, limitedTarget(st.copy(heatMode = HeatMode.SuperBoost), 200.0, 40.0))
        assertEquals(200.0, limitedTarget(st.copy(heatMode = HeatMode.Normal), 200.0, 40.0))
    }

    @Test
    fun targetsAreClampedToTheLimit() = runTest {
        val c = controller { SafetySettings(maxTargetOn = true) }
        c.connect(volcano)
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)
        assertEquals(210.0, device.tempRange.endInclusive)
        c.command { setTargetTemp(225.0) }
        advanceTimeBy(1_000)
        assertEquals(210.0, device.state.value.targetTemp)
        c.disconnect()
    }

    @Test
    fun aTooHighTargetOnTheDeviceIsWrittenBack() = runTest {
        // Set before the limit was switched on, like a target set on the device itself
        var safety = SafetySettings()
        val c = controller { safety }
        c.connect(volcano)
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)
        c.command { setTargetTemp(225.0) }
        c.toggleHeater()
        advanceTimeBy(1_000)
        assertEquals(225.0, device.state.value.targetTemp)

        safety = SafetySettings(maxTargetOn = true)
        advanceTimeBy(3_000)
        assertEquals(210.0, device.state.value.targetTemp)
        assertEquals(AppMessage.TargetLimited(210.0), c.message.value)
        c.disconnect()
    }

    @Test
    fun ventyBoostLowersTheTarget() = runTest {
        val c = controller { SafetySettings(maxTargetOn = true) }
        c.connect(venty)
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)
        c.command { setTargetTemp(200.0) }
        advanceTimeBy(1_000)
        c.command { setHeatMode(HeatMode.Boost) }
        advanceTimeBy(3_000)
        assertEquals(HeatMode.Boost, device.state.value.heatMode)
        assertEquals(190.0, device.state.value.targetTemp, "200 °C limit minus 10 °C boost")
        c.disconnect()
    }

    @Test
    fun warnsAfterLongHeatingThenSwitchesOff() = runTest {
        val c = controller { SafetySettings(heatWarnOn = true, heatWarnMin = 10, heatOffAfterWarn = true, heatOffGraceMin = 2) }
        val events = mutableListOf<SafetyEvent>()
        backgroundScope.launch { c.safety.events.toList(events) }
        c.connect(volcano)
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)
        c.toggleHeater()
        advanceTimeBy(10_000)
        assertTrue(c.safety.armed.value)

        // An operation after 5 minutes starts the time anew
        advanceTimeBy(5 * 60_000L)
        c.command { setTargetTemp(180.0) }
        advanceTimeBy(9 * 60_000L)
        assertNull(c.safety.warning.value, "only 9 minutes since the last operation")
        // The watch ticks once a second: a little more than the last minute
        advanceTimeBy(62_000)
        val warn = assertNotNull(c.safety.warning.value)
        assertEquals(2, warn.offInMin)
        assertEquals(listOf<SafetyEvent>(warn), events)
        assertTrue(device.state.value.heaterOn)

        // Nobody reacts: off after the grace time
        advanceTimeBy(2 * 60_000L)
        assertFalse(device.state.value.heaterOn)
        assertEquals(AppMessage.SafetyHeaterOff(), c.message.value)
        assertTrue(SafetyEvent.HeaterOff() in events)
        advanceTimeBy(2_000)
        assertFalse(c.safety.armed.value, "nothing heats any more")
        c.disconnect()
    }

    @Test
    fun keepHeatingClearsTheWarning() = runTest {
        val c = controller { SafetySettings(heatWarnOn = true, heatWarnMin = 10) }
        val events = mutableListOf<SafetyEvent>()
        backgroundScope.launch { c.safety.events.toList(events) }
        c.connect(volcano)
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)
        c.toggleHeater()
        advanceTimeBy(10 * 60_000L + 2_000)
        assertNotNull(c.safety.warning.value)

        c.safety.keepHeating()
        runCurrent()
        assertNull(c.safety.warning.value)
        assertEquals(SafetyEvent.Cleared, events.last())
        // Without the switch-off option the heater stays on, and the next warning comes a full time later
        advanceTimeBy(9 * 60_000L)
        assertNull(c.safety.warning.value)
        assertTrue(device.state.value.heaterOn)
        c.disconnect()
    }

    @Test
    fun theWatchStaysQuietWhenSwitchedOff() = runTest {
        val c = controller { SafetySettings() }
        c.connect(volcano)
        advanceTimeBy(2_000)
        c.toggleHeater()
        advanceTimeBy(130 * 60_000L)
        assertNull(c.safety.warning.value)
        assertFalse(c.safety.armed.value)
        c.disconnect()
    }
}
