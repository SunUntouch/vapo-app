package sunny.app.sb.vapo.app

import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.history.SessionRecorder
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.workflow.TimedTarget
import sunny.app.sb.vapo.workflow.WorkflowStep

/** The guided tour (#18): step order, when an action counts as done, and what the tour leaves behind. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TutorialTest {

    private val noHardware = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
        }
        override fun connectionTo(address: String): BleConnection = error("no hardware")
    }

    @Test
    fun stepsRunInOrderAndBackNeverCrossesTheConnection() {
        assertEquals(TutorialStep.Welcome, TutorialStep.entries.first())
        assertEquals(TutorialStep.Done, TutorialStep.entries.last())
        assertNull(TutorialStep.Done.nextIn(null))
        assertEquals(TutorialStep.Dial, TutorialStep.Connect.nextIn(null))
        assertEquals(1, TutorialStep.Welcome.number)
        assertEquals(TutorialSection.Basics.steps.size, TutorialStep.Notification.number)
        // No way back before the first step, nor from the dial back to connecting (that would disconnect again)
        assertNull(TutorialStep.Welcome.previousIn(null))
        assertNull(TutorialStep.Dial.previousIn(null))
        assertEquals(TutorialStep.Dial, TutorialStep.Target.previousIn(null))
        assertEquals(TutorialStep.Welcome, TutorialStep.Connect.previousIn(null))
        // Every step with an action points at an element (the hole lets the touch through)
        val view = TutorialView(ownWorkflowId = "w1")
        TutorialStep.entries.filter { it.actionFor(view) != TutorialAction.None }
            .forEach { assertTrue(it.targetFor(view) != null, "$it has no target") }
    }

    @Test
    fun sectionsAreContiguousAndDoneClosesEveryOne() {
        // Each section is one block of steps, in the order of the sections; only Done has none
        val order = TutorialStep.entries.mapNotNull { it.section }
        assertEquals(TutorialSection.entries, order.distinct())
        assertEquals(order, order.sortedBy { it.ordinal })
        assertNull(TutorialStep.Done.section)
        assertEquals(TutorialStep.Welcome, TutorialStep.startOf(null))
        assertEquals(TutorialStep.BalloonOpen, TutorialStep.startOf(TutorialSection.Balloon))
        // The whole tour runs from section to section
        assertEquals(TutorialStep.BalloonOpen, TutorialStep.Notification.nextIn(null))
        assertEquals(TutorialStep.WorkflowsTab, TutorialStep.BalloonChoose.nextIn(null))
        assertEquals(TutorialStep.Done, TutorialStep.RunOwn.nextIn(null))
        // A single section ends with Done, and "back" does not leave it
        assertEquals(TutorialStep.Done, TutorialStep.BalloonChoose.nextIn(TutorialSection.Balloon))
        assertEquals(TutorialStep.Done, TutorialStep.Notification.nextIn(TutorialSection.Basics))
        assertNull(TutorialStep.BalloonOpen.previousIn(TutorialSection.Balloon))
        assertEquals(TutorialStep.Notification, TutorialStep.BalloonOpen.previousIn(null))
        assertEquals(TutorialStep.BalloonChoose, TutorialStep.Done.previousIn(TutorialSection.Balloon))
        assertEquals(TutorialStep.RunOwn, TutorialStep.Done.previousIn(null))
    }

    @Test
    fun skipSectionOnlyOnAFirstStep() {
        assertEquals(TutorialStep.BalloonOpen, TutorialStep.Welcome.skipSectionIn(null))
        assertEquals(TutorialStep.WorkflowsTab, TutorialStep.BalloonOpen.skipSectionIn(null))
        assertEquals(TutorialStep.Done, TutorialStep.WorkflowsTab.skipSectionIn(null))
        // Running alone, the next section is not part of the tour
        assertEquals(TutorialStep.Done, TutorialStep.BalloonOpen.skipSectionIn(TutorialSection.Balloon))
        assertNull(TutorialStep.Connect.skipSectionIn(null))
        assertNull(TutorialStep.BalloonMeasure.skipSectionIn(null))
        assertNull(TutorialStep.Done.skipSectionIn(null))
        // The counter counts within the section
        assertEquals(1, TutorialStep.WorkflowsTab.number)
        assertEquals(TutorialSection.Workflows.steps.size, TutorialStep.RunOwn.number)
        assertEquals(TutorialSection.Workflows.steps.size, TutorialStep.RunOwn.sectionSize)
        assertEquals(0, TutorialStep.Done.number)
    }

    @Test
    fun theBarLayoutAsksForTheTemperatureOnTheBar() {
        val bar = TutorialView(bar = true)
        val dial = TutorialView(bar = false)
        // The bar (large font) is dragged like the dial (inbox/vapo-app#121): the step marks it and waits for a new target
        assertEquals(TutorialTargets.BAR, TutorialStep.Dial.targetFor(bar))
        assertEquals(TutorialAction.ChangeTarget, TutorialStep.Dial.actionFor(bar))
        assertEquals(TutorialTargets.DIAL, TutorialStep.Dial.targetFor(dial))
        assertEquals(TutorialAction.ChangeTarget, TutorialStep.Dial.actionFor(dial))
        // The switches stay what they are
        assertEquals(TutorialAction.HeaterOn, TutorialStep.Heater.actionFor(bar))
        assertEquals(TutorialTargets.HEATER, TutorialStep.Heater.targetFor(bar))
    }

    @Test
    fun withoutBalloonOrOwnWorkflowTheseStepsOnlyExplain() {
        val none = TutorialView(balloonReady = false)
        assertEquals(TutorialAction.None, TutorialStep.AddBalloon.actionFor(none))
        assertEquals(TutorialAction.None, TutorialStep.BalloonChange.actionFor(none))
        assertEquals(TutorialAction.None, TutorialStep.BalloonChoose.actionFor(none))
        assertEquals(TutorialAction.AddBalloon, TutorialStep.AddBalloon.actionFor(TutorialView()))
        // The start step points at the start button of exactly the workflow the tour saved
        assertEquals(TutorialAction.None, TutorialStep.StartOwn.actionFor(TutorialView()))
        assertNull(TutorialStep.StartOwn.targetFor(TutorialView()))
        assertEquals(TutorialTargets.workflowRun("w1"), TutorialStep.StartOwn.targetFor(TutorialView(ownWorkflowId = "w1")))
    }

    @Test
    fun everyStepHasTextsInBothLanguages() {
        val views = listOf(false, true).flatMap { bar ->
            listOf(
                TutorialView(bar = bar),
                TutorialView(bar = bar, balloonReady = false),
                TutorialView(bar = bar, ownWorkflowId = "w1"),
                TutorialView(bar = bar, ownWorkflowId = "w1", unit = TempUnit.Fahrenheit),
                TutorialView(bar = bar, runs = false),
            )
        }
        for (s in listOf(sunny.app.sb.vapo.i18n.En, sunny.app.sb.vapo.i18n.De))
        {
            for (step in TutorialStep.entries)
                for (view in views)
                {
                    assertTrue(s.tutorialTitle(step, view).isNotBlank())
                    assertTrue(s.tutorialText(step, view).isNotBlank())
                    // An action line exactly where the step waits for one
                    assertEquals(step.actionFor(view) != TutorialAction.None, s.tutorialAction(step, view) != null, "$step $view")
                }
            for (section in TutorialSection.entries)
            {
                assertTrue(s.tutorialSectionName(section).isNotBlank())
                assertTrue(s.tutorialSectionSummary(section).isNotBlank())
            }
            assertTrue(s.tutorialCounter(TutorialSection.Workflows, 3, 12).contains("3"))
        }
    }

    @Test
    fun theSettingsSectionOnlyRunsOnItsOwn() {
        // The whole tour leaves it out (#59), so nothing of it is reached from the other sections
        assertEquals(listOf(TutorialSection.Basics, TutorialSection.Balloon, TutorialSection.Workflows), TutorialSection.runOf(null))
        assertEquals(listOf(TutorialSection.Settings), TutorialSection.runOf(TutorialSection.Settings))
        assertEquals(TutorialStep.Done, TutorialStep.RunOwn.nextIn(null))
        assertEquals(TutorialStep.Done, TutorialStep.WorkflowsTab.skipSectionIn(null))
        assertEquals(TutorialStep.RunOwn, TutorialStep.Done.previousIn(null))
        // Running alone: from ⚙ to the device sheet, then Done; "back" stays inside
        val only = TutorialSection.Settings
        assertEquals(TutorialStep.SettingsOpen, TutorialStep.startOf(only))
        assertEquals(TutorialStep.SettingsSearch, TutorialStep.SettingsOpen.nextIn(only))
        assertEquals(TutorialStep.Done, TutorialStep.DeviceSettingsSheet.nextIn(only))
        assertEquals(TutorialStep.DeviceSettingsSheet, TutorialStep.Done.previousIn(only))
        assertNull(TutorialStep.SettingsOpen.previousIn(only))
        assertEquals(TutorialStep.Done, TutorialStep.SettingsOpen.skipSectionIn(only))
        assertEquals(TutorialStep.SafetyOpen, TutorialStep.SafetyPage.previousIn(only))
        // Each page step comes right after the step that opens its page
        TutorialStep.entries.filter { it.action.opens != null }.forEach { open ->
            assertEquals(open.action.opens, open.nextIn(only)?.screen, "$open")
        }
        // The device sheet step shows its card inside the sheet
        assertEquals(TutorialTargets.DEVICE_SHEET, TutorialStep.DeviceSettingsSheet.slot)
    }

    @Test
    fun openingASettingsPageCountsAlsoAfterBack() {
        val main = TutorialObservation(demoConnected = true, settingsPage = TutorialScreen.Settings)
        val safety = main.copy(settingsPage = TutorialScreen.SettingsSafety)
        assertTrue(TutorialAction.OpenSafety.doneSince(main, safety))
        assertFalse(TutorialAction.OpenSafety.doneSince(safety, safety))
        assertFalse(TutorialAction.OpenReminders.doneSince(main, safety))
        assertTrue(TutorialAction.OpenSettings.doneSince(TutorialObservation(demoConnected = true), main))
        // "Back" from the safety page: the step begins while the page is still shown; once its own
        // navigation closed it, that is the new baseline, and opening it again counts
        val baseline = TutorialAction.OpenSafety.baseline(safety, main)
        assertEquals(main, baseline)
        assertTrue(TutorialAction.OpenSafety.doneSince(baseline, safety))
        // While the page stays shown the entry stays the baseline: no jump ahead
        assertEquals(safety, TutorialAction.OpenSafety.baseline(safety, safety))
        // The device sheet the same way
        val sheet = TutorialObservation(demoConnected = true, deviceSheetOpen = true)
        val closed = sheet.copy(deviceSheetOpen = false)
        assertTrue(TutorialAction.OpenDeviceSettings.doneSince(closed, sheet))
        assertFalse(TutorialAction.OpenDeviceSettings.doneSince(sheet, sheet))
        assertEquals(closed, TutorialAction.OpenDeviceSettings.baseline(sheet, closed))
    }

    @Test
    fun storedStepsAreReadByName() {
        assertEquals(TutorialStep.Pump, TutorialStep.fromName("Pump"))
        assertNull(TutorialStep.fromName(null))
        // A step from a later app version is no crash, just no tour
        assertNull(TutorialStep.fromName("Telepathy"))
    }

    @Test
    fun anActionCountsOnlyWhenItHappensDuringTheStep() {
        val off = TutorialObservation(demoConnected = true, target = 185.0)
        val on = off.copy(heaterOn = true)
        assertTrue(TutorialAction.HeaterOn.doneSince(off, on))
        // Already on when the step began (e.g. after "back"): no jump ahead
        assertFalse(TutorialAction.HeaterOn.doneSince(on, on))
        // Switched off again: not what the step asks for
        assertFalse(TutorialAction.HeaterOn.doneSince(on, off))
        // Explaining steps never move on by themselves
        assertFalse(TutorialAction.None.doneSince(off, on))
        assertTrue(TutorialAction.OpenHistory.doneSince(off, off.copy(historyOpen = true)))
        assertTrue(TutorialAction.StartWorkflow.doneSince(off, off.copy(workflowRunning = true)))
        assertTrue(TutorialAction.ConnectDemo.doneSince(TutorialObservation(), off))
    }

    @Test
    fun theFirstReportedTargetIsNoChangeByTheUser() {
        val connecting = TutorialObservation(demoConnected = true, target = null)
        val read = connecting.copy(target = 185.0)
        // The device reports its target a moment after the step began: that becomes the baseline
        val baseline = TutorialAction.ChangeTarget.baseline(connecting, read)
        assertEquals(read, baseline)
        assertFalse(TutorialAction.ChangeTarget.doneSince(baseline, read))
        assertTrue(TutorialAction.ChangeTarget.doneSince(baseline, read.copy(target = 190.0)))
        // Other actions keep their baseline
        assertEquals(connecting, TutorialAction.HeaterOn.baseline(connecting, read))
    }

    @Test
    fun balloonStepsSeeTheSheetANewBalloonAndTheChoice() {
        val before = TutorialObservation(balloonIds = setOf("old"))
        assertTrue(TutorialAction.OpenBalloons.doneSince(before, before.copy(balloonSheetOpen = true)))
        // Only a balloon that was not there when the step began counts
        val measured = before.copy(balloonIds = setOf("old", "new"))
        assertTrue(TutorialAction.MeasureBalloon.doneSince(before, measured))
        assertFalse(TutorialAction.MeasureBalloon.doneSince(measured, measured))
        assertFalse(TutorialAction.MeasureBalloon.doneSince(measured, before))
        // Choosing a balloon counts, "no limit" does not
        assertTrue(TutorialAction.ChooseBalloon.doneSince(before, before.copy(manualBalloonId = "new")))
        assertFalse(TutorialAction.ChooseBalloon.doneSince(before.copy(manualBalloonId = "new"), before))
    }

    @Test
    fun editorStepsSeeAddedAndSetSteps() {
        val empty = TutorialObservation(editorNew = true, editorSteps = emptyList())
        assertTrue(TutorialAction.NewWorkflow.doneSince(TutorialObservation(), empty))
        // A new temperature step starts at 170 °C and already waits until reached
        val added = empty.copy(editorSteps = listOf(WorkflowStep.SetTarget(170.0)))
        assertTrue(TutorialAction.AddTarget.doneSince(empty, added))
        // 180 °C alone is not enough: the step has to wait until it is reached
        val set = added.copy(editorSteps = listOf(WorkflowStep.SetTarget(180.0, waitUntilReached = false)))
        assertFalse(TutorialAction.SetTarget.doneSince(added, set))
        val waiting = added.copy(editorSteps = listOf(WorkflowStep.SetTarget(180.0, waitUntilReached = true)))
        assertTrue(TutorialAction.SetTarget.doneSince(added, waiting))
        // In °F the steps land near it (356 °F ≈ 180 °C)
        val fahrenheit = added.copy(editorSteps = listOf(WorkflowStep.SetTarget(179.4, waitUntilReached = true)))
        assertTrue(TutorialAction.SetTarget.doneSince(added, fahrenheit))

        val withWait = waiting.copy(editorSteps = waiting.editorSteps!! + WorkflowStep.Wait(60))
        assertTrue(TutorialAction.AddWait.doneSince(waiting, withWait))
        assertFalse(TutorialAction.SetWait.doneSince(withWait, withWait))
        val shortWait = waiting.copy(editorSteps = waiting.editorSteps + WorkflowStep.Wait(5))
        assertTrue(TutorialAction.SetWait.doneSince(withWait, shortWait))

        val balloon = WorkflowStep.FillBalloon("b1", "Bag", 9_500)
        val withBalloon = shortWait.copy(editorSteps = shortWait.editorSteps!! + balloon)
        assertTrue(TutorialAction.AddBalloon.doneSince(shortWait, withBalloon))
        // The change lands at the middle with the target before (180), the user raises it to 200
        val change180 = shortWait.copy(editorSteps = shortWait.editorSteps + balloon.copy(during = listOf(TimedTarget(4, 180.0))))
        assertFalse(TutorialAction.BalloonChange.doneSince(withBalloon, change180))
        val change200 = shortWait.copy(editorSteps = shortWait.editorSteps + balloon.copy(during = listOf(TimedTarget(4, 200.0))))
        assertTrue(TutorialAction.BalloonChange.doneSince(change180, change200))

        val withTap = change200.copy(editorSteps = change200.editorSteps!! + WorkflowStep.WaitForTap("Change"))
        assertTrue(TutorialAction.AddWaitTap.doneSince(change200, withTap))
        // No editor open: nothing counts
        assertFalse(TutorialAction.AddTarget.doneSince(TutorialObservation(), TutorialObservation()))
    }

    /** The presses the texts name lead from a new step to a temperature that counts (inbox/vapo-app#149: never in °F). */
    @Test
    fun theNamedPressesReachTheExampleTemperatures() {
        fun pressed(fromC: Double, unit: TempUnit, fives: Int, ones: Int) = unit.toC(unit.fromC(fromC).roundToInt() + 5.0 * fives + ones)
        for ((unit, first, second) in listOf(
            Triple(TempUnit.Celsius, 2 to 0, 4 to 0),
            Triple(TempUnit.Fahrenheit, 3 to 2, 7 to 0),
        ))
        {
            val entry = TutorialObservation(editorNew = true, editorSteps = listOf(WorkflowStep.SetTarget(170.0)))
            val target = pressed(170.0, unit, first.first, first.second)
            val set = entry.copy(editorSteps = listOf(WorkflowStep.SetTarget(target)))
            assertTrue(TutorialAction.SetTarget.doneSince(entry, set), "$unit $target")
            assertEquals(ExampleTemps.of(unit).target, unit.fromC(target).roundToInt())

            val balloon = WorkflowStep.FillBalloon("b1", "Test", 30_000)
            val change = pressed(target, unit, second.first, second.second)
            val filled = entry.copy(editorSteps = listOf(balloon))
            val changed = entry.copy(editorSteps = listOf(balloon.copy(during = listOf(TimedTarget(15, change)))))
            assertTrue(TutorialAction.BalloonChange.doneSince(filled, changed), "$unit $change")
            assertEquals(ExampleTemps.of(unit).change, unit.fromC(change).roundToInt())
        }
    }

    /** "Back" onto a step whose state is still there: undone and done again, it counts (inbox/vapo-app#149). */
    @Test
    fun aStepThatWasUndoneCanBeDoneAgain() {
        val off = TutorialObservation(demoConnected = true)
        val target = WorkflowStep.SetTarget(170.0)
        val changes = listOf(
            Triple(TutorialAction.HeaterOn, off.copy(heaterOn = true), off),
            Triple(TutorialAction.PumpOn, off.copy(pumpOn = true), off),
            Triple(TutorialAction.OpenHistory, off.copy(historyOpen = true), off),
            Triple(TutorialAction.OpenBalloons, off.copy(balloonSheetOpen = true), off),
            Triple(TutorialAction.NewWorkflow, off.copy(editorNew = true), off),
            Triple(TutorialAction.AddTarget, off.copy(editorSteps = listOf(target)), off.copy(editorSteps = emptyList())),
            Triple(TutorialAction.SetTarget, off.copy(editorSteps = listOf(target.copy(celsius = 180.0))), off.copy(editorSteps = listOf(target))),
            Triple(TutorialAction.ChooseBalloon, off.copy(manualBalloonId = "b1"), off),
        )
        for ((action, done, undone) in changes)
        {
            // Still there from before: the step does not skip itself
            val entry = action.baseline(done, done)
            assertFalse(action.doneSince(entry, done), "$action")
            val again = action.baseline(entry, undone)
            assertFalse(action.doneSince(again, undone), "$action")
            assertTrue(action.doneSince(action.baseline(again, done), done), "$action")
        }
    }

    @Test
    fun anOwnWorkflowThatDoesNotRunIsOnlyExplained() {
        assertEquals(TutorialAction.None, TutorialStep.RunOwn.actionFor(TutorialView(runs = false)))
        assertEquals(TutorialAction.RunOwnEnds, TutorialStep.RunOwn.actionFor(TutorialView()))
    }

    /** What a skipped editor step leaves missing: the example as it is before each step (inbox/vapo-app#149). */
    @Test
    fun everyEditorStepFindsTheStepsBeforeIt() {
        val balloon = BalloonProfile("b1", "Test", measurementsMs = listOf(30_000L), stopPercent = 100)
        for (unit in TempUnit.entries)
        {
            fun before(step: TutorialStep) = step.exampleBefore(unit, balloon, "tap")
            assertTrue(before(TutorialStep.NewWorkflow).isEmpty())
            assertTrue(before(TutorialStep.AddTarget).isEmpty())
            assertTrue(before(TutorialStep.StartOwn).isEmpty())
            // Each step's own action is still open, and what is there stands in the order the tour asks for it
            val editor = TutorialStep.entries.filter { it.screen == TutorialScreen.Editor }
            for (step in editor)
            {
                val now = TutorialObservation(editorNew = true, editorSteps = before(step))
                assertFalse(step.action.doneSince(TutorialObservation(editorNew = true, editorSteps = emptyList()), now), "$unit $step")
            }
            // The steps that set something find it, the others do not
            for (step in listOf(TutorialStep.SetTarget, TutorialStep.SetWait, TutorialStep.BalloonChange))
                assertEquals(before(step).lastIndex, step.editedIn(before(step)), "$step")
            assertNull(TutorialStep.AddWait.editedIn(before(TutorialStep.AddWait)))
            val whole = before(TutorialStep.Save)
            assertEquals(listOf("SetTarget", "Wait", "FillBalloon", "WaitForTap"), whole.map { it::class.simpleName })
            assertEquals(ExampleTemps.of(unit).targetC, (whole[0] as WorkflowStep.SetTarget).celsius)
            assertEquals(listOf(TimedTarget(15, ExampleTemps.of(unit).changeC)), (whole[2] as WorkflowStep.FillBalloon).during)
        }
        // Without a measured balloon the example has none
        assertTrue(TutorialStep.Save.exampleBefore(TempUnit.Celsius, null, "tap").none { it is WorkflowStep.FillBalloon })
    }

    @Test
    fun saveStartAndEndOfTheOwnWorkflow() {
        val idle = TutorialObservation()
        assertTrue(TutorialAction.SaveWorkflow.doneSince(idle, idle.copy(savedWorkflowId = "w1")))
        // A save from an earlier tour step is no new save
        assertFalse(TutorialAction.SaveWorkflow.doneSince(idle.copy(savedWorkflowId = "w1"), idle.copy(savedWorkflowId = "w1")))

        val own = idle.copy(ownWorkflowId = "w1")
        // Another workflow (e.g. the one from the basics) does not count
        assertFalse(TutorialAction.StartOwn.doneSince(own, own.copy(runningWorkflowId = "other")))
        val running = own.copy(runningWorkflowId = "w1")
        assertTrue(TutorialAction.StartOwn.doneSince(own.copy(runningWorkflowId = "other"), running))
        // The run step moves on once the run is over (finished or cancelled)
        assertTrue(TutorialAction.RunOwnEnds.doneSince(running, own))
        assertFalse(TutorialAction.RunOwnEnds.doneSince(running, running))
        assertFalse(TutorialAction.RunOwnEnds.doneSince(own, own))
    }

    @Test
    fun theTourRemembersWhatItCreated() {
        val entry = TutorialObservation(balloonIds = setOf("old"))
        val now = entry.copy(balloonIds = setOf("old", "new"), savedWorkflowId = "w1")
        val start = TutorialSettings(step = TutorialStep.BalloonMeasure.name)
        assertFalse(start.createdSomething)
        val measured = start.withCreated(TutorialStep.BalloonMeasure, entry, now)
        assertEquals(listOf("new"), measured.balloonIds)
        assertTrue(measured.createdSomething)
        // Other steps add nothing; the save step keeps the saved workflow
        assertEquals(measured, measured.withCreated(TutorialStep.BalloonMargin, entry, now))
        assertEquals("w1", measured.withCreated(TutorialStep.Save, entry, now).workflowId)
    }

    @Test
    fun endingTheTourSwitchesTheDemoOffAndRestoresTheRealDevice() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { false }, backgroundScope, clock = { testScheduler.currentTime })
        c.setTutorialActive(true)
        // The tour connects the demo Volcano itself, also while the demo devices are switched off
        c.connectTutorialDevice()
        advanceTimeBy(3_000)
        val demo = c.activeDevice.value!!
        assertEquals(DemoBlePlatform.VOLCANO_ADDRESS, demo.address)
        assertEquals(ConnectionState.Connected, demo.connectionState.value)
        c.toggleHeater()
        c.setPumpManual(true)
        advanceTimeBy(2_000)
        assertTrue(demo.state.value.heaterOn && demo.state.value.pumpOn)

        // "Return" to the demo Venty, standing in for a real device that was connected before
        c.endTutorial(FoundDevice(DemoBlePlatform.VENTY_ADDRESS, DemoBlePlatform.VENTY_NAME, -60, sunny.app.sb.vapo.device.DeviceModel.Venty))
        advanceTimeBy(3_000)
        assertFalse(c.tutorialActive.value)
        assertEquals(DemoBlePlatform.VENTY_ADDRESS, c.activeDevice.value?.address)

        // The simulation keeps its state like a real device: connected again, the Volcano is off
        c.connectTutorialDevice()
        advanceTimeBy(3_000)
        val again = c.activeDevice.value!!
        assertFalse(again.state.value.heaterOn, "heater left on")
        assertFalse(again.state.value.pumpOn, "pump left on")
    }

    @Test
    fun theDemoDevicesLeaveTheSearchWithTheTour() = runTest {
        var tour = false
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { tour }, backgroundScope, clock = { testScheduler.currentTime })
        tour = true
        c.setTutorialActive(true)
        c.startScan()
        advanceTimeBy(1_000)
        assertEquals(2, c.foundDevices.value.size)
        // The scan screen searches on while the tour ends: the demo devices must not stay listed
        tour = false
        c.endTutorial(null)
        advanceTimeBy(1_000)
        assertTrue(c.foundDevices.value.isEmpty(), "still listed: ${c.foundDevices.value}")
        assertTrue(c.scanning.value)
    }

    @Test
    fun theTourSessionIsNotRecorded() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        val repo = SessionRepository(InMemoryTextStore(), backgroundScope)
        val recorder = SessionRecorder(c, repo, backgroundScope, label = { "Demo" }, clock = { currentTime }, elapsed = { currentTime })
        recorder.start()
        c.setTutorialActive(true)
        c.connectTutorialDevice()
        advanceTimeBy(3_000)
        c.toggleHeater()
        advanceTimeBy(60_000)
        assertNull(recorder.live.value)
        c.endTutorial(null)
        advanceTimeBy(5_000)
        assertTrue(repo.summaries.value.isEmpty(), "tour session was stored")
    }

    @Test
    fun onlyAFreshInstallationOffersTheTour() = runTest {
        val fresh = SettingsRepository(InMemoryTextStore(), backgroundScope)
        fresh.load()
        assertTrue(fresh.settings.value.tutorial.offerPending)

        // Settings written by an older version (no tutorial field): no offer after the update
        val store = InMemoryTextStore()
        store.write(SettingsRepository.FILE, """{"demoDevices":true}""")
        val updated = SettingsRepository(store, backgroundScope)
        updated.load()
        assertFalse(updated.settings.value.tutorial.offerPending)
        assertTrue(updated.settings.value.demoDevices)
    }

    @Test
    fun aBackupDoesNotCarryTheTourState() = runTest {
        val current = AppSettings(tutorial = TutorialSettings(step = TutorialStep.Pump.name))
        val backup = Backup.create(0, AppSettings(tutorial = TutorialSettings(offerPending = true)), emptyList(), null)
        assertEquals(current.tutorial, backup.restoredOver(current).tutorial)
    }
}
