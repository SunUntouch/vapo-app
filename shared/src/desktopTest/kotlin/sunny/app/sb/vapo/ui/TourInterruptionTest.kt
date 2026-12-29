package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTouchInput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.TutorialAction
import sunny.app.sb.vapo.app.TutorialSection
import sunny.app.sb.vapo.app.TutorialStep
import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.i18n.TempUnitSetting
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.sim.SimulatedVolcano
import sunny.app.sb.vapo.util.withUnit
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/** The tour with something in between: a turned phone, the end of the app, "back", real devices, an open editor. */
@OptIn(ExperimentalTestApi::class)
internal class TourInterruptionTest : TourWalk() {
    // --- Interruptions ---

    @Test
    fun turningThePhoneKeepsStepAndPage() = walk(Look("turned")) {
        start(null)
        for (expected in steps(null)) {
            val pointed = target != null
            turn()
            assertShown(expected)
            assertEquals(pointed, target != null, "$expected after turning")
            next()
        }
        assertNull(step)
    }

    /** The app was ended at any step: going on shows what the step is about. */
    @Test
    fun everyStepGoesOnAfterTheEndOfTheApp() = walk(Look("ended")) {
        start(null)
        for (expected in steps(null)) {
            val pointed = target != null
            endAndStartAgain(keepPages = expected.ordinal % 2 == 0)
            assertShown(expected)
            assertEquals(pointed, target != null, "$expected after the end of the app")
            assertNothingBehind("$expected")
            next()
        }
        assertNull(step)
    }

    /** "Back" to a step that is done already: doing it again counts again. */
    @Test
    fun aStepCanBeDoneAgainAfterBack() = walk(Look("back")) {
        start(null)
        for (again in listOf(TutorialStep.Heater, TutorialStep.HistoryTab, TutorialStep.BalloonOpen, TutorialStep.WorkflowsTab)) {
            nextUntil(again)
            act(again)
            waitForNextStep()
            assertEquals(again.nextIn(null), step)
            app.backStack.back()
            settle()
            assertShown(again)
            // A switch is still on: off and on again. A page is closed by the step itself
            if (again == TutorialStep.Heater) {
                act(again)
                waitForNextStep()
                assertShown(again)
            }
            act(again)
            waitForNextStep()
            assertEquals(again.nextIn(null), step, "done a second time")
        }
    }

    @Test
    fun backLeadsThroughTheWholeSection() = walk(Look("back")) {
        start(null)
        nextUntil(TutorialStep.Save)
        for (expected in generateSequence(TutorialStep.Save) { it.previousIn(null) }) {
            assertShown(expected)
            assertNotNull(target ?: Rect.Zero.takeIf { expected in listOf(TutorialStep.AddBalloon, TutorialStep.BalloonChange) }, "$expected")
            app.backStack.back()
            settle()
        }
        assertShown(TutorialStep.AddTarget)
    }

    /** The workflow is saved, the page goes away before the tour has moved on. */
    @Test
    fun turningRightAfterSavingDoesNotAskToSaveAgain() = walk(Look("saved")) {
        start(TutorialSection.Workflows)
        nextUntil(TutorialStep.Save)
        tapTarget()
        turn()
        waitForNextStep()
        assertShown(TutorialStep.StartOwn)
        assertNotNull(target, "the start button of the own workflow")
        assertEquals(DefaultWorkflows.all(s).size + 1, app.workflows.workflows.value.size)
    }

    @Test
    fun unitAndLanguageMayChangeInBetween() = walk(Look("changed")) {
        start(TutorialSection.Workflows)
        nextUntil(TutorialStep.SetTarget)
        assertTrue(shows("180"))
        look = look.copy(language = AppLanguage.German, fahrenheit = true)
        app.settings.update { it.copy(tempUnit = TempUnitSetting.Fahrenheit, language = AppLanguage.German) }
        settle()
        assertShown(TutorialStep.SetTarget)
        assertTrue(shows(withUnit(355, "°F")))
        act(TutorialStep.SetTarget)
        waitForNextStep()
        assertShown(TutorialStep.AddWait)
    }

    // --- Real devices ---

    @Test
    fun noFingerReachesARealDeviceInTheSearch() = walk(Look("fingers")) {
        start(null)
        nextUntil(TutorialStep.Connect)
        // Out of reach for a screen reader, but it is there
        val real = assertNotNull(onAllNodes(hasText("S&B VOLCANO A", substring = true), useUnmergedTree = true).fetchSemanticsNodes().single()).boundsInWindow
        touch(real.center)
        val demoRow = assertNotNull(target)
        onAllNodes(isRoot()).onFirst().performTouchInput {
            down(0, demoRow.center)
            down(1, real.center)
            advanceEventTime(100)
            up(1)
            advanceEventTime(1_000)
            up(0)
        }
        settle()
        assertEquals(emptyList(), realConnections)
    }

