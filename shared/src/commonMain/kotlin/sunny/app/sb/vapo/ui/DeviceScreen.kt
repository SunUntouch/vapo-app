package sunny.app.sb.vapo.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalDensity
import sunny.app.sb.vapo.ui.theme.Spacing
import androidx.compose.ui.unit.Dp
import sunny.app.sb.vapo.settings.withScreenOn
import sunny.app.sb.vapo.settings.screenOnMode
import sunny.app.sb.vapo.settings.ScreenOnMode
import sunny.app.sb.vapo.settings.deviceLabel
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.conflate
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.gestures.scrollBy
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.settings.ControlTab
import kotlin.math.roundToInt
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.offsetOf
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.device.DeviceInfo
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.DeviceSettings
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.util.formatDuration
import sunny.app.sb.vapo.util.withUnit
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.WorkflowRepository
import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.ui.tour.TourSlot
import sunny.app.sb.vapo.ui.tour.tourTarget

/**
 * Control page for a connected device.
 *
 * Layout (portrait, design system #35): header (with ⚙) → connection, due maintenance → status
 * sentence → dial → target temperature (stepper) → quick select → heat mode (Venty) → heater and
 * pump toggles → activity (Volcano: balloon / hose / workflows; Venty: workflows) → this session.
 * With a large font or a low window the dial becomes a bar ([rememberUseBarLayout]); in landscape
 * the header, the sentence and the dial or bar stay on the left, everything else is on the right.
 *
 * Device settings and device info live in a bottom sheet behind the ⚙ button, so the page only
 * holds what is needed during use.
 * Controls are shown or hidden based on [Vaporizer.capabilities], so the same page serves the
 * Volcano and the Venty. All actions go through [VapoController.command].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ComposableParamOrder") // the current order reads better, callers name their arguments
fun DeviceScreen(
    device: Vaporizer,
    controller: VapoController,
    workflows: WorkflowRepository,
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit = {},
    modifier: Modifier = Modifier,
    /** Starts a voice command; null = voice control off or not available. */
    onVoice: (() -> Unit)? = null,
    /** Temperature course of the running session; null = no history on this platform. */
    history: sunny.app.sb.vapo.history.SessionRecorder? = null,
    onOpenHistory: () -> Unit = {},
    /** Opens the app settings page (⚙ in the head; the slider icon opens the device sheet). */
    onOpenAppSettings: () -> Unit = {},
    /** Opens the "Devices" sheet (the device chip in the head). */
    onOpenDevices: () -> Unit = {},
    /** Opens the remote control sheet of the running workflow (the button under the dial, #52). */
    onOpenRemote: () -> Unit = {},
    /** Opens the balloons ([BalloonSheetHost]). */
    onManageBalloons: () -> Unit = {},
) {
    val s = strings
    val conn by device.connectionState.collectAsState()
    val state by device.state.collectAsState()
    /** The sheet of one device: another one that becomes active meanwhile must not appear in it. */
    var showSheet by rememberSaveable(device.address) { mutableStateOf(false) }
    /** Here and not in the card: in landscape the card is built in another place, and what it keeps is gone then. */
    var showHose by rememberSaveable { mutableStateOf(false) }

    // The full page is shown right away; controls that need the device are disabled until it
    // is connected, everything else (target temperature, settings) already works.
    val connected = conn == ConnectionState.Connected
    val heaterOffIn by controller.heaterOffInSec.collectAsState()
    // Volcano: balloon, hose and workflows as tabs of one card; Venty: heat modes and its own workflow card
    val tabs = Capability.Pump in device.capabilities
    // Landscape: header and dial on the left, the cards on the right
    val wide = isWideLayout()
    // A running workflow locks the controls (#54); "unlock" allows changes until the run ends
    val run = controller.workflowRunner.state.collectAsState().value as? RunState.Running
    val startedRuns by controller.workflowRunner.startedRuns.collectAsState()
    /** For this run only: the next one starts locked. */
    var unlocked by rememberSaveable(startedRuns) { mutableStateOf(false) }
    val locked = run != null && !unlocked
    /** Controls that change the device: only connected and not locked. */
    val controlsEnabled = connected && !locked
    // The workflow start in the gap of the dial (#52), null = switched off
    val allWorkflows by workflows.workflows.collectAsState()
    val ring = if (settings.ringStart)
        RingStart.of(
            allWorkflows.filter { it.isCompatibleWith(device) },
            run, s.modelName(device.model), connected, controller, onOpenRemote,
            // The button in the gap wears the dial's colors (#58 phone test)
            look = dialLook(state.heaterOn, state.pumpOn, state.setpointReached),
        )
    else null

    // The target, in the display unit; only the command converts back to °C. Without a connection it
    // can already be chosen: it is kept as a preset and sent on connect. Right after connecting the
    // device's values are not read yet; the preset (or the default) stays, so the page does not jump.
    val u = LocalTempUnit.current
    val preset by controller.presetTarget.collectAsState()
    val targetC = (if (connected) state.targetTemp ?: preset else preset ?: state.targetTemp) ?: DEFAULT_TARGET
    val range = device.tempRange
    val shownRange = u.wholeRange(range)
    // Stepper, quick select and ring change a pending value, sent conflated
    val target = rememberLiveValue(u.whole(targetC)) { v -> controller.setTargetNow(u.toC(v.toDouble())) }
    // Shared by the round switches, the big ones and the tap in the middle of the dial
    val switches = key(device.address) { rememberDeviceSwitches(state, controller) }
    // The app's own delayed switch-off comes first, then the device's auto-off
    val offIn = heaterOffIn ?: state.autoOffIn(settings.keepAlive, run)
    /** The device name with its buttons: on top, or (landscape) fixed above the dial. */
    val header: @Composable () -> Unit = {
        Header(
            device, settings.deviceLabel(device.address, device.model, strings), conn,
            onDevices = onOpenDevices,
            onSettings = { showSheet = true },
            onAppSettings = onOpenAppSettings,
            onVoice = onVoice,
            screenOn = settings.screenOnMode.takeIf { !LocalOnPc.current },
            onScreenOn = { mode -> onUpdateSettings { it.withScreenOn(mode) } },
        )
    }
    /** Connection and due maintenance: below the name, or (landscape) above the cards. */
    val top: @Composable () -> Unit = {
        // A live connection is the dot in the device chip already (#58): the line only while it is not there
        if (!connected)
            ConnectionIndicator(conn, controller)
        // Due maintenance (optional): right under the connection, with "done"
        MaintenanceDueCard(device.address, settings, onUpdateSettings)
    }
    // Optional steam behind the page while the heater is on, denser and faster while pumping
    val steam = Modifier.steam(settings.steamOnControl && state.heaterOn, intensity = if (state.pumpOn) PUMP_STEAM else 1f, strengthPercent = settings.steamStrength)
    TwoPane(wide, modifier.then(steam), leftTop = header, left = {
        if (!wide) {
            header()
            top()
        }
        // The round dial with the state inside (or the bar with a large font / too little room)
        // Heater and pump as round buttons next to the gap (#56), replacing the big switches below
        // Per device: a drag that is still going on when the device changes must not set the other one's target
        key(device.address) {
            TemperatureSection(state, controller, target, shownRange, connected, offIn, ring, locked, switches, settings.dialToggles, withPump = tabs)
        }
    }, right = {
        if (wide)
            top()
        if (run != null)
            RunLockNotice(unlocked, onUnlockChange = { unlocked = it })
        TargetControls(target, shownRange, settings.quickTemps.filter { it in range }, enabled = !locked)
        if (Capability.BoostModes in device.capabilities)
            HeatModeChoice(state, controller, controlsEnabled)
        if (!settings.dialToggles)
            DeviceToggles(switches, controlsEnabled, withPump = tabs)
        // Activity: balloon / hose (Volcano). The workflows start from the dial (#52); their own tab
        // and the Venty's workflow card repeated it and fell away with #58
        if (tabs)
            ModeCard(controller, controlsEnabled, settings, onUpdateSettings, onManageBalloons, onHoseSettings = { showHose = true })
        if (history != null && settings.history.showCard)
            HistoryCard(history, settings.history, onOpenHistory)
    })

    if (tabs && showHose)
        HoseSheet(
            settings.hose,
            { change -> onUpdateSettings { it.copy(hose = change(it.hose)) } },
            burstSec = settings.pumpBurstSec,
            onBurstSec = { v -> onUpdateSettings { it.copy(pumpBurstSec = v) } },
            onDismiss = { showHose = false },
        )
    if (showSheet) {
        DeviceSettingsSheet(device.model, device.name, device, controller, settings, onUpdateSettings, onDismiss = { showSheet = false })
    }
}

