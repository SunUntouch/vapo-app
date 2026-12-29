package sunny.app.sb.vapo.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.sim.knownOrDemo
import sunny.app.sb.vapo.sim.widgetDeviceChoices

/** Widget pickers with demo devices and the honest empty state of the favorites widget (#40). */
class WidgetChoicesTest {

    private val volcano = KnownDevice("AA", "S&B VOLCANO H", DeviceModel.VolcanoHybrid)

    @Test
    fun demoDevicesAreOfferedOnlyWhileSwitchedOn() {
        assertEquals(listOf(volcano), AppSettings(knownDevices = listOf(volcano)).widgetDeviceChoices())
        val withDemo = AppSettings(knownDevices = listOf(volcano), demoDevices = true).widgetDeviceChoices()
        assertEquals(listOf("AA", DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VENTY_ADDRESS), withDemo.map { it.address })
    }

    @Test
    fun aWidgetBoundToADemoDeviceKeepsItsDevice() {
        // Also after the demo devices were switched off again
        val settings = AppSettings(knownDevices = listOf(volcano), demoDevices = false)
        assertEquals(DeviceModel.Venty, settings.knownOrDemo(DemoBlePlatform.VENTY_ADDRESS)?.model)
        assertEquals(volcano, settings.knownOrDemo("AA"))
        assertNull(settings.knownOrDemo("gone"))
        assertNull(settings.knownOrDemo(null))
    }

    @Test
    fun emptyFavoritesSayWhy() {
        assertNull(favoritesEmptyReason(starred = 3, fitting = 2, shown = 1))
        assertEquals(FavoritesEmpty.NoStars, favoritesEmptyReason(starred = 0, fitting = 0, shown = 0))
        assertEquals(FavoritesEmpty.NoneForDevice, favoritesEmptyReason(starred = 3, fitting = 0, shown = 0))
        assertEquals(FavoritesEmpty.AllHidden, favoritesEmptyReason(starred = 3, fitting = 2, shown = 0))
        assertEquals("Keine Favoriten für Venty. Markiere passende Abläufe in der App mit dem Stern.", De.widgetNoFavoritesFor("Venty"))
    }
}
