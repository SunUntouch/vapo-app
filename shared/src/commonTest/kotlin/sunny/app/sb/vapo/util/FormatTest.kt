package sunny.app.sb.vapo.util

import kotlin.test.Test
import kotlin.test.assertEquals
import sunny.app.sb.vapo.workflow.WorkflowStep
import sunny.app.sb.vapo.workflow.withLongPausesAsTap

/** Readable durations and the recording option for long pauses. */
class FormatTest {

    @Test
    fun readableDurations() {
        assertEquals("0\u202Fs", formatDurationReadable(0))
        assertEquals("45\u202Fs", formatDurationReadable(45))
        assertEquals("1\u202Fmin", formatDurationReadable(60))
        assertEquals("12\u202Fmin 30\u202Fs", formatDurationReadable(750))
        assertEquals("59\u202Fmin 59\u202Fs", formatDurationReadable(3_599))
        assertEquals("1\u202Fh", formatDurationReadable(3_600))
        assertEquals("2\u202Fh 05\u202Fmin", formatDurationReadable(7_520))
        assertEquals("125\u202Fh 30\u202Fmin", formatDurationReadable(451_800))
        // From one hour on rounded, not cut: 4:47:40 -> 4 h 48 min (same as formatDurationShort)
        assertEquals("4 h 48 min", formatDurationReadable(17_260))
        // Countdowns keep m:ss
        assertEquals("125:30", formatDuration(7_530))
    }

    @Test
    fun shortDurationsForListsAndBars() {
        assertEquals("45 s", formatDurationShort(45))
        assertEquals("18 min", formatDurationShort(18 * 60 + 4))
        assertEquals("1 h", formatDurationShort(3_600))
        assertEquals("1 h 01 min", formatDurationShort(3_660))
        assertEquals("87 h", formatDurationShort(87 * 3_600 + 60))
    }

    @Test
    fun longPausesBecomeWaitForTap() {
        val recorded = listOf(
            WorkflowStep.SetTarget(180.0),
            WorkflowStep.Pump(20),
            WorkflowStep.Wait(15),
            WorkflowStep.Pump(20),
            WorkflowStep.Wait(90),
            WorkflowStep.Pump(20),
        )
        // Option off: real times stay
        assertEquals(recorded, recorded.withLongPausesAsTap(null))
        // From 60 s: only the long pause turns into "wait for tap"
        assertEquals(
            listOf(
                WorkflowStep.SetTarget(180.0),
                WorkflowStep.Pump(20),
                WorkflowStep.Wait(15),
                WorkflowStep.Pump(20),
                WorkflowStep.WaitForTap(),
                WorkflowStep.Pump(20),
            ),
            recorded.withLongPausesAsTap(60),
        )
    }
}