/**
 * The device sheet (slider icon): only what is stored in the device, plus the app's keep-alive that
 * belongs to the device's auto-off, and the device info (inbox/vapo-app#38). App settings live on
 * their own page behind ⚙. Also usable for a device that is not connected ([device] null or
 * disconnected): then a notice explains that device settings need a connection.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceSettingsSheet(
    model: DeviceModel,
    name: String,
    device: Vaporizer?,
    controller: VapoController,
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onDismiss: () -> Unit,
    /** Optional top of the sheet (start screen: badge, name and "edit"). */
    header: (@Composable () -> Unit)? = null,
    /** Optional "forget device" at the end of the sheet (start screen). */
    onForget: (() -> Unit)? = null,
) {
    val s = strings
    val conn = device?.connectionState?.collectAsState()?.value
    val connected = conn == ConnectionState.Connected
    val onKeepAlive: (Boolean) -> Unit = { on -> onUpdateSettings { it.copy(keepAlive = on) } }
    val scroll = rememberScrollState()
    val scrollScope = androidx.compose.runtime.rememberCoroutineScope()
    /** Last height of the device settings card, to keep the reading position when it changes. */
    var topCardHeight by remember { mutableStateOf<Int?>(null) }
    ModalBottomSheet(sheetMaxWidth = Dp.Unspecified, onDismissRequest = onDismiss, sheetState = rememberPageSheetState()) {
        Column(
            // navigationBarsPadding: the last card must not end up under the system navigation bar
            Modifier.verticalScroll(scroll).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 24.dp)
                // Seen by the tour: the sheet is open
                .tourTarget(TutorialTargets.DEVICE_SHEET),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // The tour's card for the device sheet step (the overlay cannot draw into the sheet); when
            // the tour moves on, the sheet closes
            TourSlot(TutorialTargets.DEVICE_SHEET) { onDismiss() }
            // The start screen brings its own head (badge, name, "edit"); otherwise the device's name, as in the concept
            if (header != null)
                header()
            else
                Text(device?.let { settings.deviceLabel(it.address, model, s) } ?: s.modelName(model), style = MaterialTheme.typography.titleLarge)
            Text(s.deviceStoredHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // On connect the short "not connected" card turns into the much taller settings card.
            // If the user has scrolled down meanwhile, scroll along by the difference, so what they
            // were reading stays in place instead of being pushed away.
            Box(Modifier.onSizeChanged { size ->
                val old = topCardHeight
                topCardHeight = size.height
                if (old != null && old != size.height && scroll.value > 0)
                    scrollScope.launch { scroll.scrollBy((size.height - old).toFloat()) }
            }) {
                if (device != null && connected) {
                    val deviceSettings by device.settings.collectAsState()
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.betweenCards)) {
                        SettingsCard(deviceSettings, controller, settings.keepAlive, onKeepAlive)
                        // Venty: the boost offsets moved here from the page (they are set once, not during use)
                        if (Capability.BoostModes in device.capabilities) {
                            val state by device.state.collectAsState()
                            BoostOffsetsCard(state, controller)
                        }
                    }
                } else {
                    Card(Modifier.fillMaxWidth(), colors = vapoCardColors()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            // The name is already in the header when there is one
                            if (header == null)
                                Text("${s.modelName(model)} · $name", style = MaterialTheme.typography.titleMedium)
                            Text(s.notConnectedTitle, color = MaterialTheme.colorScheme.error)
                            Text(s.notConnectedSettingsHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            // App-side option, usable without a connection
                            SwitchRow(s.keepAlive, settings.keepAlive, onKeepAlive, s.keepAliveHint + " · " + s.storedInApp)
                        }
                    }
                }
            }
            if (device != null) {
                val state by device.state.collectAsState()
                val info by device.info.collectAsState()
                InfoCard(state, info)
            }
            if (onForget != null) {
                OutlinedButton(
                    onClick = onForget,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(s.forgetDevice) }
            }
        }
    }
}

