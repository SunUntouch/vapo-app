package sunny.app.sb.vapo.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowLock
import sunny.app.sb.vapo.workflow.WorkflowStep

/** Change detection and the saved form of the workflow editor. */
class WorkflowEditorStateTest {

    private val heat = WorkflowStep.SetTarget(180.0)
    private val hold = WorkflowStep.Wait(60)
    private val pump = WorkflowStep.Pump(30)

    private val stored = Workflow(id = "a", name = "Balloons", steps = listOf(heat, hold, pump))

    private fun open(workflow: Workflow = stored, kind: EditorKind = EditorKind.Existing) =
        WorkflowEditorState(kind, workflow)

    @Test
    fun anUntouchedWorkflowHasNothingToLose() {
        val state = open()
        assertEquals(0, state.changeCount)
        assertFalse(state.hasUnsavedWork)
    }

    @Test
    fun everyEditedPartCounts() {
        val state = open()
        state.name = "Other"
        state.model = DeviceModel.VolcanoHybrid
        state.heaterOffAtEnd = false
        state.steps[0] = WorkflowStep.SetTarget(185.0)
        assertEquals(4, state.changeCount)
        assertTrue(state.hasUnsavedWork)
    }

    @Test
    fun changingAValueBackLeavesNothingToLose() {
        val state = open()
        state.steps[0] = WorkflowStep.SetTarget(185.0)
        state.steps[0] = heat
        assertFalse(state.hasUnsavedWork)
    }

    @Test
    fun stepsAreComparedByEditDistance() {
        val steps = listOf(heat, hold, pump)
        assertEquals(0, stepChanges(steps, steps))
        // One step inserted in front: one change, not "every step moved"
        assertEquals(1, stepChanges(steps, listOf(hold) + steps))
        assertEquals(1, stepChanges(steps, listOf(heat, pump)))
        assertEquals(2, stepChanges(steps, listOf(hold, heat, pump)))
        assertEquals(3, stepChanges(emptyList(), steps))
        assertEquals(3, stepChanges(steps, emptyList()))
    }

    @Test
    fun aRecordingIsUnsavedWithoutAnyEdit() {
        val state = open(kind = EditorKind.Recording)
        assertEquals(0, state.changeCount)
        assertTrue(state.hasUnsavedWork)
    }

    @Test
    fun aNewEmptyWorkflowCanBeClosedButNotSaved() {
        val state = open(Workflow(name = "New workflow"), EditorKind.New)
        assertFalse(state.hasUnsavedWork)
        assertFalse(state.canSave)
        state.steps += heat
        assertTrue(state.hasUnsavedWork)
        assertTrue(state.canSave)
    }

    @Test
    fun savingKeepsWhatChangedInTheRepositoryMeanwhile() {
        val state = open()
        state.name = "  "
        state.steps.removeAt(2)
        val now = stored.copy(favorite = true, lock = WorkflowLock.Delete, runCount = 7, lastRunAt = 123L)
        val saved = state.toSave(now, "New workflow")
        assertEquals("New workflow", saved.name)
        assertEquals(listOf(heat, hold), saved.steps)
        assertTrue(saved.favorite)
        assertEquals(WorkflowLock.Delete, saved.lock)
        assertEquals(7, saved.runCount)
    }

    @Test
    fun theEditsSurviveTheSavedForm() {
        val state = open(kind = EditorKind.Recording)
        state.name = "Evening"
        state.steps[1] = WorkflowStep.Wait(90)
        val restored = assertNotNull(WorkflowEditorState.decode(state.encode()))
        assertEquals(EditorKind.Recording, restored.kind)
        assertEquals(stored, restored.original)
        assertEquals(state.edited, restored.edited)
        assertEquals(2, restored.changeCount)
    }

    @Test
    fun anEmptyOrBrokenTextMeansNoEditor() {
        assertNull(WorkflowEditorState.decode(""))
        assertNull(WorkflowEditorState.decode("{broken"))
    }
}
