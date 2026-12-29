package sunny.app.sb.vapo.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import sunny.app.sb.vapo.SystemBarIcons
import sunny.app.sb.vapo.VapoApplication
import sunny.app.sb.vapo.whenReady
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.sim.widgetDeviceChoices
import sunny.app.sb.vapo.ui.VapoTheme
import sunny.app.sb.vapo.ui.WidgetDeviceChoice

/**
 * Asked by the launcher when a **favorites** widget is placed (and when it is reconfigured): which
 * device it shows, "the active device" or one remembered device. The choice is stored in
 * AppSettings.widgetDevices; leaving without a choice cancels placing the widget. (The control
 * widget needs no setup; it starts with "choose device", see WidgetDeviceActivity.)
 */
class WidgetConfigActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // Without a choice the launcher removes the widget again
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        // Exported for APPWIDGET_CONFIGURE, so any app could start it with any id: only an id of one of
        // our widgets is set up (placing and "reconfigure" both pass a widget already bound to us;
        // the system returns no info for another app's widget, inbox/vapo-app#84)
        val ours = id != AppWidgetManager.INVALID_APPWIDGET_ID &&
            AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.packageName == packageName
        if (!ours) {
            finish()
            return
        }
        val app = application as VapoApplication

        fun choose(address: String?) {
            VapoWidgets.bind(this, id, address)
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
            finish()
        }

        enableEdgeToEdge()
        setContent {
            val settings by app.settings.settings.collectAsState()
            SystemBarIcons(settings.theme)
            val s = stringsFor(settings.language)
            VapoTheme(settings.theme, null) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    WidgetDeviceChoice(settings.widgetDeviceChoices(), s, ::choose, Modifier.safeDrawingPadding())
                }
            }
        }
    }
}

/**
 * Called by the launcher after a widget placed from the app was added (binds it to the device given
 * there, or leaves it unbound), by the lock of a bound control widget ([ACTION_UNBIND]) and by the alarm
 * that checks the widgets ([ACTION_CHECK]).
 */
class WidgetPinReceiver : BroadcastReceiver() {
    // The data has to be loaded first: a change before that would be stored on top of the defaults
    override fun onReceive(context: Context, intent: Intent) =
        whenReady(context.applicationContext as VapoApplication) { execute(context, intent) }

    private fun execute(context: Context, intent: Intent) {
        if (intent.action == ACTION_CHECK) {
            VapoWidgets.updateAll(context)
            return
        }
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID)
            return
        // The lock in a bound widget unbinds it; a pinned widget gets the device chosen in the app
        if (intent.action == ACTION_UNBIND)
            VapoWidgets.bind(context, id, null)
        else
            VapoWidgets.bind(context, id, intent.getStringExtra(EXTRA_ADDRESS))
    }

    companion object {
        const val EXTRA_ADDRESS = "address"
        const val ACTION_UNBIND = "sunny.app.sb.vapo.widget.UNBIND"

        /** Draw the widgets again, see [WidgetCheck]. */
        const val ACTION_CHECK = "sunny.app.sb.vapo.widget.CHECK"
    }
}
