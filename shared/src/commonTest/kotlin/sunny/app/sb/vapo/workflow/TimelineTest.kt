@file:Suppress("DestructuringDeclarationWithTooManyEntries", "UnusedPrivateFunction") // the test unpacks the six blocks of a timeline

package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals

/** Sequencer layout: lanes, lengths, parallel target changes and the repeat bracket. */
class TimelineTest {

    @Test
    fun stepsBecomeLaneItemsInOrder() {
        val tl = layoutTimeline(
            listOf(
                WorkflowStep.SetTarget(180.0),                                // heat up: flexible
                WorkflowStep.Pump(25, listOf(TimedTarget(11, 200.0))),        // block + parallel target
                WorkflowStep.Wait(10),                                        // waiting block
                WorkflowStep.Notify("Ballon wechseln"),                       // moment
                WorkflowStep.Repeat(steps = 2, times = 1),                    // bracket over the 2 steps before
            ),
        )
        val (heat, pump, during, wait, note, repeat) = tl.items
        assertEquals(TimelineItem(0, Lane.Temp, ItemKind.Flexible, 0f, FLEX_UNITS), heat)
        assertEquals(TimelineItem(1, Lane.Pump, ItemKind.PumpBlock, FLEX_UNITS, FLEX_UNITS + 25), pump)
        // The target change sits above the pump block, 11 s into it
        assertEquals(TimelineItem(1, Lane.Temp, ItemKind.DuringMarker, FLEX_UNITS + 11, FLEX_UNITS + 11, 0), during)
        assertEquals(TimelineItem(2, Lane.Notes, ItemKind.WaitBlock, FLEX_UNITS + 25, FLEX_UNITS + 35), wait)
        assertEquals(TimelineItem(3, Lane.Notes, ItemKind.Marker, FLEX_UNITS + 35, FLEX_UNITS + 35 + MARKER_UNITS), note)
        // The repeat covers the two steps before it (wait and notice) and adds no length
        assertEquals(TimelineItem(4, null, ItemKind.Repeat, FLEX_UNITS + 25, FLEX_UNITS + 35 + MARKER_UNITS), repeat)
        assertEquals(FLEX_UNITS + 35 + MARKER_UNITS, tl.length)
        assertEquals(5, tl.spans.size)
    }

    @Test
    fun balloonAndWaitForTap() {
        val tl = layoutTimeline(listOf(WorkflowStep.FillBalloon("b", "Big", 38_500), WorkflowStep.WaitForTap()))
        assertEquals(38.5f, tl.items[0].end)
        assertEquals(Lane.Notes, tl.items[1].lane)
        assertEquals(ItemKind.Flexible, tl.items[1].kind)
        assertEquals(38.5f + FLEX_UNITS, tl.length)
    }

    @Test
    fun balloonTargetChangesSitAboveTheBalloon() {
        val steps = listOf(
            WorkflowStep.SetTarget(185.0),
            WorkflowStep.FillBalloon("b", "Big", 20_000, listOf(TimedTarget(8, 195.0))),
        )
        val marker = layoutTimeline(steps).items.single { it.kind == ItemKind.DuringMarker }
        assertEquals(TimelineItem(1, Lane.Temp, ItemKind.DuringMarker, FLEX_UNITS + 8, FLEX_UNITS + 8, 0), marker)
        // The target in force before a step: last set target, also one set while pumping
        assertEquals(185.0, steps.targetBefore(1))
        assertEquals(195.0, (steps + WorkflowStep.Pump(10)).targetBefore(2))
        assertEquals(null, steps.targetBefore(0))
        assertEquals(20, steps[1].pumpLengthSec)
        // A new change takes over the marker before it: inside the balloon after 8 s it is 195
        assertEquals(185.0, steps.targetAt(1, 7))
        assertEquals(195.0, steps.targetAt(1, 12))
    }

    private operator fun <T> List<T>.component6() = this[5]
}