@Composable
private fun Header(
    device: Vaporizer,
    label: String,
    conn: ConnectionState,
    onDevices: () -> Unit,
    onSettings: () -> Unit,
    onAppSettings: () -> Unit,
    onVoice: (() -> Unit)?,
    /** null = no such button (the desktop app). */
    screenOn: ScreenOnMode?,
    onScreenOn: (ScreenOnMode) -> Unit,
) {
    val s = strings
    Row(verticalAlignment = Alignment.CenterVertically) {
        // The device chip (concept #14, issue #39): opens the device list; it shrinks with an ellipsis,
        // so the icons next to it always keep their place
        Box(Modifier.behindTour().weight(1f)) {
            DeviceChip(device, label, conn, onDevices)
        }
        if (onVoice != null)
            IconAction(VapoIcons.Mic, s.voiceButton, onVoice, enabled = conn == ConnectionState.Connected)
        // Sun: keeps the phone screen on; a tap goes off → while connected → while heating/running → off
        // (faded sun = off, sun = connected, sun with "A" = only while active; same as in ⚙ → Control page)
        if (screenOn != null) IconAction(
            if (screenOn == ScreenOnMode.Active) VapoIcons.BrightnessAuto else VapoIcons.LightMode,
            s.keepScreenOnToggle + ": " + s.screenOnLabel(screenOn),
            { onScreenOn(ScreenOnMode.entries[(screenOn.ordinal + 1) % ScreenOnMode.entries.size]) },
            tint = if (screenOn != ScreenOnMode.Off) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
        )
        // Slider icon = settings stored in the device (+ info), ⚙ = app settings (concept #14, finding M3)
        Box(Modifier.tourTarget(TutorialTargets.DEVICE_SETTINGS)) {
            IconAction(VapoIcons.Tune, s.deviceSettings, onSettings)
        }
        Box(Modifier.tourTarget(TutorialTargets.APP_SETTINGS)) {
            IconAction(VapoIcons.Settings, s.appSettings, onAppSettings)
        }
        // "Disconnect" lives in the device sheet behind the chip since #39, so the name keeps its room
    }
}

