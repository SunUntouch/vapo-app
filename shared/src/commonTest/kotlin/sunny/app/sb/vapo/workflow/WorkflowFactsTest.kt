package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode

class WorkflowFactsTest {

    private val volcano = DeviceModel.VolcanoHybrid
    private val volcanoCapabilities = setOf(Capability.Pump)
    private val venty = DeviceModel.Venty
    private val ventyCapabilities = setOf(Capability.BoostModes, Capability.Battery)

    private fun workflow(vararg steps: WorkflowStep, model: DeviceModel? = null) =
        Workflow(name = "test", model = model, steps = steps.toList())

    @Test
    fun fitsWhenEveryCapabilityIsThere() {
        val pumping = workflow(WorkflowStep.SetTarget(180.0), WorkflowStep.Pump(20))
        assertTrue(pumping.incompatibilityReasons(volcano, volcanoCapabilities).isEmpty())
    }

    @Test
    fun namesTheMissingPump() {
        val pumping = workflow(WorkflowStep.Pump(20), model = volcano)
        assertEquals(
            listOf<IncompatibilityReason>(IncompatibilityReason.MissingCapability(Capability.Pump)),
            pumping.incompatibilityReasons(venty, ventyCapabilities),
        )
    }

    @Test
    fun namesTheMissingBoostModes() {
        val boosting = workflow(WorkflowStep.SetHeatMode(HeatMode.Boost))
        assertEquals(
            listOf<IncompatibilityReason>(IncompatibilityReason.MissingCapability(Capability.BoostModes)),
            boosting.incompatibilityReasons(volcano, volcanoCapabilities),
        )
    }

    @Test
    fun namesTheModelOnlyWhenNoCapabilityIsMissing() {
        val forVenty = workflow(WorkflowStep.SetTarget(180.0), model = venty)
        assertEquals(
            listOf<IncompatibilityReason>(IncompatibilityReason.OtherModel(venty)),
            forVenty.incompatibilityReasons(volcano, volcanoCapabilities),
        )
    }

    @Test
    fun normalHeatModeNeedsNoBoost() {
        val normal = workflow(WorkflowStep.SetHeatMode(HeatMode.Normal))
        assertTrue(normal.incompatibilityReasons(volcano, volcanoCapabilities).isEmpty())
    }

    @Test
    fun sequenceFollowsTheStepsAndUnrollsRepeats() {
        val kinds = workflow(
            WorkflowStep.SetTarget(180.0),
            WorkflowStep.Pump(20),
            WorkflowStep.Wait(10),
            WorkflowStep.Repeat(steps = 2, times = 1),
        ).sequenceSegments().map { it.kind }
        assertEquals(
            listOf(SegmentKind.Heat, SegmentKind.HeatAir, SegmentKind.Wait, SegmentKind.HeatAir, SegmentKind.Wait),
            kinds,
        )
    }

    @Test
    fun pumpingShowsWhetherTheHeaterRuns() {
        val kinds = workflow(
            WorkflowStep.Pump(10),
            WorkflowStep.Heater(true),
            WorkflowStep.Pump(10),
            WorkflowStep.Heater(false),
            WorkflowStep.Pump(10),
            WorkflowStep.Pump(10, during = listOf(TimedTarget(5, 190.0))),
        ).sequenceSegments().map { it.kind }
        assertEquals(
            listOf(SegmentKind.Air, SegmentKind.Heat, SegmentKind.HeatAir, SegmentKind.Wait, SegmentKind.Air, SegmentKind.HeatAir),
            kinds,
        )
    }

    @Test
    fun boostIsItsOwnKind() {
        val segments = workflow(WorkflowStep.SetHeatMode(HeatMode.SuperBoost), WorkflowStep.Heater(false)).sequenceSegments()
        assertEquals(listOf(SegmentKind.Boost, SegmentKind.Wait), segments.map { it.kind })
    }

    @Test
    fun longerBlocksAreWiderWithinLimits() {
        val weights = workflow(WorkflowStep.Pump(1), WorkflowStep.Pump(25), WorkflowStep.Pump(600))
            .sequenceSegments().map { it.weight }
        assertTrue(weights[0] < weights[1] && weights[1] < weights[2])
        assertEquals(1.5f, weights[0])
        assertEquals(4f, weights[2])
    }

    @Test
    fun emptyWorkflowHasNoSegments() {
        assertTrue(workflow().sequenceSegments().isEmpty())
    }
}
