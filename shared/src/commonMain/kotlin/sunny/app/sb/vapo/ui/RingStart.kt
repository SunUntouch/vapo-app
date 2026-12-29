package sunny.app.sb.vapo.ui

import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.ui.tour.tourTarget
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.startRecording
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.formatDate
import sunny.app.sb.vapo.i18n.formatTimeOfDay
import sunny.app.sb.vapo.ui.theme.rememberReducedMotion
import sunny.app.sb.vapo.util.currentTimeMillis
import sunny.app.sb.vapo.workflow.RecorderState
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.describe
import sunny.app.sb.vapo.workflow.executionPlan
import sunny.app.sb.vapo.workflow.ringStartChoice
import sunny.app.sb.vapo.workflow.ringStartOthers
import sunny.app.sb.vapo.workflow.shortWorkflowName

/*
 * The workflow start in the gap of the dial (inbox/vapo-app#52, variant A of the
 * mockups): the main way of using the app is "open it,
 * start the favorite", and 23 of 23 counted starts went through the "again" card a screen height
 * below the dial. Idle, the gap holds a split button with the last used workflow; while a workflow
 * runs, the same place becomes "continue" (a tap step waits) or pause / resume, with the steps as a
 * segment ring inside the dial's ring and a line with cancel and the remote control below it.
 */

/** Share of the dial's width the start button takes (mockup: 196 of 290 px). */
const val RING_GAP_WIDTH = 0.68f

/** Height of the big "continue" / pause button in the gap. */
private val RUN_BUTTON_HEIGHT = 52.dp

/** Blur and opacity of the light behind the gap button while the ring has light (#57, #58). */
private val RUN_GLOW_BLUR = 14.dp
private const val RUN_GLOW_ALPHA = 0.75f

/**
 * What the ring start shows for one device.
 *
 * @property run the running workflow, null = none
 * @property choice the workflow the start button offers ([ringStartChoice]), null = none fits
 * @property others the other favorites for the menu
 * @property modelName the device's display name, to shorten workflow names ([shortWorkflowName])
 * @property look the dial's look for the device state: the gap button takes its colors ([gapPaint])
 */
class RingStart(
    val run: RunState.Running?,
    val choice: Workflow?,
    val others: List<Workflow>,
    val modelName: String,
    val connected: Boolean,
    val controller: VapoController,
    val onOpenRemote: () -> Unit,
    val look: DialLook,
) {
    /** The dial gets its segment ring only while a workflow runs. */
    val steps: DialSteps? get() = run?.let { DialSteps(it.planSize, it.planIndex) }

    /** Something to show in the gap at all. */
    val hasContent: Boolean get() = run != null || choice != null

    companion object {
        /** Builds the state from the [compatible] workflows of the device (in the own list order). */
        fun of(
            compatible: List<Workflow>,
            run: RunState.Running?,
            modelName: String,
            connected: Boolean,
            controller: VapoController,
            onOpenRemote: () -> Unit,
            look: DialLook,
        ): RingStart {
            val choice = ringStartChoice(compatible)
            return RingStart(run, choice, choice?.let { ringStartOthers(compatible, it) }.orEmpty(), modelName, connected, controller, onOpenRemote, look)
        }
    }
}

/**
 * The button in the gap of the dial (or, with the bar layout, below the bar over the full width):
 * the start split button, or while a workflow runs "continue" / pause / resume.
 */
@Composable
fun RingGapButton(ring: RingStart, modifier: Modifier = Modifier) {
    // The tour's workflow step points here
    val marked = Modifier.behindTour().then(modifier).tourTarget(TutorialTargets.WORKFLOW_START)
    val run = ring.run
    val paint = gapPaint(ring.look)
    // Here, above both buttons: the change from "start" to "pause" is the one a double tap hits
    val takesTaps = rememberRoleGuard(runButtonRole(run))
    if (run != null)
        RingRunButton(run, ring.controller, paint, takesTaps, marked)
    else
        ring.choice?.let { RingStartButton(it, ring, paint, takesTaps, marked) }
}

/**
 * How the button in the gap shows the device state (phone test of #58, 06.12.2026, replaces the
 * #57 rule "idle flat, running always heat to air"): the same role colors as the ring ([dialLook]),
 * heater = heat, heater and pump = gradient from heat to air, pump = air. Light only where the
 * ring has light, breathing like it once the target is reached.
 *
 * @property split the colors for the start split button
 * @property fill the background of the running button
 * @property light the blurred light behind the button, null = none
 */
