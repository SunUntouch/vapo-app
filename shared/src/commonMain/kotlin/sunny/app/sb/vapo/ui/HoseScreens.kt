package sunny.app.sb.vapo.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import sunny.app.sb.vapo.app.HoseSettings
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.util.formatDuration

/**
 * Content of the hose tab on the control page of a Volcano: the hit counter of this connection,
 * "hit" (with the countdown) and "pump burst" side by side, and the state of the stairs and the
 * idle switch-off. ⚙ ([onSettings]) opens [HoseSheet].
 */
@Composable
fun HoseControls(controller: VapoController, settings: AppSettings, connected: Boolean, onSettings: () -> Unit) {
    val s = strings
    val u = LocalTempUnit.current
    val hose = controller.hose
    val opts = settings.hose
    val hits by hose.hits.collectAsState()
    val left by hose.hitLeftMs.collectAsState()
    val idleIn by hose.idleOffInSec.collectAsState()
    val haptic = LocalHapticFeedback.current
    val usage = LocalUsage.current
    // A short vibration when a hit is over
    LaunchedEffect(hose) { hose.events.collect { haptic.performHapticFeedback(HapticFeedbackType.LongPress) } }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.hoseHits(hits.size), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconAction(VapoIcons.RestartAlt, s.resetCounter, hose::resetHits, enabled = hits.isNotEmpty())
                IconAction(VapoIcons.Settings, s.settingsLabel, onSettings)
            }
            val running = left
            // Hit + pump burst: one connected pair
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Button(
                    onClick = {
                        if (running == null)
                        {
                            usage?.action("hose.hit")
                            hose.startHit()
                        }
                        else
                            hose.stopHit()
                    },
                    enabled = connected,
                    modifier = Modifier.behindTour().weight(1f).height(64.dp),
                    shape = groupShape(0, 2, outer = 32.dp),
                ) {
                    Text(
                        if (running == null) s.hoseHit else s.hoseHitLeft(((running + 999) / 1_000).toInt()),
                        fontSize = 22.sp,
                    )
                }
                PumpBurstButton(controller, settings.pumpBurstSec, connected, Modifier.behindTour().weight(1f).height(64.dp), shape = groupShape(1, 2, outer = 32.dp), usageKey = "pump.burst.hose")
            }
            if (running != null)
                LinearProgressIndicator(
                    progress = { 1f - running / (opts.hitSeconds * 1_000f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            // What runs automatically
            val notes = listOfNotNull(
                s.hoseStairsLine(u.deltaFromC(opts.stairStepC.toDouble()).roundToInt(), u.symbol, opts.stairEvery, s.degrees(opts.stairMaxC, u)).takeIf { opts.stairs },
                idleIn?.let { s.hoseIdleIn(formatDuration(it)) },
            )
            notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/**
 * Settings of the hose mode. Switches and steppers directly in the sheet (no cards: switches in a
 * card froze sheets on HyperOS).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HoseSheet(
    opts: HoseSettings,
    onUpdate: ((HoseSettings) -> HoseSettings) -> Unit,
    burstSec: Int,
    onBurstSec: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = strings
    val u = LocalTempUnit.current
    ModalBottomSheet(sheetMaxWidth = Dp.Unspecified, onDismissRequest = onDismiss, sheetState = rememberPageSheetState()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(s.tabHose, style = MaterialTheme.typography.titleLarge)

            LabeledStepper(s.hoseHitLength, opts.hitSeconds, { v -> onUpdate { it.copy(hitSeconds = v) } }, 2..30, "s")
            // The same setting as under ⚙ → Controls (the button also sits next to the pump)
            LabeledStepper(s.pumpBurstLength, burstSec, onBurstSec, 1..15, "s")
            HorizontalDivider()

            SwitchRow(s.hoseStairs, opts.stairs, { v -> onUpdate { it.copy(stairs = v) } }, s.hoseStairsHint)
            if (opts.stairs) {
                LabeledStepper(s.hoseStairStep, opts.stairStepC, { v -> onUpdate { it.copy(stairStepC = v) } }, 1..20, "°C")
                LabeledStepper(s.hoseStairEvery, opts.stairEvery, { v -> onUpdate { it.copy(stairEvery = v) } }, 1..10, "×")
                LabeledStepper(s.hoseStairMax, opts.stairMaxC.roundToInt(), { v -> onUpdate { it.copy(stairMaxC = v.toDouble()) } }, 150..230, "°C", step = 5)
                if (u.symbol != "°C")
                    Text(s.hoseCelsiusNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider()

            SwitchRow(s.hoseIdleOff, opts.idleOff, { v -> onUpdate { it.copy(idleOff = v) } }, s.hoseIdleOffHint)
            if (opts.idleOff)
                LabeledStepper(s.hoseIdleMinutes, opts.idleMinutes, { v -> onUpdate { it.copy(idleMinutes = v) } }, 1..60, "min")
        }
    }
}

/**
 * "Pump burst": runs the pump for [seconds] and switches it off again (control page next to the pump
 * button, and in the hose card next to "hit"). Pushes the vapor out of the hose or the bag in one go.
 */
@Composable
fun PumpBurstButton(
    controller: VapoController,
    seconds: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    inline: Boolean = false,
    /** Outline; a pair with the pump or hit button rounds only its outer corners. */
    shape: Shape = ButtonDefaults.outlinedShape,
    /** Usage counter of this place ("pump.burst.balloon" / "pump.burst.hose", #58); null = not counted. */
    usageKey: String? = null,
) {
    val s = strings
    val usage = LocalUsage.current
    val onClick = {
        usageKey?.let { usage?.action(it) }
        controller.pumpFor(seconds.coerceIn(1, 30) * 1_000L)
    }
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier, shape = shape) {
        // One line in a wide row, name over duration in a square-ish button
        if (inline) {
            IconLabel(VapoIcons.Air, s.pumpBurst + " · $seconds s")
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(s.pumpBurst, maxLines = 1)
                Text("$seconds s", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
