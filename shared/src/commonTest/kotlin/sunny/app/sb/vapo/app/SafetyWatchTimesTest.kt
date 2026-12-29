package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import sunny.app.sb.vapo.testing.SafetyRig
import sunny.app.sb.vapo.testing.safetyRig

/** The times of the heat watch with values only a file can hold, and what starts them anew (mutation probe, inbox/vapo-app#172). */
class SafetyWatchTimesTest {
    private fun TestScope.heating(settings: SafetySettings): SafetyRig {
        val rig = safetyRig(DeviceModel.VolcanoHybrid) { settings }
        rig.connect()
        rig.controller.setHeaterOn(true)
        advanceTimeBy(1_000)
        assertTrue(rig.heats)
        return rig
    }

    private val SafetyRig.warning get() = controller.safety.warning.value

    /** An edited or damaged file must not switch the watch off by way of a time nobody lives to see. */
    @Test
    fun aHugeWarningTimeFromAFileEndsAtTheLongestOfTheSettings() = runTest {
        val rig = heating(SafetySettings(heatWarnOn = true, heatWarnMin = Int.MAX_VALUE, heatOffAfterWarn = true, heatOffGraceMin = Int.MAX_VALUE))
        advanceTimeBy(SafetySettings.WARN_MINUTES.last * MINUTE - 5_000)
        assertNull(rig.warning)
        advanceTimeBy(5_000)
        assertEquals(SafetySettings.GRACE_MINUTES.last, assertNotNull(rig.warning).offInMin)
        advanceTimeBy(SafetySettings.GRACE_MINUTES.last * MINUTE)
        assertFalse(rig.heats)
        rig.controller.disconnect()
    }

    /** With 0 minutes the heater would go off in the second it is switched on, without a warning. */
    @Test
    fun zeroMinutesFromAFileStillLeaveTimeToReact() = runTest {
        val rig = heating(SafetySettings(heatWarnOn = true, heatWarnMin = 0, heatOffAfterWarn = true, heatOffGraceMin = 0))
        advanceTimeBy(SafetySettings.WARN_MINUTES.first * MINUTE - 5_000)
        assertNull(rig.warning)
        advanceTimeBy(5_000)
        assertNotNull(rig.warning)
        advanceTimeBy(SafetySettings.GRACE_MINUTES.first * MINUTE - 5_000)
        assertTrue(rig.heats)
        advanceTimeBy(5_000)
        assertFalse(rig.heats)
        rig.controller.disconnect()
    }

    @Test
    fun thePumpSwitchedAtTheDeviceStartsTheTimeAnew() = runTest {
        for (command in listOf(VolcanoProtocol.PUMP_ON, VolcanoProtocol.PUMP_OFF)) {
            val rig = heating(SafetySettings(heatWarnOn = true, heatWarnMin = 10))
            if (command == VolcanoProtocol.PUMP_OFF)
                rig.controller.setPumpManual(true)
            advanceTimeBy(8 * MINUTE)
            rig.sim.write(command, VolcanoProtocol.TRIGGER, true)
            advanceTimeBy(10 * MINUTE - 5_000)
            assertNull(rig.warning)
            advanceTimeBy(7_000)
            assertNotNull(rig.warning)
            rig.controller.disconnect()
            advanceTimeBy(10_000)
        }
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