    @Test
    fun theKeyboardConnectsTheDemoDevice() = walk(Look("keys", size = PC, onPc = true)) {
        start(null)
        nextUntil(TutorialStep.Connect)
        repeat(3) { press(Key.Enter.takeIf { _ -> focused() == null } ?: Key.Tab) }
        repeat(12) {
            if (focused()?.path()?.none { node -> node.isCard } != true)
                press(Key.Tab)
        }
        press(Key.Enter)
        waitForNextStep()
        assertShown(TutorialStep.Dial)
        assertTrue(DemoBlePlatform.isDemo(demo.address))
    }

    /** Switched on with the keyboard, the heater button has the focus when the tour moves on: Enter must not use it again. */
    @Test
    fun theKeyboardLeavesTheElementOfTheLastStep() = walk(Look("keys", size = PC, onPc = true)) {
        start(null)
        nextUntil(TutorialStep.Heater)
        repeat(12) {
            if (focused()?.path()?.none { node -> node.isCard } != true)
                press(Key.Tab)
        }
        press(Key.Enter)
        waitForNextStep()
        assertShown(TutorialStep.Pump)
        assertTrue(demo.state.value.heaterOn)
        press(Key.Enter)
        settle()
        assertTrue(demo.state.value.heaterOn, "the heater behind the dimming took the key")
        assertShown(TutorialStep.Workflow)
    }

    /** A widget connects a real device during the tour: no step may switch it on. */
    @Test
    fun aRealDeviceConnectedFromOutsideIsOutOfReach() = walk(Look("outside")) {
        start(null)
        nextUntil(TutorialStep.Heater)
        assertNotNull(target)
        app.controller.connect(FoundDevice(DemoBlePlatform.VENTY_ADDRESS, "S&B VY1", -50, DeviceModel.Venty))
        settle()
        assertNotNull(target, "another demo device is harmless")
        app.controller.connect(REAL_VOLCANO)
        settle()
        realConnections.clear()
        assertEquals("R:1", app.controller.activeDevice.value?.address)
        assertNull(target)
        assertNothingBehind("a real device")
        next()
        assertShown(TutorialStep.Pump)
        assertNotNull(target)
        assertTrue(DemoBlePlatform.isDemo(demo.address), "the next step takes the demo device again")
    }

    /** "Next" would leave the real device for the demo device: a heater nobody would switch off must not stay behind. */
    @Test
    fun aHeatingRealDeviceIsNotLeft() = walk(Look("heating")) {
        start(null)
        nextUntil(TutorialStep.Heater)
        app.controller.connect(REAL_VOLCANO)
        settle()
        app.controller.setHeaterOn(true)
        settle()
        next()
        assertFalse(app.tour(), "the tour is over")
        assertNull(step)
        assertEquals(REAL_VOLCANO.address, app.controller.activeDevice.value?.address)
        assertTrue((real.getValue(REAL_VOLCANO.address) as SimulatedVolcano).heaterOn)
        // Its page is shown, and says why
        assertTrue(shows(s.message(AppMessage.TutorialEndedFor("Volcano Hybrid"))), "the reason")
        assertTrue(nodes(hasContentDescription(s.heaterName, substring = true)).isNotEmpty(), "the heater can be switched off here")
    }

    /** With something to clean up, the question comes first; whatever the answer, the device stays. */
    @Test
    fun aHeatingRealDeviceStaysAfterTheQuestionAboutThePractice() = walk(Look("heating")) {
        start(TutorialSection.Balloon)
        while (step != TutorialStep.BalloonChoose)
            if (checkNotNull(step).action == TutorialAction.None) next() else { act(checkNotNull(step)); waitForNextStep() }
        app.controller.connect(REAL_VOLCANO)
        settle()
        app.controller.setHeaterOn(true)
        settle()
        app.backStack.back()
        settle()
        assertTrue(shows(s.tutorialCleanupTitle))
        tap(s.tutorialCleanupRemove)
        settle()
        assertFalse(app.tour())
        assertEquals(REAL_VOLCANO.address, app.controller.activeDevice.value?.address)
        assertTrue((real.getValue(REAL_VOLCANO.address) as SimulatedVolcano).heaterOn)
    }

    /** The question about the practice is no way back into a tour that has ended. */
    @Test
    fun theQuestionAfterTheEndForARealDeviceCannotBeDismissed() = walk(Look("heating")) {
        start(TutorialSection.Workflows)
        nextUntil(TutorialStep.Save)
        act(TutorialStep.Save)
        waitForNextStep()
        app.controller.connect(REAL_VOLCANO)
        settle()
        app.controller.setHeaterOn(true)
        settle()
        next()
        assertTrue(shows(s.tutorialCleanupTitle))
        val built = app.workflows.workflows.value.size
        // Beside the question
        touch(Offset(5f, 5f))
        settle()
        assertFalse(shows(s.tutorialCleanupTitle), "dismissed")
        assertFalse(app.tour(), "the tour is over")
        assertEquals(built, app.workflows.workflows.value.size, "nothing is removed without an answer")
        assertEquals(REAL_VOLCANO.address, app.controller.activeDevice.value?.address)
    }

