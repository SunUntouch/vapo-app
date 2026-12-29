package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.safetyRig

/**
 * Between the warning of the heat watch and its switch-off there is always time to react (inbox/vapo-app#136): warning
 * after 10 minutes without operation, switch-off 2 minutes after the warning. A connection loss must not
 * push the switch-off back forever either.
 */
class SafetyWarningTimeTest {
    private var settings = SafetySettings(heatWarnOn = true, heatWarnMin = 10, heatOffAfterWarn = true, heatOffGraceMin = 2)

    private fun TestScope.heating(): SafetyRig {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { settings }
        rig.connect()
        rig.controller.setHeaterOn(true)
        advanceTimeBy(1_000)
        assertTrue(rig.heats)
        return rig
    }

    private val SafetyRig.warning get() = controller.safety.warning.value

    /** The link is gone for [ms], then the app gets it back. */
    private suspend fun TestScope.loseConnection(rig: SafetyRig, ms: Long) {
        rig.conn.failConnects = Int.MAX_VALUE
        rig.sim.disconnect()
        advanceTimeBy(ms)
        rig.conn.failConnects = 0
        rig.controller.reconnect()
        advanceTimeBy(3_000)
        assertEquals(ConnectionState.Connected, rig.device.connectionState.value)
    }

    @Test
    fun switchingTheWatchOnAfterLongHeatingWarnsFirst() = runTest {
        val watch = settings
        settings = SafetySettings()
        val rig = heating()
        advanceTimeBy(60 * MINUTE)
        settings = watch
        advanceTimeBy(2_000)
        assertEquals(2, assertNotNull(rig.warning).offInMin)
        advanceTimeBy(2 * MINUTE - 5_000)
        assertTrue(rig.heats, "the whole time after the warning")
        advanceTimeBy(5_000)
        assertFalse(rig.heats)
        rig.controller.disconnect()
    }

    @Test
    fun aShorterTimeOrANewSwitchOffIsAnnouncedAnew() = runTest {
        settings = settings.copy(heatOffAfterWarn = false)
        val rig = heating()
        advanceTimeBy(40 * MINUTE)
        assertNull(assertNotNull(rig.warning).offInMin)
        settings = settings.copy(heatOffAfterWarn = true, heatOffGraceMin = 15)
        advanceTimeBy(10 * MINUTE)
        assertTrue(rig.heats)
        settings = settings.copy(heatOffGraceMin = 1)
        advanceTimeBy(2_000)
        assertEquals(1, assertNotNull(rig.warning).offInMin)
        assertTrue(rig.heats)
        advanceTimeBy(MINUTE)
        assertFalse(rig.heats)
        rig.controller.disconnect()
    }

    @Test
    fun aLongerWarningTimeWithdrawsTheWarning() = runTest {
        val rig = heating()
        advanceTimeBy(11 * MINUTE)
        assertNotNull(rig.warning)
        settings = settings.copy(heatWarnMin = 30)
        advanceTimeBy(10 * MINUTE)
        assertNull(rig.warning)
        assertTrue(rig.heats)
        rig.controller.disconnect()
    }

    @Test
    fun aConnectionLostBeforeTheWarningLeavesTheWholeTime() = runTest {
        val rig = heating()
        advanceTimeBy(5 * MINUTE)
        loseConnection(rig, 30 * MINUTE)
        assertEquals(2, assertNotNull(rig.warning).offInMin)
        advanceTimeBy(2 * MINUTE - 5_000)
        assertTrue(rig.heats)
        advanceTimeBy(5_000)
        assertFalse(rig.heats)
        rig.controller.disconnect()
    }

    @Test
    fun aWarningThatComesBackIsShownForAMinute() = runTest {
        val rig = heating()
        advanceTimeBy(10 * MINUTE + 1_000)
        assertNotNull(rig.warning)
        loseConnection(rig, 30 * MINUTE)
        assertEquals(1, assertNotNull(rig.warning).offInMin)
        advanceTimeBy(MINUTE - 5_000)
        assertTrue(rig.heats)
        advanceTimeBy(5_000)
        assertFalse(rig.heats)
        rig.controller.disconnect()
    }

    /** Off is off: the warning from before must not shorten the time of a later heating. */
    @Test
    fun heatingAgainAfterItWasOffGetsAWarningOfItsOwn() = runTest {
        val rig = heating()
        advanceTimeBy(10 * MINUTE + 1_000)
        assertNotNull(rig.warning)
        // Switched off and on again at the device, each time without a connection: the app sees no operation
        rig.conn.failConnects = Int.MAX_VALUE
        rig.sim.disconnect()
        rig.sim.connect()
        rig.sim.write(VolcanoProtocol.HEATER_OFF, VolcanoProtocol.TRIGGER, true)
        rig.sim.disconnect()
        loseConnection(rig, MINUTE)
        advanceTimeBy(10_000)
        assertFalse(rig.device.state.value.heaterOn)
        rig.sim.disconnect()
        rig.sim.connect()
        rig.sim.write(VolcanoProtocol.HEATER_ON, VolcanoProtocol.TRIGGER, true)
        rig.sim.disconnect()
        loseConnection(rig, 60 * MINUTE)
        assertEquals(2, assertNotNull(rig.warning).offInMin)
        advanceTimeBy(2 * MINUTE - 5_000)
        assertTrue(rig.heats)
        advanceTimeBy(5_000)
        assertFalse(rig.heats)
        rig.controller.disconnect()
    }

    @Test
    fun aShakyConnectionDoesNotPushTheSwitchOffBackForever() = runTest {
        val rig = heating()
        advanceTimeBy(10 * MINUTE + 1_000)
        var minutes = 0.0
        while (rig.heats && minutes < 60) {
            advanceTimeBy(20_000)
            loseConnection(rig, 20_000)
            minutes += 43.0 / 60
        }
        assertTrue(minutes < 5, "off after $minutes minutes")
        rig.controller.disconnect()
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
