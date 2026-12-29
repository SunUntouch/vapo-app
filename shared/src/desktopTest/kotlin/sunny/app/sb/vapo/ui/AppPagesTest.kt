package sunny.app.sb.vapo.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.TutorialStep
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.offerImport
import sunny.app.sb.vapo.app.setTutorialActive
import sunny.app.sb.vapo.app.togglePump
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.ControlTab
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.settings.MaintenanceTask
import sunny.app.sb.vapo.settings.MaintenanceUnit
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.workflow.RunFailure
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.util.currentTimeMillis
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowExchange
import sunny.app.sb.vapo.workflow.WorkflowRepository
import sunny.app.sb.vapo.workflow.WorkflowStep
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The whole app on the demo Volcano: what the user typed, measured or opened survives turning the phone, and "back" always
 * does something (inbox/vapo-app#145).
 */
@OptIn(ExperimentalTestApi::class)
class AppPagesTest {
    private val noHardware = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
        }
        override fun connectionTo(address: String): BleConnection = error("no hardware")
    }

    /** The app side runs on its own virtual clock, see [pass]. */
    private val scheduler = TestCoroutineScheduler()
    private val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
    private val controller = VapoController(DemoBlePlatform(noHardware, scope) { true }, scope, clock = { scheduler.currentTime })
    private val store = InMemoryTextStore()
    private val settings = SettingsRepository(store, scope)
    private val sessions = SessionRepository(store, scope)
    /** How far the time of day of the repository differs from the real one. */
    private var wallError = 0L
    private val workflows = WorkflowRepository(store, scope, defaults = { emptyList() }, clock = { currentTimeMillis() + wallError })

    /** What `rememberSaveable` works with; replaced by [turn]. */
    private var registry by mutableStateOf<SaveableStateRegistry?>(SaveableStateRegistry(null) { true })
    private var size by mutableStateOf(PORTRAIT)
    private val backStack = BackStack()
    private val screen = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this)
    }

    private val device get() = assertNotNull(controller.activeDevice.value)
    private val balloons get() = settings.settings.value.balloons

    @AfterTest
    fun stop() = scope.cancel()

    /** Opens the app with [stored] workflows, connected to the demo Volcano. */
    private fun app(
        vararg stored: Workflow,
        configure: (AppSettings) -> AppSettings = { it },
        test: SkikoComposeUiTest.() -> Unit,
    ) {
        scope.launch {
            settings.load()
            workflows.load()
            stored.forEach(workflows::save)
            settings.update { configure(it.copy(language = AppLanguage.English, tutorial = it.tutorial.copy(offerPending = false))) }
        }
        scheduler.runCurrent()
        controller.connect(demoVolcano)
        scheduler.advanceTimeBy(CONNECT_MS)
        screen.lifecycle.currentState = Lifecycle.State.RESUMED
        runSkikoComposeUiTest(Size(1_000f, 1_000f), Density(1f)) {
            setContent {
                registry?.let {
                    CompositionLocalProvider(
                        LocalSaveableStateRegistry provides it,
                        LocalLifecycleOwner provides screen,
                        LocalWindowInfo provides object : WindowInfo {
                            override val isWindowFocused = true
                            override val containerSize = size
                        },
                    ) {
                        VapoApp(controller, workflows, settings, sessions = sessions, backHandler = { enabled, onBack -> backStack.Handler(enabled, onBack) })
                    }
                }
            }
            pass(0)
            test()
        }
    }

    /** [ms] of app time pass, then the pages show it. */
    private fun SkikoComposeUiTest.pass(ms: Long) {
        waitForIdle()
        scheduler.advanceTimeBy(ms)
        scheduler.runCurrent()
        waitForIdle()
    }

    /** Turns the phone: the pages are built anew for the other format, from what `rememberSaveable` kept. */
    private fun SkikoComposeUiTest.turn() = rebuild(checkNotNull(registry).performSave())

    private fun SkikoComposeUiTest.rebuild(saved: Map<String, List<Any?>>?) {
        registry = null
        waitForIdle()
        size = if (size == PORTRAIT) LANDSCAPE else PORTRAIT
        registry = SaveableStateRegistry(saved) { true }
        pass(0)
    }

    private fun SkikoComposeUiTest.shows(text: String) = onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun SkikoComposeUiTest.tap(text: String, scroll: Boolean = false) {
        val node = onAllNodes(hasText(text) and hasClickAction()).onFirst()
        if (scroll)
            node.performScrollTo()
        node.performClick()
        pass(0)
    }

    private fun SkikoComposeUiTest.tapIcon(description: String) {
        onAllNodes(hasContentDescription(description) and hasClickAction()).onFirst().performClick()
        pass(0)
    }

    /** System back; false = the app closes. */
    private fun SkikoComposeUiTest.back(): Boolean = runOnIdle { backStack.back() }.also { pass(0) }

    // --- Balloons ---

    @Test
    fun aMeasurementGoesOnWhileThePhoneIsTurned() = app(configure = { it.copy(balloons = listOf(BalloonProfile("b", "Large", listOf(20_000)))) }) {
        tap(En.balloonManage, scroll = true)
        tap(En.balloonMeasureAgain, scroll = true)
        pass(5_000)
        turn()
        assertTrue(device.state.value.pumpOn)
        assertTrue(shows(En.balloonFull), "the pump runs, but nobody can stop it")
        pass(5_000)
        turn()
        tap(En.balloonFull)
        pass(2_000)
        assertFalse(device.state.value.pumpOn)
        val measured = balloons.single()
        assertEquals("b" to 2, measured.id to measured.measurementsMs.size, "$balloons")
        assertTrue(measured.measurementsMs.last() in 10_000..11_000, "$measured")
    }

    @Test
    fun theTimeOfANewBalloonWaitsForItsName() = app {
        tap(En.balloonManage, scroll = true)
        tap(En.balloonMeasureNew, scroll = true)
        pass(7_000)
        tap(En.balloonFull)
        onNode(hasSetTextAction()).performTextReplacement("Party")
        turn()
        assertTrue(shows(En.balloonName))
        tap(En.save)
        val measured = balloons.single()
        assertEquals("Party", measured.name)
        assertTrue(measured.fillMs in 7_000..7_500, "$measured")
    }

    /** The page knows nothing from before (the app was swiped away), but the pump still runs. */
    @Test
    fun aRunningMeasurementShowsItselfOnANewPage() = app {
        controller.startBalloonMeasure()
        pass(3_000)
        rebuild(null)
        assertTrue(device.state.value.pumpOn)
        assertTrue(shows(En.balloonFull))
        tap(En.cancel)
        pass(2_000)
        assertFalse(device.state.value.pumpOn)
        assertNull(controller.balloonMeasureMs.value)
        assertEquals(emptyList(), balloons)
    }

    /** The pump goes off without the sheet (notification, widget, device): the time ends there, not at the tap on "full". */
    @Test
    fun aMeasurementCountsOnlyWhileThePumpRuns() = app {
        tap(En.balloonManage, scroll = true)
        tap(En.balloonMeasureNew, scroll = true)
        pass(8_000)
        assertTrue(shows(En.balloonMeasuring))
        controller.togglePump()
        pass(20_000)
        assertFalse(device.state.value.pumpOn)
        assertTrue(shows(En.balloonMeasureStands))
        tap(En.balloonFull)
        tap(En.save)
        val measured = balloons.single()
        assertTrue(measured.fillMs in 8_000..8_500, "$measured")
    }

    @Test
    fun aMeasurementStaysInFrontWhenAnotherPageOpens() = app {
        tap(En.balloonManage, scroll = true)
        tap(En.balloonMeasureNew, scroll = true)
        pass(5_000)
        controller.offerImport(WorkflowExchange.toFile(listOf(waiting("new"))))
        pass(0)
        tap(En.importButton(1))
        assertTrue(shows("new"), "the import shows its workflows")
        assertTrue(device.state.value.pumpOn)
        assertTrue(shows(En.balloonFull), "the pump runs, but nobody can stop it")
        turn()
        tap(En.balloonFull)
        pass(2_000)
        assertFalse(device.state.value.pumpOn)
        assertTrue(shows(En.balloonName))
    }

    // --- Deleting workflows ---

    @Test
    fun eachUndoBringsBackItsOwnWorkflow() = app(waiting("one"), waiting("two"), waiting("three")) {
        tap(En.tabWorkflows)
        repeat(2) {
            // The first one is the menu of the page
            onAllNodes(hasContentDescription(En.more) and hasClickAction())[1].performClick()
            pass(0)
            tap(En.delete)
        }
        assertEquals(listOf("three"), workflows.workflows.value.map { it.id })
        turn()
        // Right after a deletion "undo" means that one
        assertTrue(shows(En.deleted("two")))
        tap(En.undo)
        assertEquals(listOf("two", "three"), workflows.workflows.value.map { it.id })
        assertTrue(shows(En.deleted("one")))
        tap(En.undo)
        assertEquals(listOf("one", "two", "three"), workflows.workflows.value.map { it.id })
    }

    /** The clock of the phone was wrong and is set while the message is shown. */
    @Test
    fun theUndoStaysWhenTheTimeOfDayJumps() {
        wallError = -2 * 60 * 60_000
        app(waiting("one")) {
            tap(En.tabWorkflows)
            onAllNodes(hasContentDescription(En.more) and hasClickAction())[1].performClick()
            pass(0)
            tap(En.delete)
            wallError = 0
            // Built anew without what the page had saved, like after a visit to another tab
            rebuild(null)
            tap(En.tabWorkflows)
            tap(En.undo)
            assertEquals(listOf("one"), workflows.workflows.value.map { it.id })
        }
    }

    /** While the message is shown, the sync brings another version back (inbox/vapo-app#152). */
    @Test
    fun anUndoKeepsBothVersionsWhenTheOtherOneIsBackAlready() = app(waiting("one"), configure = { it.copy(language = AppLanguage.German) }) {
        workflows.deleteUndoable("one")
        workflows.syncIn(listOf(waiting("one").copy(name = "Theirs", changedAt = currentTimeMillis() + 60_000)), emptyList())
        scheduler.runCurrent()
        assertEquals(listOf("Theirs"), workflows.workflows.value.map { it.name })
        tap(De.tabWorkflows)
        tap(De.undo)
        assertEquals(listOf("Theirs", waiting("one").name + De.copySuffix), workflows.workflows.value.map { it.name })
    }

    // --- Runs ---

    @Test
    fun theRemoteControlStaysAsTheUserLeftIt() = app(waiting("one"), configure = { it.copy(remoteOnStart = true) }) {
        fun start() {
            controller.startWorkflow(assertNotNull(workflows.get("one")))
            pass(1_000)
        }
        start()
        assertTrue(remoteShown())
        turn()
        assertTrue(remoteShown(), "it was open")
        onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).performSemanticsAction(SemanticsActions.Dismiss)
        pass(0)
        assertFalse(remoteShown())
        turn()
        assertFalse(remoteShown(), "it was closed")
        // A new run opens it again, also when it replaces the one that is running
        start()
        assertTrue(remoteShown())
    }

    @Test
    fun aRemoteControlOpenedByHandStaysOpen() = app(waiting("one")) {
        controller.startWorkflow(assertNotNull(workflows.get("one")))
        pass(1_000)
        assertFalse(remoteShown())
        tap(En.remoteShort, scroll = true)
        assertTrue(remoteShown())
        turn()
        assertTrue(remoteShown())
        controller.workflowRunner.cancel()
        pass(1_000)
        assertFalse(remoteShown())
    }

    /** The sheet is the only place with this line. */
    private fun SkikoComposeUiTest.remoteShown() = shows(En.remotePosition(1, 1, 1, 1))

    @Test
    fun aFailedWorkflowShowsOnTheControlPage() = app(waiting("one")) {
        assertTrue(settings.settings.value.ringStart)
        controller.startWorkflow(waiting("one"))
        pass(1_000)
        assertFalse(shows(En.ok))
        scope.launch { device.disconnect() }
        pass(1_000)
        val failed = assertIs<RunState.Failed>(controller.workflowRunner.state.value)
        assertEquals(RunFailure.Disconnected, failed.reason)
        assertTrue(shows(En.failed("one", RunFailure.Disconnected, sunny.app.sb.vapo.i18n.TempUnit.Celsius)))
        tap(En.ok)
        assertFalse(shows(En.failed("one", RunFailure.Disconnected, sunny.app.sb.vapo.i18n.TempUnit.Celsius)))
    }

    @Test
    fun noticesFromTheTimeInTheBackgroundAreNotShownLater() = app {
        fun notice(text: String) {
            controller.startWorkflow(Workflow(name = "Notices", steps = listOf(WorkflowStep.Notify(text), WorkflowStep.Wait(1)), heaterOffAtEnd = false))
            pass(200)
        }
        notice("now")
        assertTrue(shows("now"))
        screen.lifecycle.currentState = Lifecycle.State.CREATED
        repeat(3) { notice("old $it") }
        screen.lifecycle.currentState = Lifecycle.State.RESUMED
        pass(200)
        assertFalse(shows("old"))
        notice("again")
        assertTrue(shows("again"))
    }

    /** The screen was off when the step began: what to do before "continue" has to be there afterwards. */
    @Test
    fun whatToDoBeforeContinueStaysOnThePages() = app {
        screen.lifecycle.currentState = Lifecycle.State.CREATED
        controller.startWorkflow(Workflow(name = "Bags", steps = listOf(WorkflowStep.WaitForTap("Put on the other balloon"), WorkflowStep.Wait(600)), heaterOffAtEnd = false))
        pass(60_000)
        screen.lifecycle.currentState = Lifecycle.State.RESUMED
        pass(60_000)
        assertTrue(shows("Put on the other balloon"), "control page, start in the dial")
        tap(En.tabWorkflows)
        assertTrue(shows("Put on the other balloon"), "banner")
        controller.workflowRunner.continueTap()
        pass(1_000)
        assertFalse(shows("Put on the other balloon"))
    }

    // --- Back ---

    @Test
    fun backAfterTheOpenWorkflowWasDeletedElsewhereLeavesTheTab() = app(waiting("one"), configure = { it.copy(workflowListView = sunny.app.sb.vapo.settings.WorkflowListView.Compact) }) {
        tap(En.tabWorkflows)
        tap("one")
        assertTrue(shows(En.delete))
        workflows.delete("one")
        pass(0)
        assertTrue(shows(En.noWorkflowsYet))
        assertTrue(back())
        assertFalse(shows(En.noWorkflowsYet))
    }

    @Test
    fun backFromTheScanLeadsToTheActiveDemoDevice() = app {
        assertTrue(back())
        tap(En.addDeviceTitle)
        assertTrue(shows(En.scanHint))
        turn()
        assertTrue(shows(En.scanHint), "still the search")
        assertTrue(back(), "the app would close")
        assertTrue(shows(En.devicesTitle))
        assertFalse(back())
    }

    @Test
    fun theOverviewStaysOpenWhenThePhoneIsTurned() = app {
        assertTrue(back())
        assertTrue(shows(En.devicesTitle))
        turn()
        assertTrue(shows(En.devicesTitle))
        // Another device does change the page
        controller.connect(FoundDevice(DemoBlePlatform.VENTY_ADDRESS, DemoBlePlatform.VENTY_NAME, -40, DeviceModel.Venty))
        pass(CONNECT_MS)
        assertFalse(shows(En.devicesTitle))
    }

    /** The tour left the editor behind the control page: back shows it instead of closing the app with the edits. */
    @Test
    fun backShowsAnEditorWithUnsavedWork() = app(waiting("one")) {
        tap(En.tabWorkflows)
        tap("one")
        onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("changed")
        controller.setTutorialActive(true)
        settings.update { it.copy(tutorial = it.tutorial.copy(step = TutorialStep.Target.name)) }
        pass(0)
        controller.setTutorialActive(false)
        settings.update { it.copy(tutorial = it.tutorial.copy(step = null)) }
        pass(0)
        assertFalse(shows("changed"))
        assertTrue(back())
        assertTrue(shows(En.devicesTitle))
        assertTrue(back())
        assertTrue(shows("changed"))
    }

    // --- Small things that turning the phone reset ---

    @Test
    fun theHoseSettingsStayOpen() = app(configure = { it.copy(controlTab = ControlTab.Hose) }) {
        onNode(hasContentDescription(En.settingsLabel) and hasClickAction()).performScrollTo().performClick()
        pass(0)
        assertTrue(shows(En.hoseHitLength))
        turn()
        assertTrue(shows(En.hoseHitLength))
    }

    @Test
    fun unlockedControlsStayUnlockedForThisRun() = app(waiting("one")) {
        controller.startWorkflow(waiting("one"))
        pass(1_000)
        tap(En.unlock, scroll = true)
        turn()
        assertTrue(shows(En.unlockedNotice))
        controller.startWorkflow(waiting("one"))
        pass(1_000)
        assertTrue(shows(En.lockedNotice), "the next run starts locked")
    }

    @Test
    fun theTicksOfAnImportStay() = app {
        controller.offerImport(WorkflowExchange.toFile(listOf(waiting("first"), waiting("second"))))
        pass(0)
        tap("first")
        turn()
        tap(En.importButton(1))
        assertEquals(listOf("second"), workflows.workflows.value.map { it.name })
    }

    @Test
    fun theQuestionToForgetADeviceStays() = app(configure = { it.copy(knownDevices = listOf(KnownDevice("N", "S&B VOLCANO", DeviceModel.VolcanoHybrid))) }) {
        assertTrue(back())
        // The list also shows the demo device, the remembered one comes after it
        val entries = onAllNodes(hasContentDescription(En.deviceSettings) and hasClickAction())
        entries[entries.fetchSemanticsNodes().lastIndex].performClick()
        pass(0)
        tap(En.forgetDevice, scroll = true)
        assertTrue(shows(En.reallyForget))
        turn()
        assertTrue(shows(En.reallyForget))
    }

    // --- Others ---

    /** The offer stays while the user goes on; it hangs on the app, not on the card. */
    @Test
    fun maintenanceDoneByMistakeIsUndoneFromTheMessage() {
        val task = MaintenanceTask("s", "Screens", every = 3, doneAt = 1_000, unit = MaintenanceUnit.Days)
        fun doneAt() = settings.settings.value.maintenance.getValue(demoVolcano.address).single().doneAt
        app(configure = { it.copy(maintenanceReminders = true, maintenance = mapOf(demoVolcano.address to listOf(task))) }) {
            tap(En.maintenanceDone, scroll = true)
            assertTrue(doneAt() > 1_000)
            assertTrue(shows(En.maintenanceMarkedDone("Screens")))
            tap(En.undo)
            assertEquals(1_000, doneAt())
        }
    }

    @Test
    fun importedWorkflowsAreShownInsteadOfTheSettings() = app {
        tapIcon(En.appSettings)
        controller.offerImport(WorkflowExchange.toFile(listOf(waiting("new"))))
        pass(0)
        tap(En.importButton(1))
        assertTrue(shows("new"))
        assertFalse(shows(En.appSettings))
        assertTrue(back(), "to the device tab")
        assertFalse(shows(En.appSettings))
    }

    @Test
    fun aDeviceOfAnUnknownModelSaysWhy() = app(configure = { it.copy(knownDevices = listOf(KnownDevice("N", "S&B NEW", DeviceModel.Unknown))) }) {
        assertTrue(back())
        tap(En.connect)
        assertTrue(shows("does not know the model"))
        assertTrue(shows(En.devicesTitle), "not the control page of the other device")
        assertEquals(demoVolcano.address, device.address)
    }

    private companion object {
        const val CONNECT_MS = 3_000L
        val PORTRAIT = IntSize(420, 900)
        val LANDSCAPE = IntSize(900, 420)
        val demoVolcano = FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid)

        fun waiting(id: String) = Workflow(id = id, name = id, steps = listOf(WorkflowStep.Wait(600)), heaterOffAtEnd = false)
    }
}
