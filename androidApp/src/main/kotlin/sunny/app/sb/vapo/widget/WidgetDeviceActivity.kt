package sunny.app.sb.vapo.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import sunny.app.sb.vapo.MainActivity
import sunny.app.sb.vapo.VapoApplication
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.service.ControlActionReceiver
import sunny.app.sb.vapo.service.ControlNotification
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.sim.widgetDeviceChoices
import sunny.app.sb.vapo.ui.DeviceBadge
import sunny.app.sb.vapo.ui.VapoTheme

/**
 * "Choose device" of an unbound control widget: a small dialog over the home screen with the
 * remembered devices. A tap binds the widget to that device (lock closed) and connects it, without
 * opening the app. Tapping outside closes it without a change.
 */
class WidgetDeviceActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val app = application as VapoApplication

        fun choose(address: String) {
            VapoWidgets.bind(this, id, address)
            // Same path as the widget's connect button (also starts the background service)
            sendBroadcast(
                Intent(this, ControlActionReceiver::class.java)
                    .setAction(ControlNotification.ACTION_CONNECT_DEVICE)
                    .putExtra(ControlNotification.EXTRA_SOURCE, ControlNotification.SOURCE_WIDGET)
                    .putExtra(ControlNotification.EXTRA_ADDRESS, address),
            )
            finish()
        }

        setContent {
            val settings by app.settings.settings.collectAsState()
            val s = stringsFor(settings.language)
            VapoTheme(settings.theme, null) {
                Dialog(onDismissRequest = { finish() }) {
                    Card {
                        Column(
                            Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(s.widgetChooseTitle, style = MaterialTheme.typography.titleLarge)
                            Text(s.widgetChooseHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            // Remembered devices, plus the demo devices while they are switched on
                            val choices = settings.widgetDeviceChoices()
                            if (choices.isEmpty()) {
                                Text(s.widgetNoKnownDevice)
                                TextButton(onClick = {
                                    startActivity(Intent(this@WidgetDeviceActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    finish()
                                }) { Text(s.widgetOpenApp) }
                            }
                            choices.forEach { known ->
                                val demo = if (DemoBlePlatform.isDemo(known.address)) s.demoSuffix else ""
                                Card(Modifier.fillMaxWidth().clickable { choose(known.address) }) {
                                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        DeviceBadge(known, connected = false, size = 40.dp)
                                        Column {
                                            Text(known.displayName(s) + demo, style = MaterialTheme.typography.titleMedium)
                                            Text(known.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                            TextButton(onClick = { finish() }, modifier = Modifier.align(Alignment.End)) { Text(s.cancel) }
                        }
                    }
                }
            }
        }
    }
}