/**
 * Connection state as a colored dot + text (green connected, spinner while connecting, red with the
 * countdown to the next automatic attempt and a "connect now" button while disconnected, or "waiting
 * for Bluetooth" while Bluetooth is off).
 */
@Composable
private fun ConnectionIndicator(conn: ConnectionState, controller: VapoController) {
    val s = strings
    val retry by controller.retryInSec.collectAsState()
    val waitingForBluetooth by controller.waitingForBluetooth.collectAsState()
    val colors = MaterialTheme.colorScheme
    if (waitingForBluetooth && conn == ConnectionState.Disconnected) {
        Card(Modifier.fillMaxWidth(), colors = vapoCardColors()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(colors.error, CircleShape))
                Text(s.waitingForBluetooth, Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        return
    }
    Card(Modifier.fillMaxWidth(), colors = vapoCardColors()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            when (conn) {
                ConnectionState.Connecting, ConnectionState.Disconnecting ->
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                // A live connection in the status role "ready" (design system), not the selection color
                else -> Box(
                    Modifier.size(12.dp).background(
                        if (conn == ConnectionState.Connected) VapoTheme.status.ready.color else colors.error,
                        CircleShape,
                    ),
                )
            }
            Text(
                s.connection(conn) + (retry?.takeIf { conn == ConnectionState.Disconnected }?.let { " · " + s.retryIn(it) }.orEmpty()),
                Modifier.weight(1f).padding(start = 10.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (conn == ConnectionState.Disconnected)
                TextButton(onClick = controller::reconnect, modifier = Modifier.behindTour()) { Text(s.connectNow) }
        }
    }
}

/**
 * The temperature: the round [TempDial] with the state as a short colored line in its middle
 * ([dialStateLine], #58 variant B), or the [TempBar] with the full status sentence ([controlSentence])
 * below it when `useBar`. A tap in the middle of the dial switches the heater; the screen reader hears
 * the full sentence.
 *
 * @param target the target in the display unit (pending value, sent conflated)
 * @param range the device's range in the display unit
 * @param offIn seconds until the heater switches off, null = none shown
 *
 * Bar or dial and the dial's size are chosen here, inside the pane, where [LocalPaneHeight] tells
 * how much room landscape leaves ([rememberUseBarLayout], [paneDialSize]).
 *
 * @param ring the workflow start in the gap of the dial (#52): the button sits in the gap (bar
 *   layout: below the bar, full width), its line below; null = switched off
 * @param locked a running workflow locks the ring and the tap in the middle (#54)
 * @param switches heater and pump; the tap in the middle of the dial uses the heater too
 * @param roundSwitches show [switches] as round buttons left and right of the gap (#56; bar layout: in
 *   one row with the start button); false = the big switches show instead
 * @param withPump the device has a pump (Volcano); without, only the heater button shows
 */
@Composable
private fun TemperatureSection(
    state: VaporizerState,
    controller: VapoController,
    target: LiveValue,
    range: IntRange,
    connected: Boolean,
    offIn: Int?,
    ring: RingStart?,
    locked: Boolean,
    switches: DeviceSwitches,
    roundSwitches: Boolean,
    withPump: Boolean,
) {
    val s = strings
    val switchesEnabled = connected && !locked
    val useBar = rememberUseBarLayout()
    val pane = LocalPaneHeight.current
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val u = LocalTempUnit.current
    val usage = LocalUsage.current
    val pumpLeft by controller.pumpAutoStopInSec.collectAsState()
    val current = state.currentTemp?.let { u.fromC(it) }
    val ready = state.heaterOn && state.setpointReached
    // In boost / super boost the Venty heats to the target plus that mode's offset: the sentence and the
    // estimate name the temperature it really heats to, the dial keeps the set target
    val boostC = state.offsetOf(state.heatMode)
    val heatingTarget = target.value + u.deltaFromC(boostC.toDouble()).roundToInt()
    val eta = rememberHeatEta(connected && state.heaterOn && !state.setpointReached, state.currentTemp, u.toC(target.value.toDouble()) + boostC)
    val sentenceInput = SentenceInput(
        connected, state.heaterOn, state.pumpOn, state.setpointReached,
        current?.roundToInt(), heatingTarget,
        etaSec = eta,
        pumpLeftSec = pumpLeft?.takeIf { state.pumpOn },
        offInSec = offIn,
    )
    val status = controlSentence(sentenceInput, u.symbol, s)
    val look = dialLook(state.heaterOn, state.pumpOn, state.setpointReached)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        if (useBar) {
            TempBar(
                current, target.value, range.first, range.last, u.symbol, look, Modifier.behindTour().tourTarget(TutorialTargets.BAR),
                onTarget = { usage?.action("target.bar"); target.set(it) },
                locked = locked,
            )
            // The bar has no middle for the state: the sentence sits right below it
            StatusSentence(status.text, status.tone, icon = status.icon)
            val start: (@Composable (Modifier) -> Unit)? = if (ring != null && ring.hasContent) ({ m -> RingGapButton(ring, m) }) else null
            if (roundSwitches)
                BarToggleRow(switches, withPump, switchesEnabled, start)
            else
                start?.invoke(Modifier.fillMaxWidth())
        } else {
            // The box marks the dial alone for the tour (not the switches beside it)
            val dial: @Composable () -> Unit = { Box(Modifier.behindTour().tourTarget(TutorialTargets.DIAL)) { TempDial(
                modifier = Modifier.behindTour(),
                maxSize = pane?.let { paneDialSize(it, fontScale) } ?: 300.dp,
                current = current,
                target = target.value,
                min = range.first,
                max = range.last,
                unit = u.symbol,
                heaterOn = state.heaterOn,
                stateLine = status.text,
                stateHighlighted = ready,
                look = look,
                // Only spoken: what a tap in the middle does
                hint = when {
                    !connected -> ""
                    switches.heater.value -> s.dialTapOff
                    else -> s.dialTapOn
                },
                shownState = dialStateLine(sentenceInput, s),
                onTarget = { usage?.action("target.dial"); target.set(it) },
                // Negates the wanted state, not the reported one: a quick second tap takes the first one back
                onToggleHeater = if (connected) ({ usage?.action("heater.dial"); switches.heater.set(!switches.heater.value) }) else null,
                locked = locked,
                steps = ring?.steps,
                bottomWidth = RING_GAP_WIDTH,
                bottom = { if (ring != null) RingGapButton(ring) },
            ) } }
            if (roundSwitches)
                DialWithToggles(
                    start = { HeaterDialToggle(switches, switchesEnabled) },
                    end = if (withPump) ({ PumpDialToggle(switches, switchesEnabled) }) else null,
                    dial = dial,
                )
            else
                dial()
        }
        if (ring != null)
            RingInfo(ring)
    }
}

/**
 * The target temperature as one row − · quick temperatures · + ([TargetRow], #58 variant B): − / +
 * change it by one degree (held = repeating), a quick temperature is marked while it is the target.
 * The value itself is in the dial.
 *
 * @param quickTemps the quick temperatures in °C, already limited to the device's range
 */
@Composable
private fun TargetControls(target: LiveValue, range: IntRange, quickTemps: List<Double>, enabled: Boolean = true) {
    val s = strings
    val u = LocalTempUnit.current
    val usage = LocalUsage.current
    Column(Modifier.behindTour().fillMaxWidth().tourTarget(TutorialTargets.TARGET_ROW), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        GroupLabel(s.targetTemperature)
        TargetRow(
            target.value,
            quickTemps.map(u::whole).distinct(),
            range,
            u.symbol,
            onStep = { usage?.action("target.stepper"); target.set(it) },
            onQuick = { usage?.action("target.quick"); target.set(it) },
            enabled = enabled,
        )
    }
}

/** Venty: the heat mode as one choice (normal / boost +10 / super +20); the offsets are in the ⚙ sheet. */
@Composable
private fun HeatModeChoice(state: VaporizerState, controller: VapoController, connected: Boolean) {
    val s = strings
    val u = LocalTempUnit.current
    fun delta(c: Int?) = c?.let { "+" + u.deltaFromC(it.toDouble()).roundToInt() }.orEmpty()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        GroupLabel(s.heatMode)
        ChoiceGroup(
            listOf(
                HeatMode.Normal to s.modeNormal,
                HeatMode.Boost to "${s.modeBoost} ${delta(state.boostOffset)}".trim(),
                HeatMode.SuperBoost to "${s.modeSuperBoostShort} ${delta(state.superBoostOffset)}".trim(),
            ),
            state.heatMode,
            controller::setHeatMode,
            enabled = connected,
        )
    }
}

