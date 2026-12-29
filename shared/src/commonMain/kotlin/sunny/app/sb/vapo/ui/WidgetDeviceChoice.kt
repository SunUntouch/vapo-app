package sunny.app.sb.vapo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.sim.DemoBlePlatform

/**
 * Which device a favorites widget shows: the active one (null) or one of [devices]. A page of its own, shown by the
 * launcher while the widget is placed, so it scrolls when the devices do not fit.
 */
@Composable
fun WidgetDeviceChoice(devices: List<KnownDevice>, s: Strings, onChoose: (address: String?) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(s.widgetChooseDevice, style = MaterialTheme.typography.headlineSmall)
        Option(s.widgetFollowActive, s.widgetFollowActiveHint) { onChoose(null) }
        // Remembered devices, plus the demo devices while they are switched on
        devices.forEach { known ->
            val demo = if (DemoBlePlatform.isDemo(known.address)) s.demoSuffix else ""
            Option(known.displayName(s) + demo, "${known.name} · ${known.address}") { onChoose(known.address) }
        }
    }
}

@Composable
private fun Option(title: String, subtitle: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
