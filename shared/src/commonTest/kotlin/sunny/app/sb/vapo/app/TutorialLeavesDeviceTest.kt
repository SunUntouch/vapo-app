package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.sim.SimulatedVolcano
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * The guided tour goes on with its demo device while a real one is active, connected meanwhile by a widget or shortcut
 * (inbox/vapo-app#149): that ends like the user's own "disconnect", and it does not happen when the device would stay on.
 * The asserts look at what the simulated device does.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TutorialLeavesDeviceTest {
    private val SafetyRig.volcano get() = sim as SimulatedVolcano
    private val SafetyRig.onDemo get() = controller.activeDevice.value?.let { DemoBlePlatform.isDemo(it.address) } == true

    private fun TestScope.rig(model: DeviceModel = DeviceModel.VolcanoHybrid) =
        SafetyRig(this, model, { SafetySettings() }, HoseSettings()).also {
            it.controller.setTutorialActive(true)
            it.connect()
        }

    private fun heating(offAtEnd: Boolean) =
        Workflow(name = "Heat", steps = listOf(WorkflowStep.SetTarget(200.0, waitUntilReached = false), WorkflowStep.Wait(600)), heaterOffAtEnd = offAtEnd)

    private val pumping = Workflow(name = "Pump", steps = listOf(WorkflowStep.SetTarget(200.0, waitUntilReached = false), WorkflowStep.Pump(600)), heaterOffAtEnd = true)

    /** What is on, and how it is to go off by itself. */
    private val uses: Map<String, VapoController.() -> Unit> = mapOf(
        "workflow" to { startWorkflow(pumping) },
        "workflow, heater off later" to { startThenHeaterOff(heating(offAtEnd = false), minutes = 5) },
        "pump burst" to { pumpFor(60_000) },
        "balloon measurement" to { startBalloonMeasure() },
        "nothing" to {},
    )

    /** What goes wrong on the way out. */
    private val troubles: Map<String, SafetyRig.() -> Unit> = mapOf(
        "fine" to {},
        "refused" to { conn.failOffWrites = 1 },
        "lost" to { conn.loseOffWrites = 1 },
        "link lost" to { conn.dropLinkAtOffWrites = 1 },
    )

    /** The bytes since [leave], what is on afterwards and what is still owed. */
    private fun TestScope.outcome(use: VapoController.() -> Unit, trouble: SafetyRig.() -> Unit, leave: VapoController.() -> Unit): List<Any> {
        val rig = rig()
        rig.controller.use()
        advanceTimeBy(5_000)
        rig.trouble()
        val before = rig.conn.writes.size
        rig.controller.leave()
        advanceTimeBy(30_000)
        val written = rig.conn.writes.drop(before).map { (uuid, data) -> uuid + data.toList() }
        return listOf(written, rig.volcano.heaterOn, rig.volcano.pumpOn, SwitchPart.entries.map { rig.controller.owedOff.isOwed(rig.found.address, it) })
    }

    @Test
    fun theTourLeavesADeviceLikeTheUsersDisconnect() = runTest {
        for ((use, begin) in uses)
            for ((trouble, happen) in troubles)
            {
                val byUser = outcome(begin, happen) { disconnect() }
                val byTour = outcome(begin, happen) { assertTrue(connectTutorialDevice(), use) }
                assertEquals(byUser, byTour, "$use, $trouble")
                if (trouble != "link lost")
                {
                    assertEquals(listOf<Any>(false, false, listOf(false, false)), byTour.drop(1), "$use, $trouble: everything is off")
                }
            }
    }

    /** Switched off only once the device can be reached again: owed until then. */
    @Test
    fun anUnconfirmedSwitchOffStaysOwed() = runTest {
        val rig = rig()
        rig.controller.startWorkflow(heating(offAtEnd = true))
        advanceTimeBy(5_000)
        assertTrue(rig.heats)
        rig.conn.failOffWrites = Int.MAX_VALUE
        assertTrue(rig.controller.connectTutorialDevice())
        advanceTimeBy(30_000)
        assertTrue(rig.onDemo)
        assertTrue(rig.heats)
        assertTrue(rig.controller.owedOff.isOwed(rig.found.address, SwitchPart.Heater))
        rig.conn.failOffWrites = 0
        rig.controller.connect(rig.found)
        advanceTimeBy(10_000)
        assertFalse(rig.heats)
        assertFalse(rig.controller.owedOff.isOwed(rig.found.address, SwitchPart.Heater))
    }

    @Test
    fun aDeviceThatWouldStayOnIsNotLeft() = runTest {
        val kept: Map<String, VapoController.() -> Unit> = mapOf(
            "heater by hand" to { setHeaterOn(true) },
            "workflow without heater off" to { startWorkflow(heating(offAtEnd = false)) },
        )
        for (model in listOf(DeviceModel.VolcanoHybrid, DeviceModel.Venty))
            for ((use, begin) in kept)
            {
                val rig = rig(model)
                begin(rig.controller)
                advanceTimeBy(5_000)
                val running = rig.controller.workflowRunner.isRunning
                assertFalse(rig.controller.connectTutorialDevice(), "$model, $use")
                advanceTimeBy(10_000)
                assertEquals(rig.found.address, rig.controller.activeDevice.value?.address, "$model, $use")
                assertTrue(rig.heats, "$model, $use")
                assertEquals(running, rig.controller.workflowRunner.isRunning, "$model, $use")
            }
    }

    @Test
    fun aPumpByHandIsNotLeftRunning() = runTest {
        val rig = rig()
        rig.controller.setPumpManual(true)
        advanceTimeBy(5_000)
        assertFalse(rig.controller.connectTutorialDevice())
        assertTrue(rig.volcano.pumpOn)
        rig.controller.setPumpManual(false)
        advanceTimeBy(5_000)
        assertTrue(rig.controller.connectTutorialDevice())
    }

    /** The end of a run switches the pump off only in a pump step. */
    @Test
    fun aPumpByHandBesideAWorkflowIsNotLeftRunning() = runTest {
        val rig = rig()
        rig.controller.startWorkflow(heating(offAtEnd = true))
        advanceTimeBy(5_000)
        rig.controller.setPumpManual(true)
        advanceTimeBy(5_000)
        assertTrue(rig.volcano.pumpOn)
        assertFalse(rig.controller.connectTutorialDevice())
        assertTrue(rig.controller.workflowRunner.isRunning)
        rig.controller.setPumpManual(false)
        advanceTimeBy(5_000)
        assertTrue(rig.controller.connectTutorialDevice())
        advanceTimeBy(5_000)
        assertFalse(rig.heats)
    }

    /** The device from before the tour comes back at its end, but not in place of one the user has connected since. */
    @Test
    fun theEndOfTheTourKeepsADeviceConnectedMeanwhile() = runTest {
        val rig = rig()
        rig.controller.setHeaterOn(true)
        advanceTimeBy(5_000)
        rig.controller.endTutorial(FoundDevice("RIG:OTHER", "Other", -60, DeviceModel.Venty))
        advanceTimeBy(10_000)
        assertEquals(rig.found.address, rig.controller.activeDevice.value?.address)
        assertTrue(rig.heats)
        assertFalse(rig.controller.tutorialActive.value)
    }
}
