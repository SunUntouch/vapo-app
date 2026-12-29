package sunny.app.sb.vapo.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.TutorialSection
import sunny.app.sb.vapo.app.TutorialStep
import sunny.app.sb.vapo.app.connectTutorialDevice
import sunny.app.sb.vapo.app.discardRecording
import sunny.app.sb.vapo.app.setTutorialActive
import sunny.app.sb.vapo.app.startRecording
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * Starting the tour with work open: the edits in the editor are only thrown away for a tour that really starts, and a
 * recording of the user never becomes a part of it (inbox/vapo-app#149).
 */
@OptIn(ExperimentalTestApi::class)
internal class TourStartTest : TourWalk() {
    private val started = Look("start", configure = { it.copy(tutorial = it.tutorial.copy(offerPending = false), demoDevices = true) })

    /** An editor with one step, left open behind the device tab (only the tour does that). */
    private fun SkikoComposeUiTest.editBehind() {
        tap(s.tabWorkflows)
        tap(s.newWorkflow)
        tap(s.chipWait)
        app.settings.update { it.copy(tutorial = it.tutorial.copy(step = TutorialStep.Target.name)) }
        app.controller.setTutorialActive(true)
        settle()
        app.settings.update { it.copy(tutorial = it.tutorial.copy(step = null)) }
        app.controller.setTutorialActive(false)
        settle()
    }

    private fun SkikoComposeUiTest.openChoice() {
        onAllNodes(hasContentDescription(s.appSettings) and hasClickAction()).onFirst().performClick()
        pass(0)
        onNode(hasText(s.tutorialOpen) and hasClickAction()).performScrollTo().performClick()
        settle()
    }

    /** Taps [button] in the open question, not on the page behind it. */
    private fun SkikoComposeUiTest.answer(button: String) {
        onNode(hasText(button) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        pass(0)
    }

    /** The editor still holds its step: saved now, it is in the list. */
    private fun SkikoComposeUiTest.assertEditsThere() {
        assertFalse(app.tour(), "no tour")
        assertNull(step)
        assertFalse(nodes(isDialog()).any(), "no question is left open")
        while (shows(s.tutorialOpen)) {
            app.backStack.back()
            settle()
        }
        if (!shows(s.save))
            tap(s.tabWorkflows)
        tap(s.save)
        settle()
        assertEquals(1, app.workflows.workflows.value.count { w -> w.steps.singleOrNull() is WorkflowStep.Wait }, "the edits are there")
    }

    @Test
    fun editsStayWhenTheChoiceIsCancelled() = walk(started) {
        editBehind()
        openChoice()
        assertTrue(shows(s.tutorialChooseTitle))
        assertFalse(shows(s.discardChangesTitle))
        answer(s.cancel)
        settle()
        assertEditsThere()
    }

    @Test
    fun editsStayWhenTheRealDeviceStaysConnected() = walk(started) {
        editBehind()
        app.controller.connect(REAL_VOLCANO)
        settle()
        openChoice()
        tap(s.tutorialAll)
        settle()
        assertTrue(shows(s.tutorialDisconnectTitle))
        answer(s.cancel)
        settle()
        assertEquals(REAL_VOLCANO.address, app.controller.activeDevice.value?.address)
        assertEditsThere()
    }

    @Test
    fun aRunningRecordingRefusesTheTourAtOnce() = walk(started) {
        editBehind()
        app.controller.connectTutorialDevice()
        settle()
        app.controller.startRecording()
        openChoice()
        assertFalse(shows(s.tutorialChooseTitle))
        assertTrue(shows(s.message(AppMessage.TutorialBusy)))
        app.controller.discardRecording()
        settle()
        assertEditsThere()
    }

    /** A widget starts something while the question is open: "discard" was said to a tour that cannot come any more. */
    @Test
    fun editsStayWhenTheTourBecomesImpossibleDuringTheQuestion() = walk(started) {
        editBehind()
        app.controller.connectTutorialDevice()
        settle()
        openChoice()
        tap(s.tutorialAll)
        settle()
        assertTrue(shows(s.discardChangesTitle))
        app.controller.startRecording()
        answer(s.discard)
        settle()
        app.controller.discardRecording()
        settle()
        assertEditsThere()
    }

    @Test
    fun theTourStartsAfterDiscarding() = walk(started) {
        editBehind()
        openChoice()
        tap(s.tutorialSectionName(TutorialSection.Workflows))
        settle()
        assertFalse(app.tour(), "asked first")
        answer(s.discard)
        settle()
        assertShown(TutorialStep.WorkflowsTab)
        nextUntil(TutorialStep.AddTarget)
        assertShown(TutorialStep.AddTarget)
        nextUntil(TutorialStep.StartOwn)
        assertEquals(DefaultWorkflows.all(s).size, app.workflows.workflows.value.size, "nothing of the old edits")
    }

    /** A recording ended by itself (heater off) and waits for the editor. */
    private fun SkikoComposeUiTest.recordingWaits() {
        editBehind()
        app.controller.connectTutorialDevice()
        settle()
        app.controller.startRecording()
        app.controller.setHeaterOn(true)
        pass(20_000)
        app.controller.setTarget(190.0)
        pass(20_000)
        app.controller.setHeaterOn(false)
        settle()
        assertNotNull(app.controller.autoRecorded.value, "waits for the editor")
        // The message about it lies on the settings for a moment
        mainClock.advanceTimeBy(10_000)
        openChoice()
        tap(s.tutorialSectionName(TutorialSection.Workflows))
        settle()
        answer(s.discard)
        settle()
        assertTrue(shows(s.discardRecordingTitle), "the recording is asked about")
        assertFalse(app.tour())
    }

    @Test
    fun aWaitingRecordingIsNotPartOfTheTour() = walk(started) {
        recordingWaits()
        answer(s.save)
        settle()
        assertShown(TutorialStep.WorkflowsTab)
        val recording = app.workflows.workflows.value.single { w -> DefaultWorkflows.all(s).none { it.name == w.name } }
        nextUntil(TutorialStep.AddWait)
        act(TutorialStep.AddWait)
        waitForNextStep()
        nextUntil(TutorialStep.Save)
        act(TutorialStep.Save)
        waitForNextStep()
        nextUntil(TutorialStep.RunOwn)
        next()
        if (step == TutorialStep.Done)
            next()
        tap(s.tutorialCleanupRemove)
        settle()
        assertEquals(recording, app.workflows.workflows.value.single { it.id == recording.id }, "the recording is as it was")
        assertEquals(DefaultWorkflows.all(s).size + 1, app.workflows.workflows.value.size)
    }

    @Test
    fun aWaitingRecordingCanBeEditedInsteadOfTheTour() = walk(started) {
        recordingWaits()
        answer(s.keepEditing)
        settle()
        assertFalse(app.tour())
        assertNull(step)
        assertTrue(shows(s.save), "the recording is in the editor")
    }
}
