package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.limitOf
import sunny.app.sb.vapo.testing.safetyRig

/**
 * When the safety limit corrects the device, and when it does not: situations in which nothing else happens on the
 * device, so no later event covers for a missed correction (mutation probe, inbox/vapo-app#172).
 */
class SafetyCorrectionTest {
    private val volcano = DeviceModel.VolcanoHybrid
    private val venty = DeviceModel.Venty

    private fun TestScope.connected(limit: () -> Double): SafetyRig =
        safetyRig(volcano) { limitOf(volcano, limit()) }.also { it.connect() }

    /** The target the simulated Volcano really has. */
    private suspend fun SafetyRig.volcanoTarget() = VolcanoProtocol.decodeTemp(sim.read(VolcanoProtocol.TARGET_TEMP))

    /** At its target the device reports nothing for hours; the lower limit must not wait for its next message. */
    @Test
    fun aLimitLoweredWhileTheDeviceHoldsItsTemperatureCountsAtOnce() = runTest {
        var limit = 210.0
        val rig = connected { limit }
        rig.controller.setTarget(200.0)
        rig.controller.setHeaterOn(true)
        advanceTimeBy(10 * MINUTE)
        val settled = rig.device.state.value
        assertEquals(200.0, settled.currentTemp)
        advanceTimeBy(MINUTE)
        assertEquals(settled, rig.device.state.value, "nothing is reported any more")
        limit = 180.0
        advanceTimeBy(2_000)
        assertEquals(180.0, rig.volcanoTarget())
        rig.controller.disconnect()
    }

    @Test
    fun aTargetOneDegreeAboveTheLimitIsWrittenBack() = runTest {
        val rig = connected { 180.0 }
        rig.targetOnDevice(181.0)
        advanceTimeBy(1_000)
        assertEquals(180.0, rig.volcanoTarget())
        rig.controller.disconnect()
    }

    @Test
    fun theSameTooHighTargetIsWrittenBackEveryTime() = runTest {
        val rig = connected { 180.0 }
        repeat(3) {
            rig.targetOnDevice(205.0)
            advanceTimeBy(20_000)
            assertEquals(180.0, rig.volcanoTarget(), "time ${it + 1}")
        }
        rig.controller.disconnect()
    }

    /** The heater is off and the device reports the same values as before, so only the repeat itself can correct it. */
    @Test
    fun aWriteBackLostWithTheConnectionIsMadeUpFor() = runTest {
        val rig = connected { 190.0 }
        rig.conn.dropTargetWrites = 1
        rig.conn.failConnects = 3
        rig.targetOnDevice(205.0)
        advanceTimeBy(100)
        assertEquals(listOf(190.0), rig.conn.targets)
        rig.sim.disconnect()
        advanceTimeBy(MINUTE)
        assertEquals(ConnectionState.Connected, rig.device.connectionState.value)
        assertEquals(190.0, rig.volcanoTarget())
        rig.controller.disconnect()
    }

    /** What happened at the device while the connection was gone is not known: the target stays low. */
    @Test
    fun aLoweringForABoostIsNotUndoneAfterAConnectionLoss() = runTest {
        val rig = loweredForBoostAtTheDevice { 190.0 }
        rig.sim.disconnect()
        advanceTimeBy(10_000)
        assertEquals(ConnectionState.Connected, rig.device.connectionState.value)
        assertEquals(HeatMode.Boost, rig.device.state.value.heatMode)
        val written = rig.conn.targets.size
        leaveBoostAtTheDevice(rig)
        assertEquals(180.0, rig.device.state.value.targetTemp)
        assertEquals(written, rig.conn.targets.size)
        rig.controller.disconnect()
    }

    /** The limit was lowered meanwhile: the run log names the target the device gets, not the one from before. */
    @Test
    fun theRunLogNamesTheTargetThatIsRestored() = runTest {
        var limit = 190.0
        val rig = loweredForBoostAtTheDevice { limit }
        limit = 185.0
        advanceTimeBy(3_000)
        assertEquals(175.0, rig.device.state.value.targetTemp)
        rig.controller.runLog.clear()
        leaveBoostAtTheDevice(rig)
        assertEquals(185.0, rig.device.state.value.targetTemp)
        assertEquals(185.0, rig.controller.runLog.drain().single { it.text == "safety restore" }.celsius)
        rig.controller.disconnect()
    }

    /** Heating at 190 °C, then boost (+10 °C) with the button of the Venty: at a limit of 190 °C the watch writes 180 °C. */
    private fun TestScope.loweredForBoostAtTheDevice(limit: () -> Double): SafetyRig {
        val rig = safetyRig(venty) { limitOf(venty, limit()) }
        rig.connect()
        rig.controller.setTarget(190.0)
        rig.controller.setHeaterOn(true)
        advanceTimeBy(3_000)
        rig.modeButtonOnDevice()
        advanceTimeBy(3_000)
        assertEquals(180.0, rig.device.state.value.targetTemp)
        return rig
    }

    /** The button leads from boost through superboost to normal; pressed twice between two answers, the app sees no superboost. */
    private fun TestScope.leaveBoostAtTheDevice(rig: SafetyRig) {
        repeat(2) { rig.modeButtonOnDevice() }
        advanceTimeBy(5_000)
        assertEquals(HeatMode.Normal, rig.device.state.value.heatMode)
    }

    /** Before the first answer the offsets are unknown and count as 0; the mode is refused all the same once they are known. */
    @Test
    fun aTooHotBoostChosenBeforeTheOffsetsAreKnownIsRefused() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, 120.0) }
        rig.connect()
        rig.boostOffsetOnDevice(99)
        rig.controller.disconnect()
        advanceTimeBy(5_000)
        rig.controller.connect(rig.found)
        rig.device.connectionState.first { it == ConnectionState.Connected }
        assertNull(rig.device.state.value.boostOffset)
        rig.controller.setHeatMode(HeatMode.Boost)
        advanceTimeBy(10_000)
        assertEquals(HeatMode.Boost, assertIs<AppMessage.LimitRefused>(rig.controller.message.value).refusal.mode)
        assertFalse(rig.heats)
        assertEquals(emptyList(), rig.conn.commands.filter { it == "mode Boost" })
        rig.controller.disconnect()
    }

    /** What is shown before the connection stands is what the device will get. */
    @Test
    fun aTargetChosenBeforeConnectingStopsAtTheLimit() = runTest {
        val rig = safetyRig(volcano) { limitOf(volcano, 190.0) }
        rig.conn.failConnects = 1
        rig.controller.connect(rig.found)
        advanceTimeBy(500)
        rig.controller.setTarget(210.0)
        advanceTimeBy(100)
        assertEquals(190.0, rig.controller.presetTarget.value)
        advanceTimeBy(10_000)
        assertEquals(listOf(190.0), rig.conn.targets)
        rig.controller.disconnect()
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