    @Test
    fun aWorkflowOnARealDeviceSwitchesOffWhenItIsLeft() = walk(Look("workflow")) {
        start(null)
        nextUntil(TutorialStep.Notification)
        app.controller.connect(REAL_VOLCANO)
        settle()
        app.controller.startWorkflow(Workflow(name = "Real", steps = listOf(WorkflowStep.SetTarget(200.0), WorkflowStep.Pump(600)), heaterOffAtEnd = true))
        settle()
        val volcano = real.getValue(REAL_VOLCANO.address) as SimulatedVolcano
        assertTrue(volcano.heaterOn)
        realConnections.clear()
        next()
        assertShown(TutorialStep.BalloonOpen)
        pass(10_000)
        assertTrue(DemoBlePlatform.isDemo(demo.address))
        assertFalse(volcano.heaterOn)
        assertFalse(volcano.pumpOn)
    }

    /** One that leaves the heater on is not left, and the balloon section does not end it either. */
    @Test
    fun aWorkflowThatLeavesTheHeaterOnRunsOn() = walk(Look("workflow")) {
        start(null)
        nextUntil(TutorialStep.Notification)
        app.controller.connect(REAL_VOLCANO)
        settle()
        app.controller.startWorkflow(Workflow(name = "Real", steps = listOf(WorkflowStep.SetTarget(200.0), WorkflowStep.Wait(600)), heaterOffAtEnd = false))
        settle()
        next()
        pass(10_000)
        assertFalse(app.tour(), "the tour is over")
        assertTrue(app.controller.workflowRunner.isRunning)
        assertEquals(REAL_VOLCANO.address, app.controller.activeDevice.value?.address)
    }

    /** The sheet with the settings stored in the device: a real one must not slip into it. */
    @Test
    fun theDeviceSheetClosesWithItsDevice() = walk(Look("sheet")) {
        start(TutorialSection.Settings)
        nextUntil(TutorialStep.DeviceSettingsOpen)
        act(TutorialStep.DeviceSettingsOpen)
        waitForNextStep()
        assertShown(TutorialStep.DeviceSettingsSheet)
        assertTrue(app.targets?.isSlotOpen(TutorialTargets.DEVICE_SHEET) == true)
        app.controller.connect(REAL_VOLCANO)
        settle()
        assertFalse(app.targets?.isSlotOpen(TutorialTargets.DEVICE_SHEET) == true)
        assertTrue(shows(title(TutorialStep.DeviceSettingsSheet, view())), "the card is on the page now")
        assertNothingBehind("a real device")
    }

    /** "Next" instead of "Save": what the user built goes into the list and is the practice workflow from there on. */
    @Test
    fun editsThatWereNotSavedGoOnAsTheOwnWorkflow() = walk(Look("not saved")) {
        start(TutorialSection.Workflows)
        nextUntil(TutorialStep.AddWait)
        act(TutorialStep.AddWait)
        waitForNextStep()
        nextUntil(TutorialStep.StartOwn)
        assertShown(TutorialStep.StartOwn)
        val own = app.workflows.workflows.value.single { it.id == app.settings.settings.value.tutorial.workflowId }
        assertTrue(own.steps.any { it is WorkflowStep.Wait })
        assertNotNull(target, "the start button of the own workflow")
        act(TutorialStep.StartOwn)
        waitForNextStep()
        assertShown(TutorialStep.RunOwn)
        assertEquals(own.id, (app.controller.workflowRunner.state.value as? RunState.Running)?.workflow?.id)
        next()
        if (step == TutorialStep.Done)
            next()
        tap(s.tutorialCleanupRemove)
        settle()
        assertEquals(DefaultWorkflows.all(s).size, app.workflows.workflows.value.size)
    }

    /** Saved, back before the tour moves on, built once more: the first one must not stay as if the user had made it. */
    @Test
    fun aWorkflowBuiltTwiceIsThereOnce() = walk(Look("twice")) {
        for (bySave in listOf(true, false)) {
            start(TutorialSection.Workflows)
            nextUntil(TutorialStep.Save)
            tapTarget()
            val first = assertNotNull(app.settings.settings.value.tutorial.workflowId)
            while (step != TutorialStep.AddWait) {
                app.backStack.back()
                settle()
            }
            act(TutorialStep.AddWait)
            waitForNextStep()
            nextUntil(TutorialStep.Save)
            if (bySave) act(TutorialStep.Save) else next()
            waitForNextStep()
            assertShown(TutorialStep.StartOwn)
            assertEquals(DefaultWorkflows.all(s).size + 1, app.workflows.workflows.value.size, "saved: $bySave")
            assertTrue(app.settings.settings.value.tutorial.workflowId != first)
            nextUntil(TutorialStep.Done)
            next()
            tap(s.tutorialCleanupRemove)
            settle()
            assertEquals(DefaultWorkflows.all(s).size, app.workflows.workflows.value.size, "saved: $bySave")
        }
    }
}
