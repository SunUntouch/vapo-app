package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.effectiveTarget
import sunny.app.sb.vapo.sim.SimulatedVenty
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.limitOf
import sunny.app.sb.vapo.testing.safetyRig
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * The target limit (inbox/vapo-app#11) and the Venty's boost modes and boost offsets, checked on the
 * bytes written to the simulated Venty (inbox/vapo-app#93). Limit 190 °C; the simulated Venty has a
 * boost offset of 10 °C and a superboost offset of 20 °C, and superboost adds both (+30 °C), like
 * the real device (inbox/vapo-app#97). The other paths: [SafetyPathsTest].
 */
class SafetyBoostPathsTest {

    private val venty = DeviceModel.Venty

    /** Every target the app wrote stays at or below [max], and so does what the device heats to. */
    private fun SafetyRig.assertWithin(max: Double = VENTY_LIMIT) {
        val over = conn.targets.filter { it > max }
        assertTrue(over.isEmpty(), "targets above $max written: $over (all: ${conn.targets})")
        val effective = maxEffective
        assertTrue(effective == null || effective <= VENTY_LIMIT + TOLERANCE, "device heated to $effective (writes: ${conn.commands})")
    }

    @Test
    fun ventyBoostAndSuperboostLowerTheTargetBeforeTheModeWrite() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, VENTY_LIMIT) }
        rig.connect()
        rig.controller.setTarget(VENTY_LIMIT)
        advanceTimeBy(1_000)
        rig.controller.command { setHeatMode(HeatMode.Normal) }
        advanceTimeBy(2_000)
        rig.controller.command { setHeatMode(HeatMode.Boost) }
        advanceTimeBy(2_000)
        rig.controller.command { setHeatMode(HeatMode.SuperBoost) }
        advanceTimeBy(2_000)
        val cmds = rig.conn.commands
        assertEquals("target 180.0", cmds[cmds.indexOf("mode Boost") - 1], "$cmds")
        assertEquals("target 160.0", cmds[cmds.indexOf("mode SuperBoost") - 1], "$cmds")
        rig.assertWithin()
        rig.controller.disconnect()
    }

    @Test
    fun ventyRaisedBoostOffsetEndsAtTheLimit() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, VENTY_LIMIT) }
        rig.connect()
        rig.controller.setTarget(VENTY_LIMIT)
        advanceTimeBy(1_000)
        rig.controller.command { setHeatMode(HeatMode.Boost) }
        advanceTimeBy(3_000)
        assertEquals(180.0, rig.device.state.value.targetTemp)
        // The device lowers the target before the offset write (inbox/vapo-app#97, B3), so the
        // watch has nothing to write back and reports nothing
        rig.controller.command { setBoostOffset(25) }
        advanceTimeBy(3_000)
        assertEquals(165.0, rig.device.state.value.targetTemp)
        assertEquals(VENTY_LIMIT, rig.device.state.value.effectiveTarget())
        rig.assertWithin()
        rig.controller.disconnect()
    }

    @Test
    fun ventyRaisedSuperboostOffsetInNormalModeIsTakenIntoAccountOnTheSwitch() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, VENTY_LIMIT) }
        rig.connect()
        rig.controller.setTarget(VENTY_LIMIT)
        rig.controller.command { setHeatMode(HeatMode.Normal) }
        advanceTimeBy(2_000)
        rig.controller.command { setSuperBoostOffset(30) }
        advanceTimeBy(2_000)
        assertEquals(VENTY_LIMIT, rig.device.state.value.targetTemp, "normal mode: the offset does not count yet")
        rig.controller.command { setHeatMode(HeatMode.SuperBoost) }
        advanceTimeBy(3_000)
        assertEquals(150.0, rig.device.state.value.targetTemp, "190 - (10 + 30)")
        rig.assertWithin()
        rig.controller.disconnect()
    }

    /** inbox/vapo-app#97 B3: a raised offset in the active boost mode lowers the target first. */
    @Test
    fun ventyBoostOffsetRaiseLowersTheTargetFirst() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, VENTY_LIMIT) }
        rig.connect()
        rig.controller.setTarget(VENTY_LIMIT)
        advanceTimeBy(1_000)
        rig.controller.command { setHeatMode(HeatMode.Boost) }
        advanceTimeBy(3_000)
        rig.controller.command { setBoostOffset(25) }
        advanceTimeBy(3_000)
        val cmds = rig.conn.commands
        assertEquals("target 165.0", cmds[cmds.indexOf("boost 25") - 1], "$cmds")
        rig.assertWithin()
        rig.controller.disconnect()
    }

    /**
     * inbox/vapo-app#97 B2: boost → normal runs through superboost (the real Venty ignores boost →
     * normal); every step is checked against the limit, and the target from before the boost (lowered
 * for the boost) is restored afterwards.
     */
    @Test
    fun ventyBoostToNormalNeverPassesTheLimit() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, VENTY_LIMIT) }
        rig.connect()
        rig.controller.setTarget(VENTY_LIMIT)
        advanceTimeBy(1_000)
        rig.controller.command { setHeatMode(HeatMode.Boost) }
        advanceTimeBy(3_000)
        assertEquals(180.0, rig.device.state.value.targetTemp)
        rig.controller.command { setHeatMode(HeatMode.Normal) }
        advanceTimeBy(5_000)
        assertEquals(HeatMode.Normal, rig.device.state.value.heatMode)
        rig.assertWithin()
        // The target set before the boost comes back: the lowering was only for the boost
        assertEquals(VENTY_LIMIT, rig.device.state.value.targetTemp, "the target from before the boost")
        rig.controller.disconnect()
    }

    /**
     * inbox/vapo-app#97 B1: [VentyDevice.setHeatMode] waits until the device confirmed the new mode,
     * so a target written right afterwards is limited for that mode (boost: 180 °C at a 190 °C limit).
     */
    @Test
    fun ventyTargetRightAfterABoostSwitchCountsTheNewMode() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, VENTY_LIMIT) }
        rig.connect()
        val wf = Workflow(
            name = "boost",
            steps = listOf(
                WorkflowStep.SetTarget(180.0, waitUntilReached = false),
                WorkflowStep.SetHeatMode(HeatMode.Boost),
                WorkflowStep.SetTarget(VENTY_LIMIT, waitUntilReached = false),
                WorkflowStep.Wait(5),
            ),
            heaterOffAtEnd = false,
        )
        rig.controller.startWorkflow(wf)
        advanceTimeBy(10_000)
        rig.assertWithin(max = VENTY_LIMIT - 10)
        rig.controller.disconnect()
    }

    /** What the simulated Venty really heats to right now. */
    private val SafetyRig.simEffective get() = (sim as SimulatedVenty).effectiveTarget

    /**
     * The scene that failed on the real Venty (inbox/vapo-app#97, 19.12.2026): limit 190, offsets
     * +15/+15, target 180, boost, then normal. Boost must settle at base 175 (effective 190) without
     * a write-back loop, the way back to normal (via superboost) must stay at the limit, and normal
     * must end at 180 again (on the device it ended at 190).
     */
    @Test
    fun ventyBoostAndBackWithEqualOffsetsLikeOnTheRealDevice() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, VENTY_LIMIT) }
        rig.connect()
        rig.controller.command { setBoostOffset(15) }
        rig.controller.command { setSuperBoostOffset(15) }
        rig.controller.setTarget(180.0)
        rig.controller.command { setHeatMode(HeatMode.Normal) }
        advanceTimeBy(2_000)
        rig.controller.command { setHeatMode(HeatMode.Boost) }
        advanceTimeBy(3_000)
        assertEquals(175.0, rig.device.state.value.targetTemp)
        assertEquals(VENTY_LIMIT, rig.simEffective)
        val targetWrites = rig.conn.targets.size
        advanceTimeBy(5_000)
        assertEquals(targetWrites, rig.conn.targets.size, "no write-back loop: ${rig.conn.commands}")
        rig.controller.command { setHeatMode(HeatMode.Normal) }
        advanceTimeBy(5_000)
        assertEquals(HeatMode.Normal, rig.device.state.value.heatMode)
        assertEquals(180.0, rig.device.state.value.targetTemp, "back at the target from before the boost")
        rig.assertWithin()
        rig.controller.disconnect()
    }

    /** Superboost chosen on the device's own button: the watch writes the base target back. */
    @Test
    fun ventySuperboostFromTheDeviceButtonIsWrittenBack() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, VENTY_LIMIT) }
        rig.connect()
        rig.controller.setTarget(180.0)
        rig.controller.command { setHeatMode(HeatMode.Normal) }
        advanceTimeBy(2_000)
        rig.modeButtonOnDevice()
        rig.modeButtonOnDevice()
        advanceTimeBy(3_000)
        assertEquals(HeatMode.SuperBoost, rig.device.state.value.heatMode)
        assertEquals(160.0, rig.device.state.value.targetTemp, "190 - (10 + 20)")
        assertEquals(VENTY_LIMIT, rig.simEffective)
        rig.controller.disconnect()
    }

    /** Tapping the active boost mode again must not move the Venty on to superboost. */
    @Test
    fun ventyTappingTheActiveBoostAgainKeepsBoost() = runTest {
        val rig = safetyRig(venty) { SafetySettings() }
        rig.connect()
        rig.controller.command { setHeatMode(HeatMode.Normal) }
        advanceTimeBy(1_000)
        rig.controller.command { setHeatMode(HeatMode.Boost) }
        advanceTimeBy(1_000)
        rig.controller.command { setHeatMode(HeatMode.Boost) }
        advanceTimeBy(2_000)
        assertEquals(HeatMode.Boost, rig.device.state.value.heatMode)
        assertEquals(1, rig.conn.commands.count { it == "mode Boost" }, "${rig.conn.commands}")
        rig.controller.disconnect()
    }

    /**
     * Without a limit the base target stays the same through every mode switch, also on the answers
     * that still carry the effective target of the mode before.
     */
    @Test
    fun ventyBaseTargetNeverJumpsOnModeSwitches() = runTest {
        val rig = safetyRig(venty) { SafetySettings() }
        rig.connect()
        rig.controller.setTarget(180.0)
        advanceTimeBy(1_000)
        val seen = mutableSetOf<Double?>()
        backgroundScope.launch { rig.device.state.collect { seen += it.targetTemp } }
        for (m in listOf(HeatMode.Normal, HeatMode.Boost, HeatMode.SuperBoost, HeatMode.Boost, HeatMode.Normal, HeatMode.SuperBoost, HeatMode.Normal)) {
            rig.controller.command { setHeatMode(m) }
            advanceTimeBy(1_500)
            assertEquals(m, rig.device.state.value.heatMode)
        }
        assertEquals(setOf<Double?>(180.0), seen)
        rig.controller.disconnect()
    }

    private companion object {
        const val VENTY_LIMIT = 190.0
        const val TOLERANCE = 0.5
    }
}
