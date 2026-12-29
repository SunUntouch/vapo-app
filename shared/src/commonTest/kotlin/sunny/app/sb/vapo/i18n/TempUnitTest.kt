package sunny.app.sb.vapo.i18n

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.SafetySettings
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.LimitRefusal
import sunny.app.sb.vapo.protocol.VentyProtocol
import sunny.app.sb.vapo.protocol.VolcanoProtocol

/** Temperatures in °F: what was set is shown again, although the devices work in tenths of a °C (inbox/vapo-app#150). */
class TempUnitTest {
    private val f = TempUnit.Fahrenheit

    /** What the device reports after the app has set [shown] °F. */
    private fun fromVolcano(shown: Int): Double = checkNotNull(VolcanoProtocol.decodeTemp(VolcanoProtocol.encodeTemp(f.toC(shown.toDouble()))))

    private fun fromVenty(shown: Int): Double =
        VentyProtocol.setTargetTemp(f.toC(shown.toDouble())).let { (it[4].toInt() and 0xFF) or ((it[5].toInt() and 0xFF) shl 8) } / 10.0

    @Test
    fun everyDegreeSetInFahrenheitIsShownAgain() {
        val volcano = f.wholeRange(VolcanoProtocol.MIN_TEMP..VolcanoProtocol.MAX_TEMP)
        assertEquals(104..446, volcano)
        for (shown in volcano) {
            assertEquals(shown, f.whole(fromVolcano(shown)))
            for (s in listOf(En, De))
                assertEquals("$shown\u202F°F", s.degrees(fromVolcano(shown), f))
        }
        for (shown in f.wholeRange(VentyProtocol.MIN_TEMP..VentyProtocol.MAX_TEMP))
            assertEquals("$shown\u202F°F", En.degrees(fromVenty(shown), f))
        // °C keeps its tenth
        assertEquals("182.2\u202F°C", En.degrees(182.2))
    }

    @Test
    fun theWholeDegreesStayWithinTheirRange() {
        assertEquals(104..365, f.wholeRange(40.0..185.5), "185.5 °C are 365.9 °F")
        assertEquals(105..365, f.wholeRange(40.2..185.0), "40.2 °C are 104.4 °F")
        assertEquals(41..185, TempUnit.Celsius.wholeRange(40.2..185.5))
    }

    /** Rounded up, the app would allow and promise more than the limit. */
    @Test
    fun theSafetyLimitIsNeverRoundedUp() {
        for (hundredths in 4_000..23_000) {
            val limit = hundredths / 100.0
            for (unit in TempUnit.entries) {
                val shown = unit.limitFromC(limit)
                assertTrue(shown <= unit.fromC(limit) + 1e-9, "$limit °C shown as $shown ${unit.symbol}")
                assertTrue(unit.fromC(limit) - shown < 1, "$limit °C shown as $shown ${unit.symbol}")
            }
            val used = checkNotNull(SafetySettings(maxTargetOn = true, maxTargetC = mapOf("A" to limit)).maxTargetFor("A", DeviceModel.VolcanoHybrid))
            val atTheDevice = checkNotNull(VolcanoProtocol.decodeTemp(VolcanoProtocol.encodeTemp(used)))
            assertTrue(atTheDevice <= limit && limit - atTheDevice < 0.1, "$limit °C reach the device as $atTheDevice °C")
        }
        for (s in listOf(En, De)) {
            assertTrue("365\u202F°F" in s.message(AppMessage.TargetLimited(185.5), f))
            assertTrue("365\u202F°F" in s.message(AppMessage.LimitRefused(LimitRefusal(HeatMode.Boost, coolestC = 190.0, limitC = 185.5)), f))
        }
    }
}
