package sunny.app.sb.vapo.app

import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.workflow.RecorderState
import sunny.app.sb.vapo.workflow.RunState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The control notification right after connecting, before the device has sent any temperature. */
class ControlStatusNoTempTest {

    @Test
    fun withoutAnyTemperatureTheTextShowsADash() {
        val st = buildControlStatus(
            DeviceModel.VolcanoHybrid, ConnectionState.Connected, VaporizerState(), RunState.Idle, RecorderState.Idle,
            En, TempUnit.Celsius, label = "Kitchen",
        )
        val status = En.heaterOffSuffix.removePrefix(" · ")
        assertEquals("Kitchen", st.title)
        assertEquals("${En.degreesOrDash(null, TempUnit.Celsius)} · $status", st.text)
        assertEquals(status, st.shortState)
        assertFalse(st.canAdjust)
        assertFalse(st.heaterOn)
        assertEquals(ControlMainAction.Disconnect, st.mainAction)
    }

    @Test
    fun aCurrentTemperatureWithoutTargetIsShownAlone() {
        val st = buildControlStatus(
            DeviceModel.VolcanoHybrid, ConnectionState.Connected, VaporizerState(currentTemp = 25.0), RunState.Idle,
            RecorderState.Idle, En, TempUnit.Fahrenheit,
        )
        assertEquals(En.degreesOrDash(25.0, TempUnit.Fahrenheit), st.text.substringBefore(" · "))
        assertFalse(st.canAdjust)
    }
}