/**
 * The heater (and the pump on the Volcano) as [StateToggle]s: the fixed name, the state below it.
 * Side by side; with a large font below each other. The pump goes through
 * [VapoController.setPumpManual], so the balloon limit and its countdown stay.
 */
@Composable
private fun DeviceToggles(switches: DeviceSwitches, connected: Boolean, withPump: Boolean) {
    val s = strings
    val usage = LocalUsage.current
    val status = VapoTheme.status
    val heater = switches.heater
    val pump = switches.pump
    val heaterState = switches.heaterState
    val pumpState = switches.pumpState
    val stacked = LocalDensity.current.fontScale >= LARGE_FONT_SCALE
    @Composable
    fun heaterToggle(modifier: Modifier = Modifier) = StateToggle(
        s.heaterName, heaterState, heater.value, { on -> usage?.action("heater.toggle"); heater.set(on) },
        VapoIcons.LocalFireDepartmentFilled, status.heat, Modifier.behindTour().then(modifier).tourTarget(TutorialTargets.HEATER), enabled = connected, pending = heater.isPending,
    )
    @Composable
    fun pumpToggle(modifier: Modifier = Modifier) = StateToggle(
        s.pumpName, pumpState, pump.value, { on -> usage?.action("pump.toggle"); pump.set(on) },
        VapoIcons.Air, status.air, Modifier.behindTour().then(modifier).tourTarget(TutorialTargets.PUMP), enabled = connected, pending = pump.isPending,
    )
    when {
        !withPump -> heaterToggle(Modifier.fillMaxWidth())
        stacked -> Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            heaterToggle(Modifier.fillMaxWidth())
            pumpToggle(Modifier.fillMaxWidth())
        }
        else -> Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            heaterToggle(Modifier.weight(1f))
            pumpToggle(Modifier.weight(1f))
        }
    }
}

