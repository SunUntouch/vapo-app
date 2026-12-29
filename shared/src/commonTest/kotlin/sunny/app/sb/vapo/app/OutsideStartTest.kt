package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.VentyDevice
import sunny.app.sb.vapo.device.VolcanoDevice
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.sim.SimulatedVenty
import sunny.app.sb.vapo.sim.SimulatedVolcano
import sunny.app.sb.vapo.testing.FakeBleConnection
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * A workflow started by a widget or shortcut heats only a device it fits, or asks (inbox/vapo-app#148). The devices are
 * simulated; the tests look at what they heat, not at what the app thinks.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OutsideStartTest {
    private val volcano = KnownDevice("H1", "Volcano", DeviceModel.VolcanoHybrid)
    private val secondVolcano = KnownDevice("H2", "Volcano 2", DeviceModel.VolcanoHybrid)
    private val venty = KnownDevice("V1", "Venty", DeviceModel.Venty)

    private val heat = listOf(WorkflowStep.SetTarget(200.0, waitUntilReached = false), WorkflowStep.Wait(60))
    private val forVolcano = Workflow(id = "volcano", name = "Balloon", steps = heat, model = DeviceModel.VolcanoHybrid)
    private val forAny = Workflow(id = "any", name = "Any", steps = heat)
    private val withPump = Workflow(id = "pump", name = "Pump", steps = heat + WorkflowStep.Pump(5))

    private fun known(vararg devices: KnownDevice) = AppSettings(knownDevices = devices.toList())
    private fun device(known: KnownDevice) = StartTarget.Device(known)
    private fun ask(vararg choices: KnownDevice) = StartTarget.Ask(choices.toList())

    @Test
    fun theDeviceOfTheWidgetIsTakenOnlyIfTheWorkflowFits() {
        val settings = known(venty, volcano)
        assertEquals(device(volcano), startTarget(forVolcano, madeFor = "H1", activeAddress = "V1", settings))
        // Made for the Venty: never on another device without asking, although the Volcano would fit
        assertEquals(ask(volcano), startTarget(forVolcano, madeFor = "V1", activeAddress = "H1", settings))
        // The widget's device was forgotten meanwhile
        assertEquals(ask(volcano), startTarget(forVolcano, madeFor = "GONE", activeAddress = null, settings))
    }

    @Test
    fun withoutAWidgetDeviceOnlyAClearOneIsTaken() {
        // The last used device is the first one: no reason to take it
        assertEquals(device(volcano), startTarget(forVolcano, null, activeAddress = null, known(venty, volcano)))
        assertEquals(device(volcano), startTarget(forVolcano, null, activeAddress = "V1", known(venty, volcano)))
        assertEquals(device(secondVolcano), startTarget(forVolcano, null, activeAddress = "H2", known(volcano, secondVolcano)))
        assertEquals(ask(volcano, secondVolcano), startTarget(forVolcano, null, activeAddress = null, known(volcano, secondVolcano)))
        assertEquals(ask(venty, volcano), startTarget(forAny, null, activeAddress = null, known(venty, volcano)))
        // The pump counts too, also without a model in the workflow
        assertEquals(device(volcano), startTarget(withPump, null, activeAddress = "V1", known(venty, volcano)))
        assertEquals(ask(), startTarget(forVolcano, null, activeAddress = "V1", known(venty)))
    }

    @Test
    fun demoDevicesCountOnlyWhileTheyAreSwitchedOn() {
        assertEquals(ask(), startTarget(forVolcano, null, null, AppSettings()))
        val target = startTarget(forVolcano, null, null, AppSettings(demoDevices = true))
        assertEquals(DemoBlePlatform.VOLCANO_ADDRESS, (target as StartTarget.Device).known.address)
    }

    /** [startTarget] asks the model, a connected device answers for itself: both have to say the same. */
    @Test
    fun theModelKnowsWhatItsDeviceCanDo() = runTest {
        assertEquals(DeviceModel.VolcanoHybrid.capabilities, VolcanoDevice("", "", FakeBleConnection(), backgroundScope).capabilities)
        assertEquals(DeviceModel.Venty.capabilities, VentyDevice("", "", FakeBleConnection(), backgroundScope).capabilities)
    }

    /** One Volcano and one Venty in reach, and the app as far as a widget tap needs it. */
    private inner class Rig(scope: TestScope, settings: AppSettings) {
        val volcanoSim = SimulatedVolcano(scope.backgroundScope)
        val ventySim = SimulatedVenty(scope.backgroundScope)
        private val platform = object : BlePlatform {
            override val scanner = object : BleScanner {
                override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
            }

            override fun connectionTo(address: String): BleConnection = if (address.startsWith("V")) ventySim else volcanoSim
            override fun usesAdapter(address: String) = false
        }
        val controller = VapoController(platform, scope.backgroundScope, clock = { scope.testScheduler.currentTime })
        /** Time the phone slept: the clock goes on, timers do not. */
        var slept = 0L
        var closed = 0
        val starts = OutsideStarts(
            controller, scope.backgroundScope, { settings }, { id -> listOf(forVolcano, forAny, withPump).firstOrNull { it.id == id } },
            clock = { scope.testScheduler.currentTime + slept }, onQuestionClosed = { closed++ },
        )
    }

    /** The finding: with the Venty used last, a Volcano workflow connected and heated the Venty. */
    @Test
    fun aVolcanoWorkflowHeatsTheVolcanoAlsoWhenTheVentyWasUsedLast() = runTest {
        val rig = Rig(this, known(venty, volcano))
        assertTrue(rig.starts.start("volcano", madeFor = null))
        advanceTimeBy(20_000)
        assertFalse(rig.ventySim.heaterOn, "the Venty heats")
        assertTrue(rig.volcanoSim.heaterOn, "the Volcano heats")
        assertEquals("H1", rig.controller.activeDevice.value?.address)
    }

    @Test
    fun nothingHeatsBeforeTheQuestionIsAnswered() = runTest {
        val rig = Rig(this, known(venty, volcano))
        assertFalse(rig.starts.start("any", madeFor = null))
        advanceTimeBy(OutsideStarts.QUESTION_LIFE_MS - 1_000)
        assertFalse(rig.ventySim.heaterOn || rig.volcanoSim.heaterOn)
        assertNull(rig.controller.activeDevice.value, "connected without an answer")
        assertEquals(StartQuestion(forAny, listOf(venty, volcano)), rig.starts.question.value)

        rig.starts.answer(venty)
        advanceTimeBy(20_000)
        assertNull(rig.starts.question.value)
        assertTrue(rig.ventySim.heaterOn)
        assertFalse(rig.volcanoSim.heaterOn)
    }

    @Test
    fun aClosedQuestionStartsNothing() = runTest {
        val rig = Rig(this, known(venty, volcano))
        rig.starts.start("any", madeFor = null)
        rig.starts.dismiss()
        rig.starts.answer(venty)
        advanceTimeBy(20_000)
        assertNull(rig.starts.question.value)
        assertFalse(rig.ventySim.heaterOn || rig.volcanoSim.heaterOn)
    }

    /** Hours later one tap would heat a device nobody thinks of any more. */
    @Test
    fun anOldQuestionIsClosed() = runTest {
        val rig = Rig(this, known(venty, volcano))
        rig.starts.start("any", madeFor = null)
        advanceTimeBy(OutsideStarts.QUESTION_LIFE_MS + 1)
        assertNull(rig.starts.question.value)
        assertEquals(1, rig.closed, "its notification goes too")

        // The phone slept, so no timer ran: neither the open dialog nor the app coming to the front brings it back
        listOf({ rig.starts.answer(venty) }, { rig.starts.dropOldQuestion() }).forEach { act ->
            rig.starts.start("any", madeFor = null)
            rig.slept += OutsideStarts.QUESTION_LIFE_MS
            act()
            assertNull(rig.starts.question.value)
        }
        advanceTimeBy(20_000)
        assertNull(rig.controller.activeDevice.value)
        assertFalse(rig.ventySim.heaterOn || rig.volcanoSim.heaterOn)
        // A new one has its full time, whatever became of the one before
        rig.starts.start("any", madeFor = null)
        advanceTimeBy(60_000)
        rig.starts.start("any", madeFor = null)
        advanceTimeBy(90_000)
        rig.starts.dropOldQuestion()
        assertEquals(forAny, rig.starts.question.value?.workflow)
    }

    @Test
    fun aConnectionChosenByHandClosesTheQuestion() = runTest {
        val rig = Rig(this, known(venty, volcano))
        val toVolcano = { rig.controller.connect(FoundDevice("H1", "Volcano", 0, DeviceModel.VolcanoHybrid)) }
        val ways = listOf(toVolcano, { rig.controller.reconnect() }, { rig.controller.disconnect() })
        ways.forEachIndexed { i, way ->
            // Bound to a device that is gone, so it asks although one is active
            rig.starts.start("any", madeFor = "GONE")
            assertEquals(forAny, rig.starts.question.value?.workflow)
            way()
            advanceTimeBy(5_000)
            assertNull(rig.starts.question.value, "way $i")
            assertEquals(i + 1, rig.closed)
        }
        assertFalse(rig.ventySim.heaterOn || rig.volcanoSim.heaterOn)
    }

    /** The connection loop is not the user: a drop and its reconnect leave the question open. */
    @Test
    fun aReconnectByItselfKeepsTheQuestion() = runTest {
        val rig = Rig(this, known(venty, volcano))
        rig.controller.connect(FoundDevice("V1", "Venty", 0, DeviceModel.Venty))
        advanceTimeBy(5_000)
        rig.starts.start("any", madeFor = "GONE")
        rig.ventySim.disconnect()
        advanceTimeBy(20_000)
        assertEquals(forAny, rig.starts.question.value?.workflow)
    }

    @Test
    fun withoutAFittingDeviceTheAppSaysWhy() = runTest {
        val rig = Rig(this, known(venty))
        assertFalse(rig.starts.start("volcano", madeFor = "V1"))
        advanceTimeBy(20_000)
        assertFalse(rig.ventySim.heaterOn)
        assertNull(rig.starts.question.value)
        assertEquals(AppMessage.NoFittingDevice("Balloon"), rig.controller.message.value)
        // Deleted meanwhile
        assertFalse(rig.starts.start("gone", madeFor = "V1"))
    }

    /** The last gate: whatever starts it (voice, a list), the connected Venty does not run a Volcano workflow. */
    @Test
    fun theControllerRefusesAWorkflowOfAnotherModel() = runTest {
        val rig = Rig(this, known(venty))
        rig.controller.connect(FoundDevice("V1", "Venty", 0, DeviceModel.Venty))
        advanceTimeBy(3_000)
        rig.controller.startWorkflow(forVolcano)
        advanceTimeBy(20_000)
        assertFalse(rig.ventySim.heaterOn)
        assertEquals(AppMessage.WorkflowOtherDevice("Balloon", DeviceModel.VolcanoHybrid), rig.controller.message.value)
    }
}
