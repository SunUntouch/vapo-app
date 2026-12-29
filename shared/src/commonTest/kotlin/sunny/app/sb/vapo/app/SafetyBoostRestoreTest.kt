package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.sim.SimulatedVenty
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.limitOf
import sunny.app.sb.vapo.testing.safetyRig

/**
 * inbox/vapo-app#110: a target the safety watch lowered only because of a boost mode chosen on the
 * Venty's own button comes back when the button moves on to normal. All checks run on the bytes
 * written to the simulated Venty and on what the simulator itself heats to.
 *
 * The scene from the acceptance of #97 (19.12.2026): limit 190, offsets +15/+15, base 175 in boost
 * (effective 190), button → superboost (effective 205, the watch writes 160), button → normal.
 */
class SafetyBoostRestoreTest {

    private val venty = DeviceModel.Venty

    /** What the simulated Venty really heats to right now. */
    private val SafetyRig.simEffective get() = (sim as SimulatedVenty).effectiveTarget

    /** Base target the simulated device reports. */
    private val SafetyRig.target get() = device.state.value.targetTemp

    /** Offsets +15/+15, 180 in normal, then boost from the app (lowers to 175), then the button → superboost. */
    private fun TestScope.loweredBySuperboostButton(rig: SafetyRig) {
        rig.connect()
        rig.controller.command { setBoostOffset(15) }
        rig.controller.command { setSuperBoostOffset(15) }
        rig.controller.setTarget(180.0)
        rig.controller.command { setHeatMode(HeatMode.Normal) }
        advanceTimeBy(2_000)
        rig.controller.command { setHeatMode(HeatMode.Boost) }
        advanceTimeBy(3_000)
        assertEquals(175.0, rig.target, "boost from the app: 190 - 15")
        rig.modeButtonOnDevice()
        advanceTimeBy(3_000)
        assertEquals(HeatMode.SuperBoost, rig.device.state.value.heatMode)
        assertEquals(160.0, rig.target, "the watch lowered superboost to 190 - 30")
        assertEquals(LIMIT, rig.simEffective)
    }

    /**
     * What the device heats to now stays at or below the limit. Not the maximum since connecting: a
     * button press itself lifts the device above the limit until the watch writes back.
     */
    private fun SafetyRig.assertWithin(limit: Double = LIMIT) =
        assertTrue(simEffective <= limit + TOLERANCE, "device heats to $simEffective (writes: ${conn.commands})")

    @Test
    fun buttonSuperboostToNormalRestoresTheTargetFromBeforeTheLowering() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, LIMIT) }
        loweredBySuperboostButton(rig)
        val writes = rig.conn.targets.size
        rig.modeButtonOnDevice()
        advanceTimeBy(5_000)
        assertEquals(HeatMode.Normal, rig.device.state.value.heatMode)
        assertEquals(175.0, rig.target, "the target from before the superboost")
        assertEquals(175.0, rig.simEffective)
        assertEquals(listOf(175.0), rig.conn.targets.drop(writes), "exactly one restore write: ${rig.conn.commands}")
        rig.assertWithin()
        rig.controller.disconnect()
    }

    /** Both button presses (normal → boost → superboost) come from the device, the target from the app. */
    @Test
    fun buttonRoundTripFromNormalRestoresTheAppTarget() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, LIMIT) }
        rig.connect()
        rig.controller.setTarget(180.0)
        rig.controller.command { setHeatMode(HeatMode.Normal) }
        advanceTimeBy(2_000)
        rig.modeButtonOnDevice()
        rig.modeButtonOnDevice()
        advanceTimeBy(3_000)
        assertEquals(160.0, rig.target, "190 - (10 + 20)")
        rig.modeButtonOnDevice()
        advanceTimeBy(5_000)
        assertEquals(HeatMode.Normal, rig.device.state.value.heatMode)
        assertEquals(180.0, rig.target)
        rig.assertWithin()
        rig.controller.disconnect()
    }

    @Test
    fun targetChangedOnTheDeviceIsNotRestored() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, LIMIT) }
        loweredBySuperboostButton(rig)
        rig.targetOnDevice(155.0)
        advanceTimeBy(2_000)
        val writes = rig.conn.targets.size
        rig.modeButtonOnDevice()
        advanceTimeBy(5_000)
        assertEquals(HeatMode.Normal, rig.device.state.value.heatMode)
        assertEquals(155.0, rig.target)
        assertEquals(writes, rig.conn.targets.size, "no write: ${rig.conn.commands}")
        rig.controller.disconnect()
    }

    @Test
    fun targetChangedInTheAppIsNotRestored() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, LIMIT) }
        loweredBySuperboostButton(rig)
        rig.controller.setTarget(150.0)
        advanceTimeBy(2_000)
        val writes = rig.conn.targets.size
        rig.modeButtonOnDevice()
        advanceTimeBy(5_000)
        assertEquals(HeatMode.Normal, rig.device.state.value.heatMode)
        assertEquals(150.0, rig.target)
        assertEquals(writes, rig.conn.targets.size, "no write: ${rig.conn.commands}")
        rig.controller.disconnect()
    }

    /** The limit was lowered to 170 in between: the old 175 comes back only up to the limit. */
    @Test
    fun restoreStopsAtTheLimitOfTheNewMode() = runTest {
        var limit = LIMIT
        val rig = safetyRig(venty) { limitOf(venty, limit) }
        loweredBySuperboostButton(rig)
        limit = 170.0
        advanceTimeBy(3_000)
        assertEquals(140.0, rig.target, "superboost under the lower limit: 170 - 30")
        rig.modeButtonOnDevice()
        advanceTimeBy(5_000)
        assertEquals(HeatMode.Normal, rig.device.state.value.heatMode)
        assertEquals(170.0, rig.target, "175 from before, but only up to the limit")
        assertEquals(170.0, rig.simEffective)
        rig.controller.disconnect()
    }

    @Test
    fun noRestoreAfterAReconnect() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, LIMIT) }
        loweredBySuperboostButton(rig)
        rig.controller.disconnect()
        advanceTimeBy(2_000)
        rig.connect()
        advanceTimeBy(2_000)
        assertEquals(HeatMode.SuperBoost, rig.device.state.value.heatMode)
        val writes = rig.conn.targets.size
        rig.modeButtonOnDevice()
        advanceTimeBy(5_000)
        assertEquals(HeatMode.Normal, rig.device.state.value.heatMode)
        assertEquals(160.0, rig.target)
        assertEquals(writes, rig.conn.targets.size, "no write: ${rig.conn.commands}")
        rig.controller.disconnect()
    }

    /**
     * The app switches to normal itself: the mode switch is the app's (`VentyDevice.setHeatMode`
     * keeps its own lowerings), so the watch forgets its lowering and writes no target at all.
     */
    @Test
    fun appModeSwitchAfterTheLoweringWritesNoExtraTarget() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, LIMIT) }
        loweredBySuperboostButton(rig)
        val writes = rig.conn.targets.size
        rig.controller.command { setHeatMode(HeatMode.Normal) }
        advanceTimeBy(10_000)
        assertEquals(HeatMode.Normal, rig.device.state.value.heatMode)
        assertEquals(writes, rig.conn.targets.size, "no target write by the watch: ${rig.conn.commands}")
        rig.assertWithin()
        rig.controller.disconnect()
    }

    private companion object {
        const val LIMIT = 190.0
        const val TOLERANCE = 0.5
    }
}
