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
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.sim.DemoBlePlatform

/** Hose mode: stairs, hit countdown, pump burst and idle switch-off. */
class HoseTest {

    @Test
    fun stairsStopAtTheLimit() {
        val s = HoseSettings(stairs = true, stairStepC = 5, stairMaxC = 200.0)
        assertEquals(190.0, HoseMode.nextStair(185.0, s))
        assertEquals(200.0, HoseMode.nextStair(198.0, s))
        assertNull(HoseMode.nextStair(200.0, s))
    }

    private val noHardware = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
        }
        override fun connectionTo(address: String): BleConnection = error("no hardware")
    }

    private fun demoVolcano() = FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid)

    @Test
    fun hitCountsRaisesTheTargetAndEndsWithAnEvent() = runTest {
        var opts = HoseSettings(enabled = true, hitSeconds = 8, stairs = true, stairStepC = 5, stairEvery = 2, stairMaxC = 210.0)
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, hoseSettings = { opts }, clock = { testScheduler.currentTime })
        c.connect(demoVolcano())
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)
        c.command { setTargetTemp(185.0) }
        advanceTimeBy(1_000)
        val events = mutableListOf<HoseEvent>()
        backgroundScope.launch { c.hose.events.toList(events) }

        c.hose.startHit()
        advanceTimeBy(1_000)
        assertEquals(1, c.hose.hits.value.size)
        assertNotNull(c.hose.hitLeftMs.value)
        assertEquals(185.0, device.state.value.targetTemp, "stairs every 2nd hit: not yet")
        advanceTimeBy(8_000)
        assertNull(c.hose.hitLeftMs.value)
        assertEquals(listOf(HoseEvent.HitTimeUp), events)

        c.hose.startHit()
        advanceTimeBy(1_000)
        assertEquals(190.0, device.state.value.targetTemp, "second hit: one step up")
        c.hose.resetHits()
        assertTrue(c.hose.hits.value.isEmpty())
        opts = opts.copy(stairs = false)
        c.disconnect()
    }

    @Test
    fun pumpBurstAndIdleOff() = runTest {
        val opts = HoseSettings(enabled = true, idleOff = true, idleMinutes = 2)
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, hoseSettings = { opts }, clock = { testScheduler.currentTime })
        c.connect(demoVolcano())
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)

        // Pump burst: on for 3 s, then off without a message
        c.pumpFor(3_000)
        advanceTimeBy(1_000)
        assertTrue(device.state.value.pumpOn)
        advanceTimeBy(3_000)
        assertFalse(device.state.value.pumpOn)
        assertNull(c.message.value)

        // Idle: heater on, no hit for 2 minutes → off with a message
        c.toggleHeater()
        advanceTimeBy(60_000)
        assertTrue(device.state.value.heaterOn)
        assertNotNull(c.hose.idleOffInSec.value)
        c.hose.startHit() // a hit restarts the idle time
        advanceTimeBy(90_000)
        assertTrue(device.state.value.heaterOn, "the hit pushed the switch-off back")
        advanceTimeBy(40_000)
        assertFalse(device.state.value.heaterOn)
        assertEquals(AppMessage.HoseIdleOff, c.message.value)
        c.disconnect()
    }
}
