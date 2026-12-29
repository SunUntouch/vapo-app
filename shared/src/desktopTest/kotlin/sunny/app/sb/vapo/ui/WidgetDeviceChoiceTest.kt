package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.settings.KnownDevice

/** The page a launcher shows while a favorites widget is placed (inbox/vapo-app#148). */
@OptIn(ExperimentalTestApi::class)
class WidgetDeviceChoiceTest {
    @Test
    fun theLastOfManyDevicesCanBeChosen() = runComposeUiTest {
        val devices = (1..12).map { KnownDevice("A$it", "Volcano $it", DeviceModel.VolcanoHybrid) }
        val chosen = mutableListOf<String?>()
        setContent { VapoTheme { WidgetDeviceChoice(devices, En, { chosen += it }, Modifier.height(400.dp)) } }
        onNodeWithText("Volcano 12 · A12").performScrollTo().assertIsDisplayed().performClick()
        onNodeWithText(En.widgetFollowActive).performScrollTo().performClick()
        assertEquals(listOf("A12", null), chosen)
    }
}
