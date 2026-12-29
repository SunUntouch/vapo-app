package sunny.app.sb.vapo.ui

import sunny.app.sb.vapo.ui.theme.parseHexColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.selection.selectableGroup
import sunny.app.sb.vapo.settings.BadgeIcon
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import sunny.app.sb.vapo.ble.ConnectionState
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.ui.theme.Spacing

/**
 * Start screen when devices were connected before: the "Devices" list (concept #14, issue #39) with
 * the remembered devices (most recently used first) and the live state of the active one. A tap
 * connects directly by address, without scanning. Each row has the slider icon (device sheet, usable
 * without a connection, with edit and forget); a long press edits name and badge. New devices are
 * added via [onAddDevice] (the scan).
 */
@Composable
fun HomeScreen(
    controller: VapoController,
    settingsRepo: SettingsRepository,
    onAddDevice: () -> Unit,
    /** Opens a device: connects it, or just shows the control page if it is the active one. */
    onOpen: (FoundDevice) -> Unit,
    /** Opens the app settings page. */
    onOpenMenu: () -> Unit,
) {
    val s = strings
    val settings by settingsRepo.settings.collectAsState()
    // The active device (still connected when the user came back with "back") is marked
    val active by controller.activeDevice.collectAsState()
    val activeConn = active?.connectionState?.collectAsState()?.value
    /** Address of the device whose ⚙ sheet is open, null = closed. */
    var sheetFor by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmForget by rememberSaveable { mutableStateOf<String?>(null) }
    /** Address of the device being renamed, null = dialog closed. */
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }

    // An active device that is not remembered (demo) also gets a card, so it can be reopened
    val activeDevice = active
    val list = settings.devicesWith(activeDevice)

    Column(Modifier.fillMaxSize().steam(settings.steamAnimation, strengthPercent = settings.steamStrength).padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        VapoTopBar(s.devicesTitle, Modifier.bleed(16.dp)) {
            IconAction(VapoIcons.Settings, s.appSettings, onOpenMenu, size = 26.dp)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            DevicesList(
                controller, settings,
                onOpen = onOpen,
                onRename = { renaming = it.address },
                onSettings = { sheetFor = it.address },
            )
            AddDeviceButton(onAddDevice)
        }
    }

    settings.knownDevices.firstOrNull { it.address == confirmForget }?.let { known ->
        AppDialog(
            onDismissRequest = { confirmForget = null },
            title = { Text(known.displayName(s)) },
            text = { Text(s.reallyForget) },
            confirmButton = {
                TextButton(onClick = {
                    settingsRepo.update { st -> st.copy(knownDevices = st.knownDevices.filterNot { it.address == known.address }) }
                    confirmForget = null
                    sheetFor = null
                }) { Text(s.forget) }
            },
            dismissButton = { TextButton(onClick = { confirmForget = null }) { Text(s.cancel) } },
        )
    }

    settings.knownDevices.firstOrNull { it.address == renaming }?.let { known ->
        RenameDialog(
            known = known,
            onSave = { edited ->
                settingsRepo.update { st ->
                    st.copy(knownDevices = st.knownDevices.map { if (it.address == known.address) edited else it })
                }
                renaming = null
            },
            onDismiss = { renaming = null },
        )
    }

    val open = list.firstOrNull { it.address == sheetFor }
    if (open != null) {
        DeviceSettingsSheet(
            model = open.model,
            name = open.customName?.takeIf { it.isNotBlank() } ?: open.name,
            // The active device's sheet shows its real settings and info
            device = activeDevice?.takeIf { it.address == open.address },
            controller = controller,
            settings = settings,
            onUpdateSettings = settingsRepo::update,
            onDismiss = { sheetFor = null },
            header = {
                val edit = @Composable {
                    if (settings.knownDevices.any { it.address == open.address })
                        TextButton(onClick = { renaming = open.address }) { IconLabel(VapoIcons.Edit, s.edit) }
                }
                // With a large font the button goes below: next to it the name broke in the middle of a word
                val stacked = LocalDensity.current.fontScale >= STACKED_FONT_SCALE
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DeviceBadge(open, connected = activeDevice?.address == open.address && activeConn == ConnectionState.Connected, size = 52.dp)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(open.displayName(s), style = MaterialTheme.typography.titleLarge)
                            Text(open.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!stacked)
                            edit()
                    }
                    if (stacked)
                        edit()
                }
            },
            onForget = if (settings.knownDevices.any { it.address == open.address }) ({ confirmForget = open.address }) else null,
        )
    }
}

