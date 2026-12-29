package sunny.app.sb.vapo.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.util.UNIT_SPACE

/** The short state line inside the dial (#58), every row of its table in both languages. */
class DialStateLineTest {

    /** A line with defaults for everything a case does not care about. */
    private fun line(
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
    ) = dialStateLine(SentenceInput(connected, heaterOn, pumpOn, ready, current, target, etaSec, pumpLeftSec, offInSec), s)

    @Test
    fun notConnected() {
        assertEquals("wird beim Verbinden gesetzt", line(De, connected = false).text)
        assertEquals("set when connected", line(En, connected = false, heaterOn = true).text)
        assertEquals(StatusTone.Neutral, line(De, connected = false).tone)
    }

    @Test
    fun heaterAndPumpAsInTheMockup() {
        val run = line(De, heaterOn = true, pumpOn = true, pumpLeftSec = 18)
        assertEquals(StatusTone.Mix, run.tone)
        assertEquals("Pumpe · noch 18${UNIT_SPACE}s", run.text)
        assertEquals("Pump · 18${UNIT_SPACE}s left", line(En, heaterOn = true, pumpOn = true, pumpLeftSec = 18).text)
        // Without a limit the pump just runs
        assertEquals("Pumpe läuft", line(De, heaterOn = true, pumpOn = true).text)
    }

    @Test
    fun pumpOnly() {
        val pump = line(De, pumpOn = true)
        assertEquals(StatusTone.Air, pump.tone)
        assertEquals("Pumpe · Heizung aus", pump.text)
        assertEquals("Pump · 5${UNIT_SPACE}s left · Heater off", line(En, pumpOn = true, pumpLeftSec = 5).text)
    }

    @Test
    fun heaterOff() {
        assertEquals("Heizung aus", line(De).text)
        assertEquals(StatusTone.Neutral, line(En).tone)
    }

    @Test
    fun ready() {
        val ready = line(De, heaterOn = true, ready = true, current = 190, offInSec = 270)
        assertEquals(StatusTone.Ready, ready.tone)
        assertEquals("bereit · aus in 4:30", ready.text)
        assertEquals("ready", line(En, heaterOn = true, ready = true, current = 190).text)
    }

    @Test
    fun cooling() {
        val cooling = line(De, heaterOn = true, current = 200, target = 180)
        assertEquals("kühlt ab …", cooling.text)
        assertTrue(cooling.cooling)
        assertEquals("cooling …", line(En, heaterOn = true, current = 200, target = 180).text)
    }

    @Test
    fun heatingAsInTheMockup() {
        val heating = line(De, heaterOn = true, etaSec = 60)
        assertEquals(StatusTone.Heat, heating.tone)
        assertEquals("ca. 1${UNIT_SPACE}min bis bereit", heating.text)
        assertEquals("about 45${UNIT_SPACE}s to ready", line(En, heaterOn = true, etaSec = 45).text)
        assertEquals("heizt auf", line(De, heaterOn = true).text)
        assertEquals("heating up", line(En, heaterOn = true).text)
    }
}
