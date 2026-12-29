package sunny.app.sb.vapo.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.workflow.balloon
import sunny.app.sb.vapo.device.coolingDown
import sunny.app.sb.vapo.util.formatDuration
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.WorkflowStep
import sunny.app.sb.vapo.workflow.describe
import sunny.app.sb.vapo.workflow.executionPlan

/** Total length of a timed step in seconds (wait, pump, balloon), null for the others. */
private fun WorkflowStep.totalSec(): Int? = when (this) {
    is WorkflowStep.Wait -> seconds
    is WorkflowStep.Pump -> seconds
    is WorkflowStep.FillBalloon -> ((ms + 999) / 1_000).toInt()
    else -> null
}

/**
 * "Remote control" of a running workflow: a big sheet with the current step, its remaining time and
 * progress, the device temperature, the next steps and big buttons (pause / continue, cancel).
 * It closes by itself when the workflow ends; swiping it down leaves the small banner on top.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteSheet(controller: VapoController, onDismiss: () -> Unit) {
    val s = strings
    val u = LocalTempUnit.current
    val runner = controller.workflowRunner
    val usage = LocalUsage.current
    val state by runner.state.collectAsState()
    val st = state as? RunState.Running ?: return
    val device by controller.activeDevice.collectAsState()
    val deviceState = device?.state?.collectAsState()?.value
    val plan = st.workflow.executionPlan()
    // The main button changes in place: a double tap on "continue" must not pause. Cancel is never held back
    val takesTaps = rememberRoleGuard(runButtonRole(st))

    ModalBottomSheet(sheetMaxWidth = Dp.Unspecified, onDismissRequest = onDismiss, sheetState = rememberPageSheetState(full = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            IconLabel(if (st.paused) VapoIcons.Pause else VapoIcons.PlayArrow, st.workflow.name, size = 26.dp, style = MaterialTheme.typography.titleLarge)
            Text(
                st.balloon?.let { s.balloonOf(it.number, it.total) }
                    ?: s.remotePosition(st.stepIndex + 1, st.workflow.steps.size, st.planIndex + 1, st.planSize),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // The current step, big
            Text(st.step.describe(s, u), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            val remaining = st.remainingSec
            Text(
                when {
                    st.waitingForTap -> s.waitingForTap
                    st.paused -> s.pausedLabel
                    remaining != null -> formatDuration(remaining)
                    else -> s.remoteHeatingUp
                },
                fontSize = if (remaining != null && !st.paused && !st.waitingForTap) 56.sp else 24.sp,
                fontWeight = FontWeight.Light,
                textAlign = TextAlign.Center,
            )
            // Progress of the step (timed steps) and of the whole run
            val total = st.step.totalSec()
            if (remaining != null && total != null && total > 0)
                LinearProgressIndicator(progress = { 1f - remaining / total.toFloat() }, modifier = Modifier.fillMaxWidth().height(8.dp))
            LinearProgressIndicator(
                progress = { st.planIndex.toFloat() / st.planSize.coerceAtLeast(1) },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.tertiary,
            )

            // The device right now
            if (deviceState != null) {
                Text(
                    s.degreesOrDash(deviceState.currentTemp ?: deviceState.targetTemp, u) + "  →  " + s.degreesOrDash(deviceState.targetTemp, u) +
                        " · " + when {
                            !deviceState.heaterOn -> s.dialHeaterOff
                            deviceState.setpointReached -> s.dialReady
                            deviceState.coolingDown -> s.dialCooling
                            else -> s.dialHeating
                        } + if (deviceState.pumpOn) " · " + s.pumpRunning else "",
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
            }

            // What comes next
            val next = plan.drop(st.planIndex + 1).take(2).map { it.step.describe(s, u) }
            if (next.isNotEmpty())
                Text(
                    s.remoteNext + ": " + next.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

            // Big buttons
            // Main action + cancel: one connected pair
            Row(
                Modifier.padding(top = 6.dp).height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                // With a large font the symbol moves above the label, so the buttons grow with it
                val bigButton = Modifier.weight(1f).fillMaxHeight().heightIn(min = 64.dp)
                val padding = PaddingValues(horizontal = Spacing.s, vertical = 6.dp)

                @Composable
                fun mainButton(action: String, run: () -> Unit, label: @Composable () -> Unit) = Button(
                    onClick = {
                        if (takesTaps()) {
                            usage?.action(action)
                            run()
                        }
                    },
                    modifier = bigButton, shape = groupShape(0, 2, outer = 32.dp), contentPadding = padding,
                ) { label() }
                when {
                    st.waitingForTap -> mainButton("workflow.continue.remote", runner::continueTap) {
                        WordFittingText(s.continueLabel, MaterialTheme.typography.titleLarge)
                    }
                    st.paused -> mainButton("workflow.resume.remote", runner::resume) {
                        IconAndFittingLabel(VapoIcons.PlayArrowFilled, s.resume, 26.dp, MaterialTheme.typography.titleLarge)
                    }
                    else -> mainButton("workflow.pause.remote", runner::pause) {
                        IconAndFittingLabel(VapoIcons.PauseFilled, s.pause, 26.dp, MaterialTheme.typography.titleLarge)
                    }
                }
                OutlinedButton(onClick = { usage?.action("workflow.stop.remote"); runner.cancel() }, modifier = bigButton, shape = groupShape(1, 2, outer = 32.dp), contentPadding = padding) {
                    IconAndFittingLabel(VapoIcons.StopFilled, s.cancel, 22.dp, MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}
