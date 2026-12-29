package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.testing.FakeVaporizer
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRepository
import sunny.app.sb.vapo.workflow.WorkflowStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertIsNot
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The button in the gap of the dial with a workflow on the demo Volcano (double tap), and the dial on the
 * whole control page when the device changes (inbox/vapo-app#144).
 */
@OptIn(ExperimentalTestApi::class)
class RingStartTest {
    private val noHardware = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
        }
        override fun connectionTo(address: String): BleConnection = error("no hardware")
    }

    /** The app side runs on its own virtual clock, see [advance]. */
    private val scheduler = TestCoroutineScheduler()
    private val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
    private val controller = VapoController(DemoBlePlatform(noHardware, scope) { true }, scope, clock = { scheduler.currentTime })

    private val running get() = assertIs<RunState.Running>(controller.workflowRunner.state.value)

    /** Runs [test] on [content] with the demo Volcano connected. */
    private fun connected(size: Size, content: @Composable () -> Unit, test: SkikoComposeUiTest.() -> Unit) {
        try {
            controller.connect(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid))
            scheduler.advanceTimeBy(2_000)
            runSkikoComposeUiTest(size, Density(1f)) {
                setContent { VapoTheme { content() } }
                test()
            }
        } finally {
            scope.cancel()
        }
    }

    /** Shows the gap button (and the line with "cancel" below it) for [workflow] on the connected demo Volcano. */
    private fun withButton(workflow: Workflow, test: SkikoComposeUiTest.() -> Unit) = connected(
        Size(400f, 400f),
        {
            val state by controller.workflowRunner.state.collectAsState()
            val ring = RingStart(
                state as? RunState.Running, workflow, emptyList(), "Volcano", connected = true, controller, {},
                dialLook(heaterOn = false, pumpOn = false, ready = false),
            )
            Column {
                RingGapButton(ring, Modifier.testTag("gap"))
                RingInfo(ring)
            }
        },
        test,
    )

    /**
     * Taps the gap button and lets the app react to it; 50 ms pass, a fast double tap. The UI clock is
     * stepped by hand: left alone it runs until the ripple has faded, longer than any double tap.
     */
    private fun SkikoComposeUiTest.tapButton() {
        mainClock.autoAdvance = false
        onNodeWithTag("gap").performTouchInput { click() }
        scheduler.advanceTimeBy(50)
        scheduler.runCurrent()
        mainClock.advanceTimeBy(50)
        waitForIdle()
    }

    private val waiting = Workflow(name = "Wait", steps = listOf(WorkflowStep.Wait(60)))

    @Test
    fun doubleTapOnStartKeepsTheWorkflowRunning() = withButton(waiting) {
        tapButton()
        assertFalse(running.paused)
        tapButton()
        assertFalse(running.paused, "the second tap of a double tap paused the workflow")
        // A moment later the button is a normal pause button
        mainClock.advanceTimeBy(500)
        tapButton()
        assertTrue(running.paused)
    }

    @Test
    fun doubleTapOnContinueDoesNotSkipTheNextStopOrPause() =
        withButton(Workflow(name = "Taps", steps = listOf(WorkflowStep.WaitForTap(), WorkflowStep.WaitForTap(), WorkflowStep.Wait(60)))) {
            tapButton()
            mainClock.advanceTimeBy(500)
            assertTrue(running.waitingForTap && running.planIndex == 0)
            tapButton()
            tapButton()
            assertTrue(running.waitingForTap && running.planIndex == 1, "$running")
            mainClock.advanceTimeBy(500)
            tapButton()
            tapButton()
            assertTrue(running.planIndex == 2 && !running.paused, "$running")
        }

    /** The big button of the remote control changes its role in place as well. */
    @Test
    fun doubleTapOnResumeInTheRemoteControlDoesNotPauseAgain() = connected(Size(400f, 800f), { RemoteSheet(controller) {} }) {
        controller.startWorkflow(waiting)
        scheduler.advanceTimeBy(50)
        controller.workflowRunner.pause()
        mainClock.advanceTimeBy(2_000) // the sheet has slid in
        waitForIdle()
        mainClock.autoAdvance = false
        onNode(hasText(En.resume)).performClick()
        mainClock.advanceTimeBy(50)
        assertFalse(running.paused)
        onNode(hasText(En.pause)).performClick()
        mainClock.advanceTimeBy(50)
        assertFalse(running.paused, "the second tap of a double tap paused the workflow again")
        mainClock.advanceTimeBy(500)
        onNode(hasText(En.pause)).performClick()
        assertTrue(running.paused)
    }

    @Test
    fun doubleTapOnResumeInTheBannerDoesNotPauseAgain() = connected(Size(400f, 800f), { RunBanner(controller.workflowRunner) }) {
        controller.startWorkflow(waiting)
        scheduler.advanceTimeBy(50)
        controller.workflowRunner.pause()
        mainClock.advanceTimeBy(500)
        waitForIdle()
        mainClock.autoAdvance = false
        onNode(hasText(En.resume)).performClick()
        mainClock.advanceTimeBy(50)
        assertFalse(running.paused)
        onNode(hasText(En.pause)).performClick()
        mainClock.advanceTimeBy(50)
        assertFalse(running.paused, "the second tap of a double tap paused the workflow again")
        mainClock.advanceTimeBy(500)
        onNode(hasText(En.pause)).performClick()
        assertTrue(running.paused)
    }

    /** The run ends right under the finger that wanted to pause it: that tap must not start it again. */
    @Test
    fun tapRightAfterTheEndDoesNotStartAgain() = withButton(waiting) {
        tapButton()
        scheduler.advanceTimeBy(61_000)
        mainClock.advanceTimeBy(50)
        waitForIdle()
        assertIs<RunState.Finished>(controller.workflowRunner.state.value)
        tapButton()
        assertIsNot<RunState.Running>(controller.workflowRunner.state.value)
        mainClock.advanceTimeBy(500)
        tapButton()
        assertIs<RunState.Running>(controller.workflowRunner.state.value)
    }

    /** Stopping is never held back, not even right after the start. */
    @Test
    fun cancelWorksAtOnce() = withButton(waiting) {
        tapButton()
        onNode(hasText(En.cancel)).performClick()
        // The clean-up (heater off) takes a moment on the device
        scheduler.advanceTimeBy(1_000)
        assertIs<RunState.Cancelled>(controller.workflowRunner.state.value)
    }

    /**
     * Finding 14 on the whole control page: the device changes under the finger (same model, so the same
     * range). The value was meant for the first device and must not go to the second.
     */
    @Test
    fun deviceChangeMidDragSendsNothing() {
        val first = FakeVaporizer()
        val second = object : Vaporizer by FakeVaporizer() {
            override val address = "00:02"
        }
        var shown by mutableStateOf<Vaporizer>(first)
        val workflows = WorkflowRepository(InMemoryTextStore(), scope, defaults = { emptyList() })
        connected(Size(400f, 900f), { DeviceScreen(shown, controller, workflows, AppSettings()) }) {
            val dial = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            fun wanted() = assertNotNull(controller.activeDevice.value).state.value.targetTemp
            fun lift() {
                dial.performTouchInput { up() }
                waitForIdle()
                scheduler.advanceTimeBy(1_000)
            }
            val before = wanted()
            // The top of the ring, 18 dp from the edge, dragged to the right
            fun drag() {
                dial.performTouchInput {
                    down(Offset(centerX, 18f))
                    repeat(4) { moveBy(Offset(10f, 0f)) }
                }
                waitForIdle()
            }
            drag()
            shown = second
            waitForIdle()
            lift()
            assertEquals(before, wanted())
            // The same drag without a change does set the target
            drag()
            lift()
            assertNotEquals(before, wanted())
        }
    }
}