/**
 * The Volcano activity card: a choice of balloon (pump burst, balloon limit) and hose (hits, pump
 * burst, stairs, idle-off). Each mode only acts while its part is chosen, so they do not get in each
 * other's way. The old third part "workflows" is gone (#58); a saved choice of it reads as balloon.
 */
@Composable
private fun ModeCard(
    controller: VapoController,
    /** Pump controls: connected and not locked by a running workflow (#54). */
    controlsEnabled: Boolean,
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onManageBalloons: () -> Unit,
    onHoseSettings: () -> Unit,
) {
    val s = strings
    val usage = LocalUsage.current
    val parts = listOf(
        Triple(ControlTab.Balloon, s.tabBalloon, VapoIcons.Balloon),
        Triple(ControlTab.Hose, s.tabHose, VapoIcons.Air),
    )
    val chosen = if (settings.controlTab == ControlTab.Hose) ControlTab.Hose else ControlTab.Balloon
    Card(Modifier.fillMaxWidth(), colors = vapoCardColors()) {
        Column(Modifier.padding(Spacing.cardPadding), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            // A connected group with icons instead of tabs: the labels keep their full width (K3)
            ChoiceGroup(
                parts.map { it.first to it.second },
                chosen,
                { tab ->
                    if (tab != chosen)
                        usage?.action("control.tab." + tab.name.lowercase())
                    onUpdateSettings { it.copy(controlTab = tab) }
                },
                icon = { tab -> parts.first { it.first == tab }.third },
            )
            if (chosen == ControlTab.Hose)
                HoseControls(controller, settings, controlsEnabled, onHoseSettings)
            else
                BalloonControls(controller, controlsEnabled, settings, onUpdateSettings, onManageBalloons)
        }
    }
}

