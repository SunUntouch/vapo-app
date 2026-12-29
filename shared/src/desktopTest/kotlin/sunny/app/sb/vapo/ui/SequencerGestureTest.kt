package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.workflow.WorkflowStep
import sunny.app.sb.vapo.workflow.duringTargets
import kotlin.test.Test
import kotlin.test.assertEquals

/** Limits of the lane editor ([SequencerView]) that change while it is shown (inbox/vapo-app#144). */
@OptIn(ExperimentalTestApi::class)
class SequencerGestureTest {
    /** Middle of the temperature and the pump lane: 20 dp brackets, then lanes of 46 dp. */
    private val temperatureLane = 20f + 46f * 1.5f
    private val pumpLane = 20f + 46f * 2.5f

    /** Volcano (230 °C) to Venty (210 °C) as target device: a new target change keeps to the new limit. */
    @Test
    fun newTargetChangeUsesTheLimitOfTheNewTargetDevice() = runSkikoComposeUiTest(Size(800f, 600f), Density(1f)) {
        var steps by mutableStateOf(listOf(WorkflowStep.SetTarget(225.0), WorkflowStep.Pump(60)))
        var maxTemp by mutableIntStateOf(230)
        setContent {
            VapoTheme {
                SequencerView(steps, null, {}, { i, step -> steps = steps.toMutableList().also { it[i] = step } }, maxTemp, Modifier.testTag("lanes"))
            }
        }
        // The gesture code starts with the first touch: only from then on can it hold old limits
        onNodeWithTag("lanes").performTouchInput { click(Offset(width * 0.7f, pumpLane)) }
        waitForIdle()
        maxTemp = 210
        waitForIdle()
        onNodeWithTag("lanes").performTouchInput { click(Offset(width * 0.7f, temperatureLane)) }
        waitForIdle()
        assertEquals(listOf(210.0), steps[1].duringTargets.map { it.celsius })
    }

    /** The desktop window became narrower: swiping still reaches the last step. */
    @Test
    fun narrowerWindowCanStillScrollToTheEnd() = runSkikoComposeUiTest(Size(900f, 600f), Density(1f)) {
        val steps = List(12) { WorkflowStep.Pump(60) }
        var laneWidth by mutableIntStateOf(800)
        var selected: Int? = null
        setContent {
            VapoTheme {
                SequencerView(steps, null, { selected = it }, { _, _ -> }, 230, Modifier.width(laneWidth.dp).testTag("lanes"))
            }
        }
        onNodeWithTag("lanes").performTouchInput { click(Offset(400f, pumpLane)) }
        waitForIdle()
        laneWidth = 300
        waitForIdle()
        onNodeWithTag("lanes").performTouchInput {
            // A little back, then as far to the end as it goes
            down(Offset(100f, pumpLane)); moveBy(Offset(30f, 0f)); moveBy(Offset(30f, 0f)); up()
            repeat(10) {
                down(Offset(280f, pumpLane))
                repeat(4) { moveBy(Offset(-50f, 0f)) }
                up()
            }
        }
        waitForIdle()
        // Just left of the grip at the right end
        onNodeWithTag("lanes").performTouchInput { click(Offset(width - 50f, pumpLane)) }
        waitForIdle()
        assertEquals(steps.lastIndex, selected)
    }
}
