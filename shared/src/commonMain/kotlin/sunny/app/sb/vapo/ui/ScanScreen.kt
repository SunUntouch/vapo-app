package sunny.app.sb.vapo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.i18n.APP_NAME
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.signalLevel
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.ui.tour.LocalTourTargets
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.ui.tour.tourTarget

/**
 * Device search. Starts a scan (15 s) automatically when opened and lists all recognized
 * Storz & Bickel devices; a tap connects. At the bottom the demo devices can be switched on.
 */
@Composable
fun ScanScreen(
    controller: VapoController,
    settingsRepo: SettingsRepository,
    modifier: Modifier = Modifier,
    /** Shown when opened from the start screen ("+ add device"); null = first start, no way back. */
    onBack: (() -> Unit)? = null,
    /** What a tap on a found device does (default: connect). */
    onConnect: (FoundDevice) -> Unit = controller::connect,
    /** Opens the app menu; shown on the first start, when there is no overview yet. */
    onOpenMenu: (() -> Unit)? = null,
) {
    val s = strings
    val devices by controller.foundDevices.collectAsState()
    val scanning by controller.scanning.collectAsState()
    val settings by settingsRepo.settings.collectAsState()

    LaunchedEffect(Unit) { controller.startScan() }

    Column(modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        VapoTopBar(
            if (onBack != null) s.addDeviceTitle else APP_NAME,
            Modifier.bleed(16.dp),
            onBack = onBack?.let { back -> { controller.stopScan(); back() } },
        ) {
            if (onOpenMenu != null)
                IconAction(VapoIcons.Settings, s.appSettings, onOpenMenu, size = 26.dp)
        }
        Text(s.scanHint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (scanning) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.padding(start = 12.dp))
                Text(s.scanning, Modifier.weight(1f))
                OutlinedButton(onClick = controller::stopScan, modifier = Modifier.behindTour()) { Text(s.stop) }
            } else {
                Text(s.devicesFound(devices.size), Modifier.weight(1f))
                Button(onClick = { controller.startScan() }, modifier = Modifier.behindTour()) { Text(s.searchAgain) }
            }
        }
        Spacer(Modifier.height(16.dp))

        // The tour points at the demo Volcano, which may stand below real devices
        val listState = rememberLazyListState()
        val demo = devices.indexOfFirst { it.address == DemoBlePlatform.VOLCANO_ADDRESS }
        val tourWaits = LocalTourTargets.current?.focused == TutorialTargets.DEMO_DEVICE && demo >= 0
        LaunchedEffect(tourWaits, demo) {
            if (tourWaits)
                listState.scrollToItem(demo)
        }
        LazyColumn(Modifier.weight(1f), listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(devices, key = { it.address }) { dev ->
                // A device found again shows its own badge and name
                DeviceRow(
                    dev,
                    settings.knownDevices.firstOrNull { it.address == dev.address },
                    // The tour points at the demo Volcano
                    if (dev.address == DemoBlePlatform.VOLCANO_ADDRESS) Modifier.tourTarget(TutorialTargets.DEMO_DEVICE) else Modifier,
                ) { onConnect(dev) }
            }
        }

        SwitchRow(
            label = s.demoDevices,
            hint = s.demoDevicesHint,
            checked = settings.demoDevices,
            onChange = { on ->
                settingsRepo.update { it.copy(demoDevices = on) }
                controller.rescan()
            },
        )
    }
}

/**
 * One found device (concept C9): its badge, model (or own name) and advertising name, and the signal
 * in words with bars instead of raw dBm.
 */
@Composable
@Suppress("LambdaParameterEventTrailing") // private row, the click reads well as trailing lambda
private fun DeviceRow(dev: FoundDevice, known: KnownDevice?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val s = strings
    val level = signalLevel(dev.rssi)
    // From 150 % font size the signal moves under the text, so names do not break mid-word
    val stacked = LocalDensity.current.fontScale >= STACKED_FONT_SCALE
    Card(Modifier.behindTour().then(modifier).fillMaxWidth().clickable(onClick = onClick), colors = vapoCardColors()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            DeviceBadge(known ?: KnownDevice(dev.address, dev.name, dev.model), connected = false, size = 40.dp)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(
                    (known?.displayName(s) ?: s.modelName(dev.model)) + if (DemoBlePlatform.isDemo(dev.address)) s.demoSuffix else "",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    "${dev.name} · ${dev.address}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (stacked)
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        SignalBars(level)
                        Text(
                            s.signal(level),
                            Modifier.padding(start = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
            }
            if (!stacked)
                Column(Modifier.padding(start = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    SignalBars(level)
                    Text(s.signal(level), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
        }
    }
}