private class GapPaint(val split: SplitPaint, val fill: Brush, val light: Brush?, val pulse: Boolean)

/** The [GapPaint] for [look]; null while heater and pump are off: then the button stays flat in the accent. */
@Composable
private fun gapPaint(look: DialLook): GapPaint? {
    val status = VapoTheme.status
    val heat = status.heat.color
    val air = status.air.color
    val split = when (look.role) {
        DialRole.Off -> return null
        DialRole.Heat -> SplitPaint(SolidColor(heat), SolidColor(heat), status.heat.onColor)
        // The gradient fills the wide part; the arrow carries its air end on
        DialRole.Mix -> SplitPaint(Brush.horizontalGradient(listOf(heat, air)), SolidColor(air), status.heat.onColor)
        DialRole.Air -> SplitPaint(SolidColor(air), SolidColor(air), status.air.onColor)
    }
    val light = when {
        !look.glow -> null
        look.role == DialRole.Mix -> Brush.horizontalGradient(listOf(glowColor(heat), glowColor(air)))
        look.role == DialRole.Air -> SolidColor(glowColor(air))
        else -> SolidColor(glowColor(heat))
    }
    return GapPaint(split, split.lead, light, look.pulse)
}

/**
 * The blurred [light] behind a gap button: the button's pill shape, drawn in a layer larger than
 * the button (see [glowLayer]); with [pulse] it breathes like the ring, unless motion is reduced.
 */
@Composable
private fun GapLight(light: Brush, pulse: Boolean, modifier: Modifier = Modifier) {
    val breath = rememberGlowBreath(pulse && !rememberReducedMotion())
    Spacer(
        modifier
            .glowLayer(RUN_GLOW_BLUR) { RUN_GLOW_ALPHA * (breath?.value ?: 1f) }
            .drawBehind {
                val room = GLOW_ROOM.toPx()
                drawRoundRect(
                    light,
                    topLeft = Offset(room, room),
                    size = Size(size.width - 2 * room, size.height - 2 * room),
                    cornerRadius = CornerRadius((size.height - 2 * room) / 2f),
                )
            },
    )
}

/**
 * ▶ with the (shortened) name of [choice]; the arrow opens the start with the opposite "heater off
 * at the end", the other favorites (decided in #52) and "record your session" (moved here from the
 * workflows tab of the control card, #58; not while a recording runs). Colored by [paint] while the
 * heater or pump runs, else flat in the accent. A tap counts only while [takesTaps] ([rememberRoleGuard]).
 */
@Composable
private fun RingStartButton(choice: Workflow, ring: RingStart, paint: GapPaint?, takesTaps: () -> Boolean, modifier: Modifier = Modifier) {
    val s = strings
    val usage = LocalUsage.current
    val controller = ring.controller
    val recording = controller.recorder.state.collectAsState().value is RecorderState.Recording
    val variants = buildList {
        add(MenuEntry(VapoIcons.PlayArrow, otherStartLabel(choice, s)) {
            usage?.action("workflow.start.ring-other")
            controller.startWorkflow(choice.copy(heaterOffAtEnd = !choice.heaterOffAtEnd))
        })
        ring.others.forEach { w ->
            add(MenuEntry(VapoIcons.StarFilled, w.name) {
                usage?.action("workflow.start.ring-favorite")
                controller.startWorkflow(w)
            })
        }
        if (!recording)
            add(MenuEntry(VapoIcons.FiberManualRecordFilled, s.recordButton) {
                usage?.action("workflow.record.start.ring")
                controller.startRecording()
            })
    }
    Box(modifier) {
        paint?.light?.takeIf { ring.connected }?.let { GapLight(it, paint.pulse, Modifier.matchParentSize()) }
        StartSplitButton(
            shortWorkflowName(choice.name, ring.modelName),
            onStart = {
                if (takesTaps()) {
                    usage?.action("workflow.start.ring")
                    controller.startWorkflow(choice)
                }
            },
            variants = variants,
            enabled = ring.connected,
            fill = true,
            paint = paint?.split,
        )
    }
}

/**
 * The big button of a running workflow: "continue" while a tap step waits, else pause / resume.
 * Colored by [paint] like the start button ([gapPaint]); flat in the accent while a step leaves
 * heater and pump off (a wait step, a pause). A tap counts only while [takesTaps] ([rememberRoleGuard]);
 * "cancel" in [RingInfo] always works at once.
 */
