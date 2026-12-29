package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.limitOf
import sunny.app.sb.vapo.testing.safetyRig
import sunny.app.sb.vapo.workflow.TimedTarget
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * Does the target limit (inbox/vapo-app#11) hold on every path that sets a target? Checked on the
 * bytes the real device classes write to a simulated Volcano and Venty (inbox/vapo-app#93).
 *
 * Volcano limit 200 °C, Venty limit 190 °C; the simulated Venty has a boost offset of 10 °C and a
 * superboost offset of 20 °C.
 */
class SafetyPathsTest {

    private val volcano = DeviceModel.VolcanoHybrid
    private val venty = DeviceModel.Venty

    private fun limit(model: DeviceModel) = if (model == DeviceModel.Venty) VENTY_LIMIT else VOLCANO_LIMIT

    /** Every target the app wrote stays at or below [max], and so does what the device heats to. */
    private fun SafetyRig.assertWithin(max: Double = limit(model)) {
        val over = conn.targets.filter { it > max }
        assertTrue(over.isEmpty(), "targets above $max written: $over (all: ${conn.targets})")
        val effective = maxEffective
        assertTrue(effective == null || effective <= limit(model) + TOLERANCE, "device heated to $effective (writes: ${conn.commands})")
    }

    private fun both(block: suspend kotlinx.coroutines.test.TestScope.(DeviceModel) -> Unit) {
        for (model in listOf(volcano, venty))
            runTest { block(model) }
    }

    // --- 1. Manual target, −/+ steps, preset target on connect ---------------------------------

    @Test
    fun manualTargetAboveTheLimitWritesTheLimit() = both { model ->
        val rig = safetyRig(model) { limitOf(model, limit(model)) }
        rig.connect()
        rig.controller.setTarget(225.0)
        advanceTimeBy(1_000)
        // Direct device command (widget, notification and tile buttons use controller.command too)
        rig.controller.command { setTargetTemp(240.0) }
        advanceTimeBy(1_000)
        assertEquals(listOf(limit(model), limit(model)), rig.conn.targets, "$model")
        rig.assertWithin()
        rig.controller.disconnect()
    }

    @Test
    fun plusStepsAtTheLimitStayAtTheLimit() = both { model ->
        val rig = safetyRig(model) { limitOf(model, limit(model)) }
        rig.connect()
        rig.controller.setTarget(limit(model))
        advanceTimeBy(1_000)
        repeat(3) {
            rig.controller.stepTarget(+1, TempUnit.Celsius)
            advanceTimeBy(1_000)
        }
        repeat(3) {
            rig.controller.stepTarget(+1, TempUnit.Fahrenheit)
            advanceTimeBy(1_000)
        }
        assertTrue(rig.conn.targets.size >= 4, "$model: ${rig.conn.targets}")
        rig.assertWithin()
        rig.controller.disconnect()
    }

    @Test
    fun minusStepWorksBelowTheLimit() = both { model ->
        val rig = safetyRig(model) { limitOf(model, limit(model)) }
        rig.connect()
        rig.controller.setTarget(limit(model))
        advanceTimeBy(1_000)
        rig.controller.stepTarget(-1, TempUnit.Celsius)
        advanceTimeBy(1_000)
        assertEquals(limit(model) - 1, rig.conn.targets.last(), "$model")
        rig.controller.disconnect()
    }

    @Test
    fun presetTargetOnConnectIsClamped() = both { model ->
        val rig = safetyRig(model) { limitOf(model, limit(model)) }
        rig.controller.connect(rig.found)
        // Still connecting: the target is remembered as preset and sent once the connection stands
        rig.controller.setTarget(225.0)
        advanceTimeBy(SafetyRig.CONNECT_MS)
        assertEquals(limit(model), rig.conn.targets.first(), "$model")
        rig.assertWithin()
        rig.controller.disconnect()
    }

    @Test
    fun presetTargetChosenBeforeTheLimitWasSwitchedOnIsClamped() = both { model ->
        var safety = SafetySettings()
        val rig = safetyRig(model) { safety }
        rig.controller.connect(rig.found)
        rig.controller.setTarget(205.0)
        safety = limitOf(model, limit(model))
        advanceTimeBy(SafetyRig.CONNECT_MS)
        assertEquals(limit(model), rig.conn.targets.first(), "$model")
        rig.controller.disconnect()
    }

    // --- 2. Workflows: "heat to", targets while pumping, the target check's retry ----------------

    @Test
    fun workflowSetTargetAboveTheLimit() = both { model ->
        val rig = safetyRig(model) { limitOf(model, limit(model)) }
        rig.connect()
        rig.controller.startWorkflow(Workflow(name = "hot", steps = listOf(WorkflowStep.SetTarget(225.0, waitUntilReached = false)), heaterOffAtEnd = false))
        advanceTimeBy(5_000)
        assertEquals(limit(model), rig.conn.targets.first(), "$model")
        rig.assertWithin()
        rig.controller.disconnect()
    }

    @Test
    fun volcanoTargetsWhilePumpingAndFillingABalloon() = runTest {
        val rig = safetyRig(volcano) { limitOf(volcano, VOLCANO_LIMIT) }
        rig.connect()
        val wf = Workflow(
            name = "during",
            steps = listOf(
                WorkflowStep.SetTarget(190.0, waitUntilReached = false),
                WorkflowStep.Pump(6, during = listOf(TimedTarget(2, 215.0))),
                WorkflowStep.FillBalloon("p", "balloon", 6_000, during = listOf(TimedTarget(1, 230.0), TimedTarget(3, 260.0))),
            ),
            heaterOffAtEnd = false,
        )
        rig.controller.startWorkflow(wf)
        advanceTimeBy(30_000)
        // "heat to" 190, then the three changes while pumping, each clamped to the limit
        assertEquals(listOf(190.0, VOLCANO_LIMIT, VOLCANO_LIMIT, VOLCANO_LIMIT), rig.conn.targets.take(4))
        rig.assertWithin()
        rig.controller.disconnect()
    }

    @Test
    fun theTargetChecksRetryStaysWithinTheLimit() = runTest {
        val rig = safetyRig(volcano) { limitOf(volcano, VOLCANO_LIMIT) }
        rig.connect()
        // The first write gets lost: the target check of the workflow writes again
        rig.conn.dropTargetWrites = 1
        rig.controller.startWorkflow(Workflow(name = "hot", steps = listOf(WorkflowStep.SetTarget(225.0, waitUntilReached = false), WorkflowStep.Wait(10)), heaterOffAtEnd = false))
        advanceTimeBy(15_000)
        assertTrue(rig.conn.targets.size >= 2, "retried: ${rig.conn.targets}")
        assertEquals(VOLCANO_LIMIT, rig.device.state.value.targetTemp)
        rig.assertWithin()
        rig.controller.disconnect()
    }

    @Test
    fun ventyWorkflowBoostAndTargetStayWithinTheLimit() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, VENTY_LIMIT) }
        rig.connect()
        val wf = Workflow(
            name = "boost",
            steps = listOf(
                WorkflowStep.SetTarget(VENTY_LIMIT, waitUntilReached = false),
                WorkflowStep.SetHeatMode(HeatMode.Boost),
                // Until the device has confirmed boost (see ventyTargetRightAfterABoostSwitchCountsTheNewMode)
                WorkflowStep.Wait(2),
                // Above the limit minus the boost offset: the device lowers it, the target check retries
                WorkflowStep.SetTarget(VENTY_LIMIT, waitUntilReached = false),
                WorkflowStep.Wait(15),
            ),
            heaterOffAtEnd = false,
        )
        rig.controller.startWorkflow(wf)
        advanceTimeBy(30_000)
        assertEquals(HeatMode.Boost, rig.device.state.value.heatMode)
        assertEquals(VENTY_LIMIT - 10, rig.device.state.value.targetTemp)
        rig.assertWithin()
        rig.controller.disconnect()
    }

    // --- 3. Voice command, hose stairs --------------------------------------------------------------

    @Test
    fun voiceCommandAboveTheLimit() = both { model ->
        val rig = safetyRig(model) { limitOf(model, limit(model)) }
        rig.connect()
        rig.controller.runVoice("250 Grad", emptyList(), TempUnit.Celsius)
        advanceTimeBy(1_000)
        rig.controller.runVoice("480 Fahrenheit", emptyList(), TempUnit.Celsius)
        advanceTimeBy(1_000)
        rig.controller.runVoice("plus 5", emptyList(), TempUnit.Celsius)
        advanceTimeBy(1_000)
        assertTrue(rig.conn.targets.size >= 2, "$model: ${rig.conn.targets}")
        rig.assertWithin()
        rig.controller.disconnect()
    }

    @Test
    fun hoseStairsStopAtTheLimit() = runTest {
        val hose = HoseSettings(enabled = true, hitSeconds = 2, stairs = true, stairStepC = 10, stairEvery = 1, stairMaxC = 230.0)
        val rig = safetyRig(volcano, hose) { limitOf(volcano, VOLCANO_LIMIT) }
        rig.connect()
        rig.controller.setTarget(185.0)
        advanceTimeBy(1_000)
        repeat(4) {
            rig.controller.hose.startHit()
            advanceTimeBy(3_000)
        }
        assertEquals(listOf(185.0, 195.0, VOLCANO_LIMIT), rig.conn.targets.distinctConsecutive())
        rig.assertWithin()
        rig.controller.disconnect()
    }

    // --- 5. Device side, lowered limit, limit off, below the device minimum, Fahrenheit ------------

    @Test
    fun aTargetTurnedUpOnTheDeviceIsWrittenBack() = both { model ->
        val rig = safetyRig(model) { limitOf(model, limit(model)) }
        rig.connect()
        rig.targetOnDevice(205.0)
        advanceTimeBy(3_000)
        assertEquals(listOf(limit(model)), rig.conn.targets, "$model")
        assertEquals(limit(model), rig.device.state.value.targetTemp, "$model")
        assertEquals(AppMessage.TargetLimited(limit(model)), rig.controller.message.value)
        rig.controller.disconnect()
    }

    @Test
    fun ventyBoostOffsetRaisedOnTheDeviceIsWrittenBack() = runTest {
        val rig = safetyRig(venty) { limitOf(venty, VENTY_LIMIT) }
        rig.connect()
        rig.controller.setTarget(170.0)
        rig.controller.command { setHeatMode(HeatMode.Boost) }
        advanceTimeBy(3_000)
        rig.boostOffsetOnDevice(30)
        advanceTimeBy(3_000)
        assertEquals(160.0, rig.device.state.value.targetTemp)
        rig.controller.disconnect()
    }

    /**
     * Finding: the watch remembers the state it corrected and does not write again for the same
     * state. When that one write-back is lost on the way (run logs: about 7 % of target writes on the
     * Volcano), the device keeps heating above the limit until something else changes.
     */
    @Test
    fun aLostWriteBackIsRepeatedOnTheVolcano() = runTest { lostWriteBack(volcano) }

    @Test
    fun aLostWriteBackIsRepeatedOnTheVenty() = runTest { lostWriteBack(venty) }

    private suspend fun kotlinx.coroutines.test.TestScope.lostWriteBack(model: DeviceModel) {
        val rig = safetyRig(model) { limitOf(model, limit(model)) }
        rig.connect()
        rig.conn.dropTargetWrites = 1
        rig.targetOnDevice(205.0)
        advanceTimeBy(10_000)
        assertEquals(limit(model), rig.device.state.value.targetTemp, "$model, writes: ${rig.conn.targets}")
        rig.controller.disconnect()
    }

    @Test
    fun aLimitLoweredWhileHeatingIsAppliedWithinSeconds() = both { model ->
        var safety = limitOf(model, 210.0)
        val rig = safetyRig(model) { safety }
        rig.connect()
        rig.controller.setTarget(200.0)
        rig.controller.setHeaterOn(true)
        advanceTimeBy(3_000)
        assertEquals(200.0, rig.device.state.value.targetTemp, "$model")
        safety = limitOf(model, 180.0)
        advanceTimeBy(3_000)
        assertEquals(180.0, rig.device.state.value.targetTemp, "$model")
        assertEquals(180.0, rig.device.tempRange.endInclusive, "$model")
        rig.controller.disconnect()
    }

    @Test
    fun ventyLimitLoweredInBoostCountsTheOffset() = runTest {
        var safety = limitOf(venty, 210.0)
        val rig = safetyRig(venty) { safety }
        rig.connect()
        rig.controller.setTarget(195.0)
        rig.controller.command { setHeatMode(HeatMode.Boost) }
        advanceTimeBy(3_000)
        safety = limitOf(venty, 180.0)
        advanceTimeBy(3_000)
        assertEquals(170.0, rig.device.state.value.targetTemp)
        rig.controller.disconnect()
    }

    @Test
    fun withTheLimitOffTheDeviceRangeApplies() = both { model ->
        val rig = safetyRig(model) { SafetySettings(maxTargetC = mapOf(rig0(model) to 150.0)) }
        rig.connect()
        rig.controller.setTarget(260.0)
        advanceTimeBy(3_000)
        val deviceMax = SafetySettings.deviceMax(model)!!
        assertEquals(deviceMax, rig.device.tempRange.endInclusive, "$model")
        assertEquals(listOf(deviceMax), rig.conn.targets, "$model: the stored 150 °C is not used while off")
        rig.controller.disconnect()
    }

    @Test
    fun aLimitBelowTheDeviceMinimumHoldsTheMinimumWithoutAWriteLoop() = both { model ->
        // The slider stops at 100 °C, but a restored backup or an edited file may hold less
        val rig = safetyRig(model) { limitOf(model, 30.0) }
        rig.connect()
        assertEquals(40.0, rig.device.tempRange.endInclusive, "$model")
        rig.controller.setTarget(180.0)
        rig.controller.setHeaterOn(true)
        advanceTimeBy(10_000)
        assertEquals(40.0, rig.device.state.value.targetTemp, "$model")
        assertTrue(rig.conn.targets.all { it <= 40.0 }, "$model: ${rig.conn.targets}")
        // The unreachable limit is written back after each change (heater on), but not in a loop
        val settled = rig.conn.targets.size
        advanceTimeBy(60_000)
        assertEquals(settled, rig.conn.targets.size, "$model: no endless write-back, got ${rig.conn.targets}")
        rig.controller.disconnect()
    }

    @Test
    fun deviceInFahrenheitKeepsTheLimit() = both { model ->
        val rig = safetyRig(model) { limitOf(model, limit(model)) }
        rig.connect()
        rig.controller.command { setFahrenheit(true) }
        advanceTimeBy(2_000)
        assertEquals(true, rig.device.state.value.fahrenheit, "$model")
        // 437 °F = 225 °C; the protocol carries °C in both units
        rig.controller.runVoice("437", emptyList(), TempUnit.Fahrenheit)
        advanceTimeBy(1_000)
        rig.controller.stepTarget(+1, TempUnit.Fahrenheit)
        advanceTimeBy(1_000)
        assertEquals(limit(model), rig.conn.targets.first(), "$model")
        rig.assertWithin()
        rig.controller.disconnect()
    }

    private fun rig0(model: DeviceModel) = limitOf(model, 0.0).maxTargetC.keys.single()

    private fun List<Double>.distinctConsecutive(): List<Double> =
        fold(mutableListOf()) { acc, v ->
            if (acc.lastOrNull() != v)
                acc += v
            acc
        }

    private companion object {
        const val VOLCANO_LIMIT = 200.0
        const val VENTY_LIMIT = 190.0
        const val TOLERANCE = 0.5
    }
}
