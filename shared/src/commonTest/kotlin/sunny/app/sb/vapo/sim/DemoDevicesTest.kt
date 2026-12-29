package sunny.app.sb.vapo.sim

import sunny.app.sb.vapo.i18n.En
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.InfoKey
import sunny.app.sb.vapo.device.InfoValue
import sunny.app.sb.vapo.device.VentyDevice
import sunny.app.sb.vapo.device.VolcanoDevice
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.WorkflowRunner

/**
 * Integration tests: the real device code (VolcanoDevice/VentyDevice incl. protocol) against
 * the demo devices. This also checks that simulation and protocol fit together.
 */
class DemoDevicesTest {

    /** Real platform without devices (like in the emulator). */
    private val noHardware = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan(): Flow<BleAdvertisement> = flow { awaitCancellation() }
        }
        override fun connectionTo(address: String): BleConnection = error("keine Hardware")
    }

    @Test
    fun scanListsDemoDevicesOnlyWhenEnabled() = runTest {
        var enabled = true
        val platform = DemoBlePlatform(noHardware, backgroundScope) { enabled }
        val found = platform.scanner.scan().take(2).toList()
        assertEquals(setOf(DeviceModel.VolcanoHybrid, DeviceModel.Venty), found.map { DeviceModel.fromAdvertisedName(it.name) }.toSet())

        enabled = false
        // Now only the real search, which finds nothing here
        assertNull(withTimeoutOrNull(2_000) { platform.scanner.scan().take(1).toList() })
    }

    @Test
    fun volcanoRunsBalloonWorkflow() = runTest {
        val platform = DemoBlePlatform(noHardware, backgroundScope) { true }
        val conn = platform.connectionTo(DemoBlePlatform.VOLCANO_ADDRESS)
        val device = VolcanoDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, conn, backgroundScope)

        device.connect()
        runCurrent()
        assertEquals(ConnectionState.Connected, device.connectionState.value)
        assertEquals(185.0, device.state.value.targetTemp)
        assertEquals(22.0, device.state.value.currentTemp)
        assertEquals("V01.03.00.00", device.info.value.firmware)

        val runner = WorkflowRunner(backgroundScope, clock = { testScheduler.currentTime })
        val stairs = DefaultWorkflows.all(En).first { it.model == DeviceModel.VolcanoHybrid }
        runner.start(stairs, device)
        advanceTimeBy(20_000)
        assertTrue(device.state.value.heaterOn)
        assertTrue(device.state.value.currentTemp!! > 100.0, "heizt: ${device.state.value.currentTemp}")

        advanceTimeBy(10 * 60_000L)
        assertIs<RunState.Finished>(runner.state.value)
        assertFalse(device.state.value.heaterOn)
        assertFalse(device.state.value.pumpOn)
        assertEquals(195.0, device.state.value.targetTemp)
        device.disconnect()
    }

    @Test
    fun ventyHeatsWithBoostAndReportsReady() = runTest {
        val platform = DemoBlePlatform(noHardware, backgroundScope) { true }
        val conn = platform.connectionTo(DemoBlePlatform.VENTY_ADDRESS)
        val device = VentyDevice(DemoBlePlatform.VENTY_ADDRESS, DemoBlePlatform.VENTY_NAME, conn, backgroundScope)

        device.connect()
        advanceTimeBy(1_000)
        assertEquals("1.0.0D", device.info.value.firmware)
        assertEquals("VYDEMO01", device.info.value.serial)
        assertNull(device.state.value.currentTemp) // heater off → no reading, like the real device
        assertEquals(80, device.state.value.batteryPercent)

        device.setTargetTemp(190.0)
        device.setHeatMode(HeatMode.Boost)
        advanceTimeBy(60_000)
        val s = device.state.value
        assertEquals(HeatMode.Boost, s.heatMode)
        assertEquals(190.0, s.targetTemp)
        assertEquals(200.0, s.currentTemp) // 190 + 10 Boost
        assertTrue(s.setpointReached)

        device.setHeater(false)
        advanceTimeBy(1_000)
        assertEquals(HeatMode.Off, device.state.value.heatMode)
        device.disconnect()
    }

    /** The demo Venty keeps boost levels, display settings and °F, and reports its operating times. */
    @Test
    fun ventyKeepsItsSettings() = runTest {
        val platform = DemoBlePlatform(noHardware, backgroundScope) { true }
        val device = VentyDevice(DemoBlePlatform.VENTY_ADDRESS, DemoBlePlatform.VENTY_NAME, platform.connectionTo(DemoBlePlatform.VENTY_ADDRESS), backgroundScope)
        device.connect()
        advanceTimeBy(1_000)
        assertEquals(10, device.state.value.boostOffset)
        assertEquals(20, device.state.value.superBoostOffset)
        assertEquals(7, device.settings.value.brightness)
        assertEquals(true, device.settings.value.vibration)
        assertEquals(false, device.settings.value.fahrenheit)
        val details = device.info.value.details.toMap()
        assertEquals(InfoValue.Minutes(754), details[InfoKey.HeaterTime])
        assertEquals(InfoValue.Minutes(321), details[InfoKey.ChargingTime])

        device.setBoostOffset(15)
        device.setSuperBoostOffset(25)
        device.setBrightness(3)
        device.setVibration(false)
        device.setFahrenheit(true)
        advanceTimeBy(5_000)
        assertEquals(15, device.state.value.boostOffset)
        assertEquals(25, device.state.value.superBoostOffset)
        assertEquals(3, device.settings.value.brightness)
        assertEquals(false, device.settings.value.vibration)
        assertEquals(true, device.settings.value.fahrenheit)
        // The other values stay as they were
        assertEquals(180.0, device.state.value.targetTemp)
        assertEquals(HeatMode.Off, device.state.value.heatMode)
        device.disconnect()
    }

    /**
     * Heat mode changes with the real Venty quirk (lower boost levels are not applied directly):
     * every requested mode must be reached anyway.
     */
    @Test
    fun ventyReachesEveryHeatMode() = runTest {
        val platform = DemoBlePlatform(noHardware, backgroundScope) { true }
        val device = VentyDevice(DemoBlePlatform.VENTY_ADDRESS, DemoBlePlatform.VENTY_NAME, platform.connectionTo(DemoBlePlatform.VENTY_ADDRESS), backgroundScope)
        device.connect()
        advanceTimeBy(1_000)
        for (mode in listOf(HeatMode.Normal, HeatMode.Boost, HeatMode.Normal, HeatMode.SuperBoost, HeatMode.Boost,
            HeatMode.SuperBoost, HeatMode.Normal, HeatMode.Off)) {
            device.setHeatMode(mode)
            advanceTimeBy(1_000)
            assertEquals(mode, device.state.value.heatMode, "after requesting $mode")
        }
        assertEquals(listOf(HeatMode.SuperBoost, HeatMode.Boost), VentyDevice.heatModePlan(HeatMode.Boost, HeatMode.Normal))
        device.disconnect()
    }
}