/**
 * Content of the balloon part: the pump burst over the full width and the balloon choice. The pump
 * itself is the pump toggle above the card (with the balloon limit and its countdown).
 */
@Composable
private fun BalloonControls(
    controller: VapoController,
    connected: Boolean,
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onManage: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        PumpBurstButton(controller, settings.pumpBurstSec, connected, Modifier.behindTour().fillMaxWidth().heightIn(min = 48.dp), inline = true, usageKey = "pump.burst.balloon")
        BalloonChips(settings, onUpdateSettings, onManage)
    }
}

/** Venty, in the ⚙ sheet: the offsets of boost and superboost above the target. */
@Composable
private fun BoostOffsetsCard(state: VaporizerState, controller: VapoController) {
    val s = strings
    Card(Modifier.fillMaxWidth(), colors = vapoCardColors()) {
        Column(Modifier.padding(Spacing.cardPadding), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(s.boostOffsets, style = MaterialTheme.typography.titleMedium)
            OffsetRow(s.offset(s.modeBoost), state.boostOffset, true) { v -> controller.commandAndWait { setBoostOffset(v) } }
            OffsetRow(s.offset(s.modeSuperBoostShort), state.superBoostOffset, true) { v -> controller.commandAndWait { setSuperBoostOffset(v) } }
        }
    }
}

@Composable
private fun OffsetRow(label: String, value: Int?, enabled: Boolean, onSet: suspend (Int) -> Unit) {
    if (value == null) return
    // Offsets are °C differences on the device; held buttons repeat, values are sent conflated
    val live = rememberLiveValue(value, onSet)
    val u = LocalTempUnit.current
    LabeledStepper(
        label, live.value, live::set, 1..99, u.symbol, enabled = enabled,
        text = { withUnit("+" + u.deltaFromC(it.toDouble()).roundToInt(), u.symbol) },
    )
}

/**
 * Adjustable settings stored in the device itself (auto-off, brightness, vibration, units, display).
 * Only the settings the device reports are shown. Values always come back from the device, so the
 * controls show what the device really applied.
 */
