package sunny.app.sb.vapo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.SignalLevel
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.device.offsetOf
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.dateParts
import sunny.app.sb.vapo.i18n.epochOfDate
import sunny.app.sb.vapo.i18n.formatDate
import sunny.app.sb.vapo.i18n.formatTimeOfDay
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.util.currentTimeMillis
import sunny.app.sb.vapo.util.withUnit

/*
 * The device overview of the redesign (concept #14, inbox/vapo-app#39): one list of the remembered
 * devices with a live status for the active one. Shown as a page when no device is active (start
 * screen) and as the "Devices" sheet behind the device chip on the control page.
 */

/** Whole calendar days from [at] to [now] in the phone's time zone (0 = the same day, 1 = yesterday). */
fun calendarDaysBetween(at: Long, now: Long): Int {
    val a = dateParts(at)
    val b = dateParts(now)
    val days = (epochOfDate(b.year, b.month, b.day) - epochOfDate(a.year, a.month, a.day)) / 86_400_000.0
    // Rounded: a day with a clock change is 23 or 25 hours long
    return days.roundToInt()
}

/** "zuletzt heute 20:41", "zuletzt gestern 18:02" or "zuletzt am 03.12.26" ("last seen …"). */
fun lastSeenText(at: Long, now: Long, s: Strings): String {
    val language = if (s === De) "de" else "en"
    return s.lastSeen(calendarDaysBetween(at, now), formatTimeOfDay(at), formatDate(at, language))
}

/**
 * The status line of a device that is not the active one: "getrennt · Akku 64 % · zuletzt heute
 * 20:41". Battery (Venty) and time only when known.
 *
 * The battery only for models that have one: up to v0.55.4 a switch from the Venty to the Volcano
 * could store the Venty's level on the Volcano (#17), and such a stored value must not show.
 */
fun idleDeviceLine(known: KnownDevice, now: Long, s: Strings): String = listOfNotNull(
    s.connection(ConnectionState.Disconnected),
    known.lastBatteryPercent?.takeIf { known.model.hasBattery }?.let { s.battery + " " + withUnit(it, "%") },
    known.lastConnectedAt?.let { lastSeenText(it, now, s) },
).joinToString(" · ")

/** The bars of a [SignalLevel]: the full three bars faint as a track, the reached ones on top. */
@Composable
fun SignalBars(level: SignalLevel, modifier: Modifier = Modifier, size: Dp = 20.dp) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.size(size)) {
        Icon(VapoIcons.SignalBars3, null, Modifier.size(size), tint = colors.onSurfaceVariant.copy(alpha = 0.3f))
        val reached = when (level) {
            SignalLevel.Good -> VapoIcons.SignalBars3
            SignalLevel.Medium -> VapoIcons.SignalBars2
            SignalLevel.Weak -> VapoIcons.SignalBars1
        }
        Icon(reached, null, Modifier.size(size), tint = colors.onSurface)
    }
}

/** The remembered devices, with [active] in front when it is not among them (demo), so it can be opened again. */
internal fun AppSettings.devicesWith(active: Vaporizer?): List<KnownDevice> =
    if (active != null && knownDevices.none { it.address == active.address })
        listOf(KnownDevice(active.address, active.name, active.model)) + knownDevices
    else knownDevices

/**
 * The remembered devices as one list group (concept "Geräte"): badge, name and a status line; the
 * active device carries a frame and a check mark, and while it is connected its live state sentence
 * and a thin temperature bar; the others a "connect" button. An active device that is not
 * remembered (demo) is listed first.
 *
 * @param onOpen a tap on a row or its "connect" button: connects the device, or shows the active one
 * @param onRename long press on a remembered device; null = not offered
 * @param onSettings the slider icon for the device sheet (start screen); null = no icon (sheet)
 */
