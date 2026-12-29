package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.ImportOffer
import sunny.app.sb.vapo.app.SafetySettings
import sunny.app.sb.vapo.app.readImport
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.storage.TextInMemory
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.testing.safetyRig

/** Repeats of repeats multiply: a small file could ask for more steps than fit into the memory (inbox/vapo-app#136). */
class PlanLimitTest {
    private fun workflow(name: String, steps: List<WorkflowStep>) = Workflow(name = name, steps = steps)

    /** 51^30 steps from 31 lines. */
    private val huge = workflow("Huge", listOf(WorkflowStep.SetTarget(180.0)) + List(30) { WorkflowStep.Repeat(100, 50) })

    /** [size] steps, most of them from a repeat. */
    private fun ofSize(size: Int) =
        workflow("Size $size", List(100) { WorkflowStep.Wait(1) } + WorkflowStep.Repeat(100, 49) + List(size - MAX_PLAN_STEPS) { WorkflowStep.Wait(1) })

    @Test
    fun exactlyTheLimitRuns() {
        assertFalse(ofSize(MAX_PLAN_STEPS).hasTooManySteps)
        assertEquals(MAX_PLAN_STEPS, ofSize(MAX_PLAN_STEPS).executionPlan().size)
        assertTrue(ofSize(MAX_PLAN_STEPS + 1).hasTooManySteps)
    }

    @Test
    fun aHugeWorkflowCanBeShownButNotRun() = runTest {
        assertTrue(huge.hasTooManySteps)
        assertEquals(MAX_PLAN_STEPS, huge.executionPlan().size)
        assertEquals(MAX_PLAN_STEPS, huge.targetProfile.size)

        val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
        rig.connect()
        val before = rig.conn.writes.size
        rig.controller.startWorkflow(huge)
        advanceTimeBy(5_000)
        assertEquals(AppMessage.WorkflowTooLong("Huge"), rig.controller.message.value)
        rig.controller.workflowRunner.start(huge, rig.device)
        advanceTimeBy(5_000)
        assertEquals(RunState.Failed(huge, RunFailure.TooManySteps), rig.controller.workflowRunner.state.value)
        assertEquals(before, rig.conn.writes.size)
        rig.controller.disconnect()
    }

    /** One the user already has must not make the stored list unreadable. */
    @Test
    fun aStoredHugeWorkflowStaysReadable() = runTest {
        val store = InMemoryTextStore()
        WorkflowRepository(store, backgroundScope, defaults = { emptyList() }).apply {
            load()
            save(huge)
            flush()
        }
        val after = WorkflowRepository(store, backgroundScope, defaults = { emptyList() }).apply { load() }
        assertEquals(huge.steps, after.workflows.value.single().steps)
    }

    @Test
    fun theImportLeavesItOutAndSaysSo() {
        fun import(vararg workflows: Workflow) = readImport(TextInMemory(WorkflowExchange.toFile(workflows.toList())))
        assertEquals(ImportOffer.Refused(AppMessage.ImportTooLong(listOf("Huge"))), import(huge))
        val some = assertIs<ImportOffer.Workflows>(import(huge, ofSize(MAX_PLAN_STEPS)))
        assertEquals(listOf("Size $MAX_PLAN_STEPS"), some.workflows.map { it.name })
        assertEquals(AppMessage.ImportTooLong(listOf("Huge")), some.message)
        assertEquals(null, assertIs<ImportOffer.Workflows>(import(ofSize(MAX_PLAN_STEPS))).message)
    }
}
