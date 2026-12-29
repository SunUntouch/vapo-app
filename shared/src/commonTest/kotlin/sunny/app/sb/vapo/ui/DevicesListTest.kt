package sunny.app.sb.vapo.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import sunny.app.sb.vapo.app.SignalLevel
import sunny.app.sb.vapo.app.signalLevel
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.i18n.epochOfDate
import sunny.app.sb.vapo.settings.KnownDevice

/** The facts of the device list (#39): signal in words and the "last seen" line. */
class DevicesListTest {

    @Test
    fun signalLevelsFollowTheThresholds() {
        assertEquals(SignalLevel.Good, signalLevel(-40))
        assertEquals(SignalLevel.Good, signalLevel(-65))
        assertEquals(SignalLevel.Medium, signalLevel(-66))
        assertEquals(SignalLevel.Medium, signalLevel(-80))
        assertEquals(SignalLevel.Weak, signalLevel(-81))
        assertEquals("Signal gut", De.signal(SignalLevel.Good))
        assertEquals("Signal weak", En.signal(SignalLevel.Weak))
    }

    @Test
    fun calendarDaysCountDatesNotHours() {
        val evening = epochOfDate(2026, 12, 5) + 23 * HOUR
        val morning = epochOfDate(2026, 12, 6) + 1 * HOUR
        // Two hours apart, but yesterday
        assertEquals(1, calendarDaysBetween(evening, morning))
        assertEquals(0, calendarDaysBetween(morning, morning + 20 * HOUR))
        // Across the end of daylight saving time (25-hour day in Europe)
        assertEquals(2, calendarDaysBetween(epochOfDate(2026, 10, 24) + 12 * HOUR, epochOfDate(2026, 10, 26) + 12 * HOUR))
    }

    @Test
    fun idleLineNamesBatteryAndLastSeen() {
        val now = epochOfDate(2026, 12, 6) + 21 * HOUR
        val seen = epochOfDate(2026, 12, 6) + 20 * HOUR + 41 * MINUTE
        val venty = KnownDevice("AA", "S&B VY1AB2CD", DeviceModel.Venty, lastConnectedAt = seen, lastBatteryPercent = 64)
        assertEquals("getrennt · Akku 64 % · zuletzt heute 20:41", idleDeviceLine(venty, now, De))
        // Nothing known yet: only the state
        assertEquals("disconnected", idleDeviceLine(KnownDevice("BB", "S&B VOLCANO H", DeviceModel.VolcanoHybrid), now, En))
        // A battery level stored on the Volcano by the old device-switch race (#17) stays hidden
        assertEquals("disconnected", idleDeviceLine(KnownDevice("BB", "S&B VOLCANO H", DeviceModel.VolcanoHybrid, lastBatteryPercent = 54), now, En))
        assertEquals("getrennt · zuletzt gestern 20:41", idleDeviceLine(venty.copy(lastBatteryPercent = null), now + 24 * HOUR, De))
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
    }
}
