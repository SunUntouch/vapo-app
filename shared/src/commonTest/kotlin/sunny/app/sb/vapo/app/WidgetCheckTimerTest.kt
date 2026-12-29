package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The alarm that has widgets drawn again after the process ended (inbox/vapo-app#148). */
class WidgetCheckTimerTest {
    private val timer = WidgetCheckTimer()

    @Test
    fun whileADeviceIsActiveAnAlarmIsAlwaysAhead() {
        var alarmAt: Long? = null
        var calls = 0
        // Drawn every second for an hour
        for (now in 0L..3_600_000L step 1_000L) {
            alarmAt?.let { assertTrue(it > now, "the alarm went off although the app runs") }
            when (timer.update(live = true, now)) {
                WidgetCheckStep.Set -> { alarmAt = now + WidgetCheckTimer.CHECK_AFTER_MS; calls++ }
                WidgetCheckStep.Keep -> Unit
                WidgetCheckStep.Cancel -> error("cancelled while live")
            }
            assertTrue(alarmAt != null && alarmAt <= now + WidgetCheckTimer.CHECK_AFTER_MS)
        }
        assertEquals(61, calls, "about once per minute")
    }

    @Test
    fun withoutADeviceItIsCancelledOnce() {
        assertEquals(WidgetCheckStep.Cancel, timer.update(live = false, 0), "an earlier process may have left one")
        assertEquals(WidgetCheckStep.Keep, timer.update(live = false, 1_000))
        assertEquals(WidgetCheckStep.Set, timer.update(live = true, 2_000))
        assertEquals(WidgetCheckStep.Cancel, timer.update(live = false, 3_000))
        assertEquals(WidgetCheckStep.Set, timer.update(live = true, 4_000), "set anew, also within the minute")
    }
}
