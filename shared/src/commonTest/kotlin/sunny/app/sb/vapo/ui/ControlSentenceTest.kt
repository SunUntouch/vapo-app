package sunny.app.sb.vapo.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.util.UNIT_SPACE

/** The status sentence above the dial of the control page, every row of its table in both languages. */
class ControlSentenceTest {

    /** A sentence with defaults for everything a case does not care about. */
    private fun sentence(
        s: Strings,
        connected: Boolean = true,
        heaterOn: Boolean = false,
        pumpOn: Boolean = false,
        ready: Boolean = false,
        current: Int? = 168,
        target: Int = 190,
        etaSec: Int? = null,
        pumpLeftSec: Int? = null,
        offInSec: Int? = null,
    ) = controlSentence(SentenceInput(connected, heaterOn, pumpOn, ready, current, target, etaSec, pumpLeftSec, offInSec), "°C", s)

    /** "190 °C" with the narrow no-break space of the app. */
    private fun c(value: Int) = "$value$UNIT_SPACE°C"

    @Test
    fun notConnected() {
        val de = sentence(De, connected = false, heaterOn = true)
        assertEquals(StatusTone.Neutral, de.tone)
        assertEquals("Ziel ${c(190)} wird beim Verbinden gesetzt", de.text)
        assertEquals("Target ${c(190)} is set when connected", sentence(En, connected = false).text)
    }

    @Test
    fun heaterAndPump() {
        val heating = sentence(De, heaterOn = true, pumpOn = true, pumpLeftSec = 12)
        assertEquals(StatusTone.Mix, heating.tone)
        assertEquals("Pumpe läuft · noch 12${UNIT_SPACE}s · heizt auf ${c(190)}", heating.text)
        assertEquals("Pumpe läuft · hält ${c(190)}", sentence(De, heaterOn = true, pumpOn = true, ready = true).text)
        assertEquals("Pump running · 12${UNIT_SPACE}s left · heating to ${c(190)}", sentence(En, heaterOn = true, pumpOn = true, pumpLeftSec = 12).text)
        assertEquals("Pump running · holding ${c(190)}", sentence(En, heaterOn = true, pumpOn = true, ready = true).text)
    }

    @Test
    fun pumpOnly() {
        val de = sentence(De, pumpOn = true)
        assertEquals(StatusTone.Air, de.tone)
        assertEquals("Pumpe läuft · Heizung aus", de.text)
        assertEquals("Pump running · Heater off", sentence(En, pumpOn = true).text)
    }

    @Test
    fun heaterOff() {
        val de = sentence(De)
        assertEquals(StatusTone.Neutral, de.tone)
        assertEquals("Heizung aus · jetzt ${c(168)}", de.text)
        assertEquals("Heater off · now ${c(168)}", sentence(En).text)
        // Venty: no current temperature
        assertEquals("Heizung aus", sentence(De, current = null).text)
    }

    @Test
    fun ready() {
        val de = sentence(De, heaterOn = true, ready = true, current = 190)
        assertEquals(StatusTone.Ready, de.tone)
        assertEquals("Bereit · ${c(190)}", de.text)
        assertEquals("Bereit · ${c(190)} · aus in 4:30", sentence(De, heaterOn = true, ready = true, offInSec = 270).text)
        assertEquals("Ready · ${c(190)} · off in 4:30", sentence(En, heaterOn = true, ready = true, offInSec = 270).text)
    }

    @Test
    fun coolingDown() {
        val de = sentence(De, heaterOn = true, current = 200, target = 180)
        assertEquals(StatusTone.Neutral, de.tone)
        assertTrue(de.cooling)
        assertEquals(VapoIcons.ArrowDownward, de.icon)
        assertEquals("Kühlt ab auf ${c(180)}", de.text)
        assertEquals("Cooling to ${c(180)}", sentence(En, heaterOn = true, current = 200, target = 180).text)
        // Within the margin it still counts as heating
        assertFalse(sentence(De, heaterOn = true, current = 182, target = 180).cooling)
        // A reached target stays ready through an overshoot (the device decides what "reached" means)
        assertFalse(sentence(De, heaterOn = true, ready = true, current = 174, target = 170).cooling)
        assertEquals(StatusTone.Ready, sentence(De, heaterOn = true, ready = true, current = 174, target = 170).tone)
    }

    @Test
    fun coolingWhilePumping() {
        assertEquals("Pumpe läuft · kühlt ab auf ${c(180)}", sentence(De, heaterOn = true, pumpOn = true, current = 200, target = 180).text)
        assertEquals("Pump running · cooling to ${c(180)}", sentence(En, heaterOn = true, pumpOn = true, current = 200, target = 180).text)
    }

    @Test
    fun heating() {
        val de = sentence(De, heaterOn = true, etaSec = 45)
        assertEquals(StatusTone.Heat, de.tone)
        assertEquals("Heizt auf ${c(190)} · noch ca. 45${UNIT_SPACE}s", de.text)
        assertEquals("Heating to ${c(190)} · about 45${UNIT_SPACE}s left", sentence(En, heaterOn = true, etaSec = 45).text)
        // Without an estimate (Venty, too little data) only the target
        assertEquals("Heizt auf ${c(190)}", sentence(De, heaterOn = true, current = null).text)
        assertEquals("Heizt auf ${c(190)} · aus in 9:05", sentence(De, heaterOn = true, offInSec = 545).text)
    }

    @Test
    fun numbersNeverBreakFromTheirUnit() {
        listOf(De, En).forEach { s ->
            val text = sentence(s, heaterOn = true, etaSec = 45).text
            assertFalse(Regex("\\d °").containsMatchIn(text), text)
            assertTrue(text.contains("190$UNIT_SPACE°C"), text)
        }
    }
}
