package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.workflow.RecorderState
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep
import sunny.app.sb.vapo.workflow.describe
import sunny.app.sb.vapo.workflow.withBalloons

/** Texts and buttons of the ongoing control notification. */
class ControlStatusTest {

    private val heating = VaporizerState(currentTemp = 172.0, targetTemp = 185.0, heatMode = HeatMode.Normal)

    @Test
    fun volcanoHeating() {
        val st = buildControlStatus(DeviceModel.VolcanoHybrid, ConnectionState.Connected, heating, RunState.Idle, RecorderState.Idle, De, TempUnit.Celsius)
        assertEquals("Volcano Hybrid", st.title)
        assertEquals("172\u202F°C → 185\u202F°C · heizt …", st.text)
        assertEquals("172 → 185\u202F°C · heizt …", st.shortState)
        assertEquals(ControlMainAction.HeaterOff, st.mainAction)
        assertTrue(st.canAdjust)
    }

    @Test
    fun volcanoCoolingToALowerTarget() {
        val st = buildControlStatus(
            DeviceModel.VolcanoHybrid, ConnectionState.Connected, heating.copy(currentTemp = 200.0),
            RunState.Idle, RecorderState.Idle, De, TempUnit.Celsius,
        )
        assertEquals("200 → 185 °C · kühlt ab …", st.shortState)
    }

    @Test
    fun ventyWithoutCurrentTemperatureInFahrenheit() {
        val st = buildControlStatus(
            DeviceModel.Venty, ConnectionState.Connected,
            heating.copy(currentTemp = null, setpointReached = true), RunState.Idle, RecorderState.Idle, En, TempUnit.Fahrenheit,
        )
        assertEquals("Target 365\u202F°F · ready ✓", st.text)
        assertEquals("365\u202F°F · ready ✓", st.shortState)
    }

    @Test
    fun heaterOffOffersDisconnect() {
        val st = buildControlStatus(
            DeviceModel.VolcanoHybrid, ConnectionState.Connected, heating.copy(heatMode = HeatMode.Off),
            RunState.Idle, RecorderState.Idle, En, TempUnit.Celsius,
        )
        assertEquals(ControlMainAction.Disconnect, st.mainAction)
        assertTrue(st.text.endsWith("heater off"))
    }

    @Test
    fun runningWorkflowTurnsMainButtonIntoStop() {
        val wf = Workflow(name = "Stairs", steps = listOf(WorkflowStep.SetTarget(185.0), WorkflowStep.Pump(30)))
        val st = buildControlStatus(
            DeviceModel.VolcanoHybrid, ConnectionState.Connected, heating,
            RunState.Running(wf, stepIndex = 1, remainingSec = 12), RecorderState.Idle, En, TempUnit.Celsius,
        )
        assertEquals("Volcano Hybrid · ▶ Stairs", st.title)
        assertEquals(ControlMainAction.StopWorkflow, st.mainAction)
        assertTrue(st.text.endsWith("Step 2/2: Pump 30\u202Fs"), st.text)
    }

    @Test
    fun notConnectedCannotAdjust() {
        val st = buildControlStatus(DeviceModel.Venty, ConnectionState.Connecting, VaporizerState(), RunState.Idle, RecorderState.Idle, De, TempUnit.Celsius)
        assertEquals("verbinde …", st.text)
        assertFalse(st.canAdjust)
    }

    @Test
    fun reconnectPauseShowsRetryInsteadOfOldTemperatures() {
        // Last known state before the drop: heating at 172 → 185 °C
        val st = buildControlStatus(
            DeviceModel.VolcanoHybrid, ConnectionState.Disconnected, heating,
            RunState.Idle, RecorderState.Idle, De, TempUnit.Celsius, retryInSec = 10,
        )
        assertEquals("getrennt · neuer Versuch in 10\u202Fs", st.text)
        assertEquals("getrennt · neuer Versuch in 10\u202Fs", st.shortState)
        assertFalse(st.text.contains("172"))
        assertFalse(st.heaterOn)
        assertFalse(st.canAdjust)
        assertEquals(ControlMainAction.Disconnect, st.mainAction)
    }

    @Test
    fun retryIsOnlyShownWhileDisconnected() {
        val st = buildControlStatus(
            DeviceModel.VolcanoHybrid, ConnectionState.Connecting, heating,
            RunState.Idle, RecorderState.Idle, En, TempUnit.Celsius, retryInSec = 3,
        )
        assertEquals("connecting …", st.text)
        assertEquals(ControlMainAction.Disconnect, st.mainAction)
    }

    @Test
    fun disconnectedWithoutRetryShowsTheConnectionOnly() {
        val st = buildControlStatus(
            DeviceModel.Venty, ConnectionState.Disconnected, heating,
            RunState.Idle, RecorderState.Idle, En, TempUnit.Celsius,
        )
        assertEquals("disconnected", st.text)
    }

    @Test
    fun runningWorkflowWithoutConnectionOffersStop() {
        val wf = Workflow(name = "Stairs", steps = listOf(WorkflowStep.SetTarget(185.0), WorkflowStep.Pump(30)))
        val st = buildControlStatus(
            DeviceModel.VolcanoHybrid, ConnectionState.Disconnected, heating,
            RunState.Running(wf, stepIndex = 1, remainingSec = 12, waitingForTap = true), RecorderState.Idle, En, TempUnit.Celsius,
            retryInSec = 5,
        )
        assertEquals(ControlMainAction.StopWorkflow, st.mainAction)
        assertEquals("disconnected · next try in 5\u202Fs", st.text)
    }

    @Test
    fun unlockHintReplacesOnlyTheTexts() {
        val st = buildControlStatus(DeviceModel.VolcanoHybrid, ConnectionState.Connected, heating, RunState.Idle, RecorderState.Idle, De, TempUnit.Celsius)
        assertEquals(st.copy(text = De.unlockToHeat, shortState = De.unlockToHeat), st.withUnlockHint(De))
    }

    @Test
    fun startWithBalloonsShowsTheBalloonInsteadOfTheStep() {
        val balloon = WorkflowStep.FillBalloon(profileId = "p", name = "Big", ms = 12_500)
        val wf = Workflow(name = "Bags", steps = listOf(WorkflowStep.SetTarget(185.0), balloon, WorkflowStep.Notify("done")))
        // Steps: 185 °C, balloon, change, balloon, repeat; plan: 185 °C, balloon, change, balloon, change, balloon, notify
        val copy = assertNotNull(wf.withBalloons(3, De.changeBalloonHint))
        fun text(stepIndex: Int, planIndex: Int, waiting: Boolean = false) = buildControlStatus(
            DeviceModel.VolcanoHybrid, ConnectionState.Connected, heating,
            RunState.Running(copy, stepIndex, planIndex = planIndex, planSize = 7, waitingForTap = waiting), RecorderState.Idle, De, TempUnit.Celsius,
        ).text
        assertTrue(text(0, 0).endsWith(" · Schritt 1/6: " + WorkflowStep.SetTarget(185.0).describe(De, TempUnit.Celsius)), text(0, 0))
        assertTrue(text(3, 3).endsWith(" · Ballon 2 von 3: " + balloon.describe(De, TempUnit.Celsius)), text(3, 3))
        // Waiting to change the balloon counts the next one
        assertTrue(text(2, 4, waiting = true).endsWith(" · Ballon 3 von 3 · Wartet auf „Weiter“"), text(2, 4, waiting = true))
        assertTrue(text(5, 6).contains(" · Schritt 6/6: "), text(5, 6))
    }
}