@Composable
private fun RingRunButton(run: RunState.Running, controller: VapoController, paint: GapPaint?, takesTaps: () -> Boolean, modifier: Modifier = Modifier) {
    val s = strings
    val usage = LocalUsage.current
    val runner = controller.workflowRunner
    val icon = when {
        run.waitingForTap -> VapoIcons.SkipNextFilled
        run.paused -> VapoIcons.PlayArrowFilled
        else -> VapoIcons.PauseFilled
    }
    val label = when {
        run.waitingForTap -> s.continueLabel
        run.paused -> s.resume
        else -> s.pause
    }
    Box(modifier.fillMaxWidth().heightIn(min = RUN_BUTTON_HEIGHT)) {
        paint?.light?.let { GapLight(it, paint.pulse, Modifier.matchParentSize()) }
        Button(
            onClick = {
                when {
                    !takesTaps() -> Unit
                    run.waitingForTap -> { usage?.action("workflow.continue.ring"); runner.continueTap() }
                    run.paused -> { usage?.action("workflow.resume.ring"); runner.resume() }
                    else -> { usage?.action("workflow.pause.ring"); runner.pause() }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RUN_BUTTON_HEIGHT)
                .then(if (paint != null) Modifier.background(paint.fill, CircleShape) else Modifier),
            shape = CircleShape,
            colors =
                if (paint != null) ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = paint.split.content)
                else ButtonDefaults.buttonColors(),
        ) {
            VIcon(icon, size = 20.dp)
            Spacer(Modifier.width(8.dp))
            Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The line under the dial: idle "★ Favorit · 102 Starts · zuletzt heute 18:09" of the offered
 * workflow; while one runs "Schritt 4 von 5 · Bong Instant · danach …" with cancel and the remote
 * control.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RingInfo(ring: RingStart) {
    val s = strings
    val u = LocalTempUnit.current
    val usage = LocalUsage.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val run = ring.run
    if (run != null) {
        val plan = remember(run.workflow) { run.workflow.executionPlan() }
        val next = plan.getOrNull(run.planIndex + 1)?.step?.describe(s, u)
        run.waitingText?.let { Text(it, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center) }
        Text(
            s.ringStepLine(run.planIndex + 1, run.planSize, shortWorkflowName(run.workflow.name, ring.modelName), next),
            style = MaterialTheme.typography.bodySmall,
            color = muted,
            textAlign = TextAlign.Center,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedButton(
                onClick = { usage?.action("workflow.stop.ring"); ring.controller.workflowRunner.cancel() },
                modifier = Modifier.behindTour().heightIn(min = 40.dp),
            ) { IconLabel(VapoIcons.Stop, s.cancel, size = 16.dp) }
            OutlinedButton(
                onClick = { usage?.action("workflow.remote.ring"); ring.onOpenRemote() },
                modifier = Modifier.behindTour().heightIn(min = 40.dp),
            ) { IconLabel(VapoIcons.OpenInFull, s.remoteShort, size = 16.dp) }
        }
        return
    }
    val w = ring.choice ?: return
    val text = s.ringInfo(w.favorite, w.runCount, w.lastRunAt?.let { lastRunText(it, currentTimeMillis(), s) })
    if (text.isEmpty())
        return
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (w.favorite) {
            VIcon(VapoIcons.StarFilled, size = 12.dp, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(4.dp))
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = muted)
    }
}

/**
 * Note above the target controls while a workflow runs (#54): the controls are locked, "unlock"
 * allows changes for this run (and "lock" takes that back).
 */
@Composable
fun RunLockNotice(unlocked: Boolean, onUnlockChange: (Boolean) -> Unit) {
    val s = strings
    val usage = LocalUsage.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        VIcon(if (unlocked) VapoIcons.LockOpen else VapoIcons.Lock, size = 18.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            if (unlocked) s.unlockedNotice else s.lockedNotice,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        TextButton(modifier = Modifier.behindTour(), onClick = {
            usage?.action(if (unlocked) "control.lock" else "control.unlock")
            onUnlockChange(!unlocked)
        }) { Text(if (unlocked) s.lockAgain else s.unlock) }
    }
}

/** "zuletzt heute 18:09", "zuletzt gestern 20:41" or "zuletzt am 03.12.26" ("last run …"). */
private fun lastRunText(at: Long, now: Long, s: Strings): String {
    val language = if (s === De) "de" else "en"
    return s.lastRun(calendarDaysBetween(at, now), formatTimeOfDay(at), formatDate(at, language))
}