@Composable
private fun SettingsCard(
    settings: DeviceSettings,
    controller: VapoController,
    keepAlive: Boolean,
    onKeepAlive: (Boolean) -> Unit,
) {
    val s = strings
    Card(Modifier.fillMaxWidth(), colors = vapoCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(s.deviceSettings, style = MaterialTheme.typography.titleMedium)
            // App-side option, but it belongs to the device's auto-off, so it lives here (decided for #38)
            SwitchRow(s.keepAlive, keepAlive, onKeepAlive, s.keepAliveHint + " · " + s.storedInApp)
            settings.autoOffMinutes?.let { min ->
                val live = rememberLiveValue(min) { v -> controller.commandAndWait { setAutoOffMinutes(v) } }
                LabeledStepper(s.autoOff, live.value, live::set, VolcanoAutoOffRange, "min", step = 5)
            }
            settings.brightness?.let { b -> LiveBrightness(b, settings.brightnessRange, controller) }
            settings.vibration?.let { v -> SwitchRow(s.vibration, v, { on -> controller.command { setVibration(on) } }) }
            settings.fahrenheit?.let { f ->
                // Two units = a button group, not a switch (finding M7); the device stores the Fahrenheit bit
                Text(s.deviceDisplayUnit, Modifier.padding(top = 4.dp))
                ChoiceGroup(listOf(false to "°C", true to "°F"), f, { fahrenheit -> controller.command { setFahrenheit(fahrenheit) } })
            }
            settings.displayOnCooling?.let { d -> SwitchRow(s.displayOnCooling, d, { on -> controller.command { setDisplayOnCooling(on) } }) }
        }
    }
}

/**
 * Brightness slider that applies the value live while dragging.
 * - Values are conflated: while a BLE write is in flight, newer positions replace older ones, and
 *   only the newest is sent next. The rate therefore adapts to the BLE speed instead of flooding it.
 * - While the finger is on the slider, values reported by the device do not move the thumb.
 * - A value is only sent if it differs from what the device reports (no echo writes).
 */
@OptIn(FlowPreview::class)
@Composable
private fun LiveBrightness(deviceValue: Int, range: IntRange, controller: VapoController) {
    val s = strings
    var drag by remember { mutableStateOf(deviceValue.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(deviceValue)
    LaunchedEffect(deviceValue) { if (!dragging) drag = deviceValue.toFloat() }
    LaunchedEffect(Unit) {
        snapshotFlow { drag.roundToInt() }
            .conflate()
            .collect { v -> if (v != current) controller.commandAndWait { setBrightness(v) } }
    }
    val shown = "${drag.roundToInt()}" + if (range.last == 100) " %" else "/${range.last}"
    Text("${s.brightness}: $shown")
    StepSlider(
        value = drag,
        onValueChange = { dragging = true; drag = it.roundToInt().toFloat() },
        onValueChangeFinished = { dragging = false },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        step = 1f,
        dots = range.last - range.first <= 10,
        modifier = Modifier.sliderText(shown, s.brightness),
    )
}

/** Target shown before a device ever reported one (no connection yet, no preset chosen). */
private const val DEFAULT_TARGET = 180.0


/** From this font scale on, the toggles stand below each other. */
private const val LARGE_FONT_SCALE = 1.5f

/** Steam intensity while the pump runs (1 = heater only). */
private const val PUMP_STEAM = 1.8f

private val VolcanoAutoOffRange = sunny.app.sb.vapo.protocol.VolcanoProtocol.AUTO_OFF_MINUTES

/** Battery, auto-off and static device info. */
@Composable
private fun InfoCard(state: VaporizerState, info: DeviceInfo) {
    val s = strings
    Card(Modifier.fillMaxWidth(), colors = vapoCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(s.deviceInfo, style = MaterialTheme.typography.titleMedium)
            state.batteryPercent?.let { InfoLine(s.battery, "$it %" + if (state.charging) s.chargingSuffix else "") }
            state.autoOffRemainingSec?.takeIf { it > 0 }?.let { InfoLine(s.autoOffIn, formatDuration(it)) }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            info.serial?.let { InfoLine(s.serial, it) }
            info.firmware?.let { InfoLine(s.firmware, it) }
            info.details.forEach { (k, v) -> InfoLine(s.infoKey(k), s.infoValue(v)) }
        }
    }
}
