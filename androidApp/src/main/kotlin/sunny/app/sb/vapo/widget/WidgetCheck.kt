package sunny.app.sb.vapo.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import sunny.app.sb.vapo.app.WidgetCheckStep
import sunny.app.sb.vapo.app.WidgetCheckTimer
import sunny.app.sb.vapo.logFailure

/**
 * Has the widgets drawn again when the process ended while they showed a live device (inbox/vapo-app#148): the system
 * keeps the last picture, so a widget went on saying "connected, 185 °C". While a device is active, an alarm is always
 * set a few minutes ahead and moved on by every update. Once the process is gone nobody moves it: it goes off, starts the
 * process, and the widgets show "not connected". It never wakes the phone (nobody sees a widget with the display off).
 */
internal object WidgetCheck {
    private val timer = WidgetCheckTimer()

    /** Called after every update of the widgets; [live] = they show an active device. */
    fun follow(context: Context, live: Boolean) {
        val now = SystemClock.elapsedRealtime()
        when (timer.update(live, now)) {
            WidgetCheckStep.Set -> logFailure("Widget check") {
                alarms(context).set(AlarmManager.ELAPSED_REALTIME, now + WidgetCheckTimer.CHECK_AFTER_MS, intent(context))
            }
            WidgetCheckStep.Cancel -> alarms(context).cancel(intent(context))
            WidgetCheckStep.Keep -> Unit
        }
    }

    private fun alarms(context: Context) = context.getSystemService(AlarmManager::class.java)

    private fun intent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, WidgetPinReceiver::class.java).setAction(WidgetPinReceiver.ACTION_CHECK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