/**
 * Edits a remembered device: own name ("model name" clears it), badge symbol and badge color, with
 * a live preview of the badge on top.
 */
@Composable
internal fun RenameDialog(known: KnownDevice, onSave: (KnownDevice) -> Unit, onDismiss: () -> Unit) {
    val s = strings
    var text by rememberSaveable { mutableStateOf(known.customName.orEmpty()) }
    var icon by rememberSaveable { mutableStateOf(known.badgeIcon.resolve(known.model)) }
    var color by rememberSaveable { mutableStateOf(known.badgeColor) }
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    if (pickerOpen) {
        val primary = MaterialTheme.colorScheme.primary
        ColorPickerDialog((color?.let { parseHexColor(it, primary) } ?: primary).toArgb(), onPick = { color = argbToHex(it); pickerOpen = false }, onDismiss = { pickerOpen = false })
    }
    val draft = known.copy(customName = text.trim().ifBlank { null }, badgeIcon = icon, badgeColor = color)
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.editDevice) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DeviceBadge(draft, connected = false, size = 56.dp)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(draft.displayName(s), style = MaterialTheme.typography.titleMedium)
                        Text("${known.name} · ${known.address}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(40) },
                    placeholder = { Text(s.modelName(known.model)) },
                    label = { Text(s.renameHint) },
                    singleLine = true,
                    // ✕ clears the own name, so the model name is used again
                    trailingIcon = if (text.isNotEmpty()) ({ IconAction(VapoIcons.Close, s.clearText, { text = "" }) }) else null,
                )
                Text(s.badgeSymbol, style = MaterialTheme.typography.titleSmall)
                // All symbols at a glance, wrapped into rows
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(CELL_GAP),
                    verticalArrangement = Arrangement.spacedBy(CELL_GAP),
                ) {
                    BadgeIcon.entries.filter { it != BadgeIcon.Auto }.forEach { option ->
                        BadgeCell(option == icon, s.badgeIconName(option), { icon = option }) {
                            DeviceBadge(known.model, option, color, draft.badgeLetters(s), connected = false, size = 40.dp)
                        }
                    }
                }
                Text(s.badgeColor, style = MaterialTheme.typography.titleSmall)
                // Two full rows like the symbols: default, 8 colors, and the own color (color wheel)
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(CELL_GAP),
                    verticalArrangement = Arrangement.spacedBy(CELL_GAP),
                ) {
                    BadgeCell(color == null, s.badgeDefaultColor, { color = null }) {
                        // The default look: the badge in the theme colors
                        DeviceBadge(known.model, icon, null, draft.badgeLetters(s), connected = false, size = 40.dp)
                    }
                    BADGE_COLORS.forEach { hex ->
                        BadgeCell(color == hex, s.colorName(hex), { color = hex }) {
                            Box(Modifier.size(40.dp).clip(CircleShape).background(parseHexColor(hex)))
                        }
                    }
                    val own = color?.takeIf { it !in BADGE_COLORS }
                    BadgeCell(own != null, s.ownColor, { pickerOpen = true }) {
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).background(
                                if (own != null) androidx.compose.ui.graphics.SolidColor(parseHexColor(own))
                                else androidx.compose.ui.graphics.Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)),
                            ),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(draft) }) { Text(s.save) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } },
    )
}

/** Room between two cells of the symbols and colors, which touch the size of a finger already. */
private val CELL_GAP = 2.dp

/** One symbol or color to choose for a badge; selected = a ring. [label] is what screen readers say. */
@Composable
private fun BadgeCell(selected: Boolean, label: String, onClick: () -> Unit, content: @Composable () -> Unit) =
    PictureChoice(selected, label, onClick, Modifier.border(if (selected) 3.dp else 0.dp, MaterialTheme.colorScheme.secondary, CircleShape), content = content)
