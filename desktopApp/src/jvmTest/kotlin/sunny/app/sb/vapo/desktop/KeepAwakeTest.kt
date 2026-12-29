package sunny.app.sb.vapo.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.timedWork
import sunny.app.sb.vapo.desktop.ble.NoBluetooth
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/** The PC stays awake while something is timed, and only then (inbox/vapo-app#137). */
@OptIn(ExperimentalCoroutinesApi::class)
class KeepAwakeTest {

    @Test
    fun itIsTakenBackWhenTheWorkEndsAndAfterTheLimit() = runTest {
        val work = MutableStateFlow(emptySet<String>())
        val calls = mutableListOf<Boolean>()
        backgroundScope.launch { followKeepAwake(work) { calls += it } }
        runCurrent()
        work.value = setOf("pump limit")
        runCurrent()
        work.value = emptySet()
        runCurrent()
        assertEquals(listOf(false, true, false), calls)

        work.value = setOf("workflow step 0")
        advanceTimeBy(4 * 3_600_000L)
        assertEquals(listOf(false, true, false, true, false), calls)

        // The next step after the limit: it must not be cut short by a sleeping PC
        work.value = setOf("workflow step 1")
        advanceTimeBy(3_600_000L)
        assertEquals(listOf(false, true, false, true, false, true), calls)
    }

    @Test
    fun aWorkflowAndATimedPumpCountButNotAHeaterThatIsJustOn() = runTest {
        val c = VapoController(
            DemoBlePlatform(NoBluetooth, backgroundScope) { true }, backgroundScope,
            manualPumpLimitMs = { 20_000 }, clock = { testScheduler.currentTime },
        )
        var awake = false
        backgroundScope.launch { c.timedWork().collect { awake = it.isNotEmpty() } }
        c.connect(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid))
        advanceTimeBy(3_000)
        c.setHeaterOn(true)
        advanceTimeBy(5_000)
        assertEquals(false, awake, "heater on by hand")

        c.setPumpManual(true)
        advanceTimeBy(5_000)
        assertEquals(true, awake, "pump with a limit")
        advanceTimeBy(20_000)
        assertEquals(false, awake, "pump stopped by itself")

        c.startWorkflow(Workflow(id = "w", name = "W", steps = listOf(WorkflowStep.Wait(30)), heaterOffAtEnd = true))
        advanceTimeBy(5_000)
        assertEquals(true, awake, "workflow")
        advanceTimeBy(40_000)
        assertEquals(false, awake, "workflow over, heater confirmed off")
        c.disconnect()
    }
}
