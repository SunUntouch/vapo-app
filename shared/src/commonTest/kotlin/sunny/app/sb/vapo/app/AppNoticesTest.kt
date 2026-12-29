package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.SessionStats
import sunny.app.sb.vapo.history.SessionSummary
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.MaintenanceTask
import sunny.app.sb.vapo.settings.MaintenanceUnit
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.safetyRig
import sunny.app.sb.vapo.workflow.RunFailure
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/** The optional notifications of phone and PC (inbox/vapo-app#148), against a simulated Volcano. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppNoticesTest {
    private val on = AppSettings(
        language = AppLanguage.English, readyNotification = true, readyQuietSec = 3,
        notifyWorkflowEnd = true, notifyWorkflowHints = true, notifyConnectionLost = true, maintenanceReminders = true,
    )

    private class Setup(val rig: SafetyRig, val settings: MutableStateFlow<AppSettings>, val shown: List<AppNotice>)

    private fun TestScope.setup(initial: AppSettings, sessions: List<SessionSummary> = emptyList()): Setup {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
        val settings = MutableStateFlow(initial)
        val shown = mutableListOf<AppNotice>()
        val notices = AppNotices(rig.controller, settings, MutableStateFlow(sessions), { change -> settings.update(change) }, { testScheduler.currentTime + 1 })
        backgroundScope.launch { notices.follow().collect { shown += it } }
        rig.connect()
        return Setup(rig, settings, shown)
    }

    private val pumping = Workflow(name = "Bong", steps = listOf(WorkflowStep.Notify("Lid on"), WorkflowStep.Pump(30)), heaterOffAtEnd = false)

    /** Switches the heater on and waits until the target is reached. */
    private suspend fun TestScope.heatUp(s: Setup) {
        s.rig.controller.command { setTargetTemp(60.0) }
        runCurrent()
        s.rig.controller.setHeaterOn(true)
        advanceTimeBy(30_000)
    }

    @Test
    fun readyIsToldOnceAfterTheQuietTime() = runTest {
        val s = setup(on)
        heatUp(s)
        val ready = assertIs<AppNotice.Ready>(s.shown.single())
        assertEquals(En.readyTitle, ready.title)
        assertTrue("60" in ready.text, ready.text)
        advanceTimeBy(60_000)
        assertEquals(1, s.shown.size)
    }

    @Test
    fun hintAndEndOfAWorkflowAreTold() = runTest {
        val s = setup(on)
        s.rig.controller.startWorkflow(pumping)
        advanceTimeBy(1_000)
        assertEquals(listOf<AppNotice>(AppNotice.Hint("Bong", "Lid on")), s.shown)
        advanceTimeBy(40_000)
        val end = assertIs<AppNotice.RunEnded>(s.shown.last())
        assertEquals(2, s.shown.size)
        assertEquals(En.finished("Bong"), end.text)
        assertEquals(false, end.cancelled || end.toldAsConnectionLost)
    }

    /** One event, two notices; the second one says that the first has told it, so the PC shows only one. */
    @Test
    fun aDropWhileHeatingNamesTheWorkflowItEnded() = runTest {
        val s = setup(on.copy(readyNotification = false, notifyWorkflowHints = false))
        s.rig.controller.setHeaterOn(true)
        runCurrent()
        s.rig.controller.startWorkflow(pumping)
        advanceTimeBy(5_000)
        s.rig.conn.failConnects = 100
        s.rig.sim.disconnect()
        advanceTimeBy(10_000)
        assertEquals("Bong", s.shown.filterIsInstance<AppNotice.ConnectionLost>().single().workflow)
        assertTrue(s.shown.filterIsInstance<AppNotice.RunEnded>().single().toldAsConnectionLost)
        assertEquals(2, s.shown.size)
    }

    @Test
    fun aDropIsNoNewsWithoutHeatingOrAfterTheOwnDisconnect() = runTest {
        val s = setup(on.copy(readyNotification = false))
        s.rig.sim.disconnect()
        advanceTimeBy(10_000)
        assertEquals(emptyList(), s.shown, "was not heating")
        // Connected again by itself
        assertEquals(ConnectionState.Connected, s.rig.device.connectionState.value)
        s.rig.controller.setHeaterOn(true)
        advanceTimeBy(5_000)
        s.rig.controller.disconnect()
        advanceTimeBy(10_000)
        assertEquals(emptyList(), s.shown, "disconnected on purpose")
    }

    @Test
    fun switchedOffNothingIsTold() = runTest {
        val s = setup(AppSettings(language = AppLanguage.English))
        heatUp(s)
        s.rig.controller.startWorkflow(pumping)
        advanceTimeBy(5_000)
        s.rig.sim.disconnect()
        advanceTimeBy(60_000)
        assertEquals(emptyList(), s.shown)
    }

    @Test
    fun dueMaintenanceIsToldOncePerCycle() = runTest {
        val address = "RIG:VOLCANO"
        val task = MaintenanceTask("w", "Water", every = 1, doneAt = 0, unit = MaintenanceUnit.Sessions)
        val session = SessionSummary("s", address, "Volcano", DeviceModel.VolcanoHybrid, 10, 11, SessionStats(1, 1, 0, 0))
        val s = setup(on.copy(maintenance = mapOf(address to listOf(task))), listOf(session))
        advanceTimeBy(5_000)
        val due = assertIs<AppNotice.Maintenance>(s.shown.single())
        assertEquals(En.maintenanceDue("Water"), due.title)
        assertTrue(s.settings.value.maintenance.getValue(address).single().notifiedAt > 0, "remembered, so the next start does not repeat it")
    }

    /** Days pass while the device stays connected; nothing else changes then. */
    @Test
    fun aTaskInDaysIsToldDuringALongConnection() = runTest {
        val task = MaintenanceTask("d", "Filter", every = 1, doneAt = 1, unit = MaintenanceUnit.Days)
        val s = setup(on.copy(maintenance = mapOf("RIG:VOLCANO" to listOf(task))))
        advanceTimeBy(DAY_MS - 60_000)
        assertEquals(emptyList(), s.shown, "not due yet")
        advanceTimeBy(3_700_000)
        assertEquals(En.maintenanceDue("Filter"), s.shown.single().title)
        advanceTimeBy(3 * 3_600_000)
        assertEquals(1, s.shown.size)
    }

    /** The heater of the device before stays on; that is no lost connection, and no news of the new device. */
    @Test
    fun changingTheDeviceWhileHeatingLosesNoConnection() = runTest {
        val s = setup(on.copy(readyNotification = false))
        s.rig.controller.setHeaterOn(true)
        advanceTimeBy(5_000)
        s.rig.controller.connect(FoundDevice("RIG:OTHER", "Other", 0, DeviceModel.VolcanoHybrid))
        advanceTimeBy(20_000)
        assertEquals("RIG:OTHER", s.rig.controller.activeDevice.value?.address)
        assertEquals(emptyList(), s.shown)
    }

    // The order in which connection and run arrive is not fixed

    private val running = RunState.Running(pumping, stepIndex = 1)
    private val lost = RunState.Failed(pumping, RunFailure.Disconnected)
    private fun state(connection: ConnectionState?, run: RunState, heaterOn: Boolean = true, device: Any? = "A") = WatchedState(device, connection, heaterOn, run)

    private fun eventsOf(vararg states: WatchedState): List<WatchedEvent> = EventWatch().let { watch -> states.flatMap(watch::update) }

    @Test
    fun dropAndFailedRunAreOneEventInEveryOrder() {
        val expected = listOf(WatchedEvent.ConnectionLost("Bong"), WatchedEvent.RunEnded(lost, toldAsConnectionLost = true))
        val before = state(ConnectionState.Connected, running)
        val after = arrayOf(state(ConnectionState.Connecting, lost), state(ConnectionState.Disconnected, lost))
        assertEquals(expected, eventsOf(before, state(ConnectionState.Disconnected, running), *after), "connection first")
        assertEquals(expected, eventsOf(before, state(ConnectionState.Connected, lost), state(ConnectionState.Disconnected, lost, heaterOn = false), *after), "run first")
        assertEquals(expected, eventsOf(before, *after), "\"disconnected\" was skipped")
    }

    @Test
    fun theFirstStateIsNoEvent() {
        assertEquals(emptyList(), eventsOf(state(ConnectionState.Connected, RunState.Finished(pumping))))
        assertEquals(emptyList(), eventsOf(state(ConnectionState.Disconnected, lost)))
    }

    /** "No device" between the two is not always seen, and the new one starts out disconnected. */
    @Test
    fun anotherDeviceIsNoLostConnection() {
        val heating = state(ConnectionState.Connected, RunState.Idle)
        val other = arrayOf(
            state(ConnectionState.Disconnected, RunState.Idle, heaterOn = false, device = "B"),
            state(ConnectionState.Connected, RunState.Idle, device = "B"),
        )
        assertEquals(emptyList(), eventsOf(heating, *other), "straight to B")
        assertEquals(emptyList(), eventsOf(heating, state(null, RunState.Idle, heaterOn = false, device = null), *other), "over none")
        assertEquals(
            listOf<WatchedEvent>(WatchedEvent.ConnectionLost(null)),
            eventsOf(heating, *other, state(ConnectionState.Disconnected, RunState.Idle, device = "B")), "B itself is watched",
        )
    }

    /** The workflow of A still ends while B is connected and heats. */
    @Test
    fun theEndOfTheRunLeftBehindIsNoLossOfTheNewDevice() {
        val onB = state(ConnectionState.Connected, running, device = "B")
        assertEquals(
            listOf<WatchedEvent>(WatchedEvent.RunEnded(lost, toldAsConnectionLost = false)),
            eventsOf(state(ConnectionState.Connected, running), onB, onB.copy(run = lost)),
        )
        // And a later loss of B does not name it
        assertEquals(
            WatchedEvent.ConnectionLost(null),
            eventsOf(state(ConnectionState.Connected, running), onB, onB.copy(connection = ConnectionState.Disconnected)).single(),
        )
    }

    @Test
    fun aRunThatEndedBeforeTheDropWasNotToldWithIt() {
        val finished = RunState.Finished(pumping)
        assertEquals(
            listOf(WatchedEvent.RunEnded(finished, toldAsConnectionLost = false), WatchedEvent.ConnectionLost(null)),
            eventsOf(state(ConnectionState.Connected, running), state(ConnectionState.Connected, finished), state(ConnectionState.Disconnected, finished)),
        )
        // Not heating: only the workflow's own end is told
        assertEquals(
            listOf(WatchedEvent.RunEnded(lost, toldAsConnectionLost = false)),
            eventsOf(state(ConnectionState.Connected, running, heaterOn = false), state(ConnectionState.Disconnected, lost, heaterOn = false)),
        )
    }
}