@Composable
fun DevicesList(
    controller: VapoController,
    settings: AppSettings,
    onOpen: (FoundDevice) -> Unit,
    onRename: ((KnownDevice) -> Unit)? = null,
    onSettings: ((KnownDevice) -> Unit)? = null,
) {
    val s = strings
    val active by controller.activeDevice.collectAsState()
    val activeDevice = active
    val list = settings.devicesWith(activeDevice)
    val now = currentTimeMillis()
    val largeFont = LocalDensity.current.fontScale >= STACKED_FONT_SCALE
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    // With a large font or a narrow list (smallest desktop window, small phones) the actions move
    // under the text, so name and status keep the width (#117: at ~330 dp the status line got a
    // few pixels and broke after every letter)
    val stacked = largeFont || maxWidth < STACKED_LIST_WIDTH
    ListGroup {
        list.forEach { known ->
            val current = activeDevice?.takeIf { it.address == known.address }
            val remembered = settings.knownDevices.any { it.address == known.address }
            /** ✓ for the active device, otherwise "connect"; then the slider icon (start screen). */
            val actions: @Composable () -> Unit = {
                if (current != null)
                    Icon(VapoIcons.Check, s.currentDevice, tint = MaterialTheme.colorScheme.primary)
                else
                    FilledTonalButton(
                        onClick = { onOpen(known.toFound()) },
                        modifier = Modifier.heightIn(min = 36.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    ) { Text(s.connect) }
                if (onSettings != null)
                    IconAction(VapoIcons.Tune, s.deviceSettings, { onSettings(known) })
            }
            entry(
                onClick = { onOpen(known.toFound()) },
                onLongClick = if (remembered && onRename != null) ({ onRename(known) }) else null,
                outlined = current != null,
            ) {
                DeviceBadge(known, connected = current != null && current.connectionState.collectAsState().value == ConnectionState.Connected, size = 40.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        // A demo device next to the real one of the same model must be told apart
                        known.displayName(s) + if (DemoBlePlatform.isDemo(known.address)) s.demoSuffix else "",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = if (stacked) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (current != null)
                        ActiveDeviceStatus(current, controller, settings)
                    else
                        Text(idleDeviceLine(known, now, s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (stacked)
                        Row(Modifier.padding(top = Spacing.s), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            actions()
                        }
                }
                if (!stacked)
                    actions()
            }
        }
    }
    }
}

/**
 * Below this list width the device rows put their actions under the text: badge, "connect" and the
 * slider icon leave too little room for name and status. Phones of 392 dp and wider (list 360 dp)
 * keep the one-line row.
 */
private val STACKED_LIST_WIDTH = 360.dp

/**
 * Status of the active device in the list: "verbunden · " plus the live sentence and a thin bar of
 * the current temperature in the color of the state (heat, air, or both as a gradient); while not
 * connected just the connection state.
 */
@Composable
private fun ActiveDeviceStatus(device: Vaporizer, controller: VapoController, settings: AppSettings) {
    val s = strings
    val colors = MaterialTheme.colorScheme
    val status = VapoTheme.status
    val u = LocalTempUnit.current
    val conn by device.connectionState.collectAsState()
    val state by device.state.collectAsState()
    val connected = conn == ConnectionState.Connected
    val line: @Composable (String) -> Unit = { text ->
        Text(text, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (!connected) {
        line(s.connection(conn))
        return
    }
    val targetC = state.targetTemp
    if (targetC == null) {
        line(s.connection(conn))
        return
    }
    // The same sentence as on the control page (boost: the temperature it really heats to)
    val boostC = state.offsetOf(state.heatMode)
    val pumpLeft by controller.pumpAutoStopInSec.collectAsState()
    val heaterOffIn by controller.heaterOffInSec.collectAsState()
    val run = controller.workflowRunner.state.collectAsState().value as? RunState.Running
    val offIn = heaterOffIn ?: state.autoOffIn(settings.keepAlive, run)
    val eta = rememberHeatEta(state.heaterOn && !state.setpointReached, state.currentTemp, targetC + boostC)
    val sentence = controlSentence(
        SentenceInput(
            connected = true,
            heaterOn = state.heaterOn,
            pumpOn = state.pumpOn,
            ready = state.setpointReached,
            current = state.currentTemp?.let(u::whole),
            target = u.whole(targetC + boostC),
            etaSec = eta,
            pumpLeftSec = pumpLeft?.takeIf { state.pumpOn },
            offInSec = offIn,
        ),
        unit = u.symbol,
        s = s,
    )
    line(s.connection(conn) + " · " + sentence.text)
    // The Venty reports no current temperature: its bar shows the target once it is reached
    val shownC = state.currentTemp ?: targetC.takeIf { state.heaterOn && state.setpointReached }
    if (shownC != null) {
        val range = device.tempRange
        val fraction = ((shownC - range.start) / (range.endInclusive - range.start)).toFloat().coerceIn(0f, 1f)
        val look = dialLook(state.heaterOn, state.pumpOn, state.setpointReached)
        val fill: Brush = when (look.role) {
            DialRole.Off -> SolidColor(colors.onSurfaceVariant)
            DialRole.Heat -> SolidColor(status.heat.color)
            DialRole.Air -> SolidColor(status.air.color)
            DialRole.Mix -> Brush.horizontalGradient(listOf(status.heat.color, status.air.color))
        }
        val shape = RoundedCornerShape(50)
        Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(6.dp).clip(shape).background(colors.surfaceContainerHighest)) {
            Box(Modifier.fillMaxWidth(fraction).height(6.dp).clip(shape).background(fill))
        }
    }
}

/**
 * The device chip of the control page's head (concept #14): device sign, a dot in the "ready"
 * color while connected, the device's name (Venty with its battery) and a down arrow. A tap opens
 * the "Devices" sheet; prepared for several devices later (#32).
 */
@Composable
fun DeviceChip(device: Vaporizer, label: String, conn: ConnectionState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val s = strings
    val colors = MaterialTheme.colorScheme
    val state by device.state.collectAsState()
    val connected = conn == ConnectionState.Connected
    val battery = state.batteryPercent?.takeIf { connected }
    val text = if (battery != null) label + " · " + withUnit(battery, "%") else label
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 40.dp).semantics { contentDescription = s.switchDevice + ": " + text + ", " + s.connection(conn) },
        shape = RoundedCornerShape(VapoTheme.shapes.small),
        color = colors.surfaceContainerHigh,
    ) {
        Row(
            Modifier.padding(start = 10.dp, end = 12.dp).heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Icon(if (device.model == DeviceModel.Venty) VapoIcons.VentyDevice else VapoIcons.VolcanoDevice, null, Modifier.size(20.dp))
            // Green only for a live connection (status role "ready"); words in the connection line below
            Box(Modifier.size(8.dp).background(if (connected) VapoTheme.status.ready.color else colors.outline, CircleShape))
            Text(
                text,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(VapoIcons.ExpandMore, null, Modifier.size(20.dp))
        }
    }
}

/**
 * The "Devices" sheet behind the device chip: the list, then "+ add device" and "disconnect".
 * Picking another device switches to it (the previous one is disconnected, only one is active for
 * now). "Disconnect" moved here from the control page's head, so the chip has room for the name.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun DevicesSheet(
    controller: VapoController,
    settings: AppSettings,
    onOpen: (FoundDevice) -> Unit,
    onAddDevice: () -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    val s = strings
    // A short sheet: open it fully, so "disconnect" is not hidden below the half height
    val sheetState = rememberPageSheetState(full = true)
    ModalBottomSheet(sheetMaxWidth = Dp.Unspecified, onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            Text(s.devicesTitle, style = MaterialTheme.typography.titleLarge)
            DevicesList(controller, settings, onOpen = onOpen)
            AddDeviceButton(onAddDevice)
            OutlinedButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                IconLabel(VapoIcons.LinkOff, s.disconnect)
            }
        }
    }
}

/**
 * Seconds until the device switches its heater off by itself, null = it is off, or the app keeps it on ([keepAlive]), which it
 * does not while the workflow [run] waits for the user.
 */
internal fun VaporizerState.autoOffIn(keepAlive: Boolean, run: RunState.Running?): Int? =
    autoOffRemainingSec?.takeIf { heaterOn && it > 0 && (!keepAlive || run?.waitsForUser == true) }

/** "+ Gerät hinzufügen" as a tonal button over the full width (sheet and start screen). */
@Composable
fun AddDeviceButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledTonalButton(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        IconLabel(VapoIcons.Add, strings.addDeviceTitle)
    }
}

/** A remembered device as a connect target (connected by address, without scanning). */
fun KnownDevice.toFound() = FoundDevice(address = address, name = name, rssi = 0, model = model)
