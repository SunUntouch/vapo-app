package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.sim.tileDevice
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.safetyRig
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/** What keeps phone and PC awake, and the starts from outside that must not surprise (final review of 1.0). */
class TimedWorkTest {
    private suspend fun TestScope.workWithTheHeaterOn(rig: SafetyRig): Set<String> {
        rig.connect()
        rig.controller.setHeaterOn(true)
        advanceTimeBy(5_000)
        return rig.controller.timedWork().first()
    }

    @Test
    fun aHeaterThatIsJustOnIsNoTimedWork() = runTest {
        assertEquals(emptySet(), workWithTheHeaterOn(safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }))
    }

    @Test
    fun theSafetyLimitNeedsAWakeDevice() = runTest {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings(heatWarnOn = true, heatOffAfterWarn = true) }
        assertEquals(setOf("safety limit"), workWithTheHeaterOn(rig))
    }

    @Test
    fun theIdleHoseNeedsAWakeDevice() = runTest {
        val rig = safetyRig(DeviceModel.VolcanoHybrid, HoseSettings(enabled = true, idleOff = true, idleMinutes = 10)) { SafetySettings() }
        assertEquals(setOf("idle hose"), workWithTheHeaterOn(rig))
    }

    @Test
    fun everyStepOfAWorkflowCountsAnew() = runTest {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
        rig.connect()
        rig.controller.startWorkflow(Workflow("w", "W", steps = listOf(WorkflowStep.Wait(10), WorkflowStep.Wait(10))))
        advanceTimeBy(5_000)
        val first = rig.controller.timedWork().first()
        advanceTimeBy(10_000)
        val second = rig.controller.timedWork().first()
        assertTrue(first.isNotEmpty() && second.isNotEmpty() && first != second, "$first, $second")
    }

    @Test
    fun connectAndHeatIsForgottenWhenThePhoneSleptMeanwhile() = runTest {
        for (sleptMs in listOf(0L, 600_000L)) {
            val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
            rig.conn.failConnects = 1
            rig.controller.connectAndHeat(rig.found)
            advanceTimeBy(500)
            rig.sleptMs = sleptMs
            advanceTimeBy(20_000)
            assertEquals(sleptMs == 0L, rig.heats, "slept $sleptMs ms")
        }
    }

    @Test
    fun theTileStandsForTheActiveDeviceNotForTheLastOne() = runTest {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { SafetySettings() }
        val venty = KnownDevice("VENTY", "Venty", DeviceModel.Venty)
        val volcano = KnownDevice(rig.found.address, "My Volcano", DeviceModel.VolcanoHybrid)
        assertNull(AppSettings().tileDevice(null))
        assertEquals(venty, AppSettings(knownDevices = listOf(venty, volcano)).tileDevice(null), "nothing chosen: the last one")

        rig.conn.failConnects = Int.MAX_VALUE
        rig.controller.connect(rig.found)
        advanceTimeBy(500)
        assertEquals(volcano, AppSettings(knownDevices = listOf(venty, volcano)).tileDevice(rig.device))
        val new = AppSettings(knownDevices = listOf(venty)).tileDevice(rig.device)
        assertEquals(rig.found.address, new?.address, "chosen but never connected")
        assertFalse(rig.heats)
    }
}
