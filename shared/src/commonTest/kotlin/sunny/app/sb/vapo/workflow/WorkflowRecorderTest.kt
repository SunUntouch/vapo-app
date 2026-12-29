package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.testing.FakeVaporizer
import sunny.app.sb.vapo.workflow.RecordedEvent as E
import sunny.app.sb.vapo.workflow.WorkflowStep as S

/** Recording mode: conversion of events into steps and recording on a (fake) device. */
class WorkflowRecorderTest {

    private val cold = VaporizerState(currentTemp = 25.0, targetTemp = 180.0)

    @Test
    fun balloonSessionBecomesHeatPumpSteps() {
        val events = listOf(
            E.Mode(1_000, HeatMode.Normal, 180.0),
            E.Reached(40_000), // the heat-up time is not stored, but "wait until reached"
            E.Pump(45_000, true),
            E.Pump(75_000, false),
            E.Target(80_000, 190.0),
            E.Reached(100_000),
            E.Pump(101_000, true), // only a 1 s pause → no wait step
            E.Pump(131_000, false),
            E.Mode(140_000, HeatMode.Off, 190.0),
        )
        assertEquals(
            listOf(
                S.SetTarget(180.0, waitUntilReached = true),
                S.Wait(5),
                S.Pump(30),
                S.Wait(5),
                S.SetTarget(190.0, waitUntilReached = true),
                S.Pump(30),
                S.Wait(9),
                S.Heater(false),
            ),
            RecordingConverter.toSteps(cold, events, endMs = 200_000),
        )
    }

    @Test
    fun quickTargetChangesAreMerged() {
        val heating = cold.copy(heatMode = HeatMode.Normal)
        val events = listOf(
            E.Target(500, 181.0), E.Target(1_000, 182.0), E.Target(2_000, 183.0), E.Target(4_000, 185.0),
            E.Reached(30_000),
        )
        assertEquals(
            listOf(S.SetTarget(185.0, waitUntilReached = true)),
            RecordingConverter.toSteps(heating, events, endMs = 60_000),
        )
    }

    @Test
    fun targetSetWhileOffIsUsedWhenHeaterStarts() {
        val events = listOf(E.Target(1_000, 200.0), E.Mode(5_000, HeatMode.Normal, 200.0))
        assertEquals(
            listOf(S.SetTarget(200.0, waitUntilReached = false)),
            RecordingConverter.toSteps(cold, events, endMs = 6_000),
        )
    }

    /** A target change while pumping stays inside the pump step (no fragmentation). */
    @Test
    fun targetChangeWhilePumpingStaysInPumpStep() {
        val ready = cold.copy(heatMode = HeatMode.Normal, setpointReached = true)
        val events = listOf(E.Pump(2_000, true), E.Target(12_000, 190.0), E.Pump(22_000, false))
        assertEquals(
            listOf(S.SetTarget(180.0, waitUntilReached = true), S.Pump(20, during = listOf(TimedTarget(10, 190.0)))),
            RecordingConverter.toSteps(ready, events, endMs = 30_000),
        )
    }

    /**
     * The user's balloon session: heat to 180 → pump, already set 200 while pumping → pump off →
     * 200 reached → pump again. Must give one pump step with the change, then "heat to 200".
     */
    @Test
    fun balloonSessionWithTargetChangeWhilePumping() {
        val events = listOf(
            E.Mode(0, HeatMode.Normal, 180.0),
            E.Reached(30_000),
            E.Pump(31_000, true),
            E.Target(41_000, 195.0), E.Target(42_000, 200.0), // stepper taps → only 200 counts
            E.Pump(56_000, false),
            E.Reached(70_000),
            E.Pump(71_000, true),
            E.Pump(91_000, false),
        )
        assertEquals(
            listOf(
                S.SetTarget(180.0, waitUntilReached = true),
                S.Pump(25, during = listOf(TimedTarget(11, 200.0))),
                S.SetTarget(200.0, waitUntilReached = true),
                S.Pump(20),
            ),
            RecordingConverter.toSteps(cold, events, endMs = 95_000),
        )
    }

    /** Other actions (here: heater off) still end the pump step where they happen. */
    @Test
    fun heaterOffWhilePumpingSplitsPump() {
        val ready = cold.copy(heatMode = HeatMode.Normal, setpointReached = true)
        val events = listOf(E.Pump(2_000, true), E.Mode(12_000, HeatMode.Off, 180.0), E.Pump(22_000, false))
        assertEquals(
            listOf(S.SetTarget(180.0, waitUntilReached = true), S.Pump(10), S.Heater(false), S.Pump(10)),
            RecordingConverter.toSteps(ready, events, endMs = 30_000),
        )
    }

    /** Seen on the real device: pump on, briefly off, on again → must become one pump step. */
    @Test
    fun briefPumpInterruptionIsMerged() {
        val ready = cold.copy(heatMode = HeatMode.Normal, setpointReached = true)
        val events = listOf(
            E.Pump(10_000, true), E.Pump(11_000, false), E.Pump(11_500, true), E.Pump(20_000, false),
            E.Pump(30_000, true), E.Pump(35_000, false), // 10 s later → separate step after a wait
        )
        assertEquals(
            listOf(S.SetTarget(180.0, waitUntilReached = true), S.Wait(10), S.Pump(10), S.Wait(10), S.Pump(5)),
            RecordingConverter.toSteps(ready, events, endMs = 40_000),
        )
    }

    /** Target set in the first of two merged pump phases → still waited for after the pump. */
    @Test
    fun targetInFirstMergedPumpPhaseIsWaitedFor() {
        val ready = cold.copy(heatMode = HeatMode.Normal, setpointReached = true)
        val events = listOf(
            E.Pump(10_000, true), E.Target(12_000, 190.0), E.Pump(13_000, false),
            E.Pump(13_500, true), E.Pump(20_000, false), E.Reached(30_000),
        )
        assertEquals(
            listOf(
                S.SetTarget(180.0, waitUntilReached = true), S.Wait(10),
                S.Pump(10, during = listOf(TimedTarget(2, 190.0))), S.SetTarget(190.0, waitUntilReached = true),
            ),
            RecordingConverter.toSteps(ready, events, endMs = 40_000),
        )
    }

    /** Targets set in both merged pump phases → the later one is waited for. */
    @Test
    fun targetInSecondMergedPumpPhaseWins() {
        val ready = cold.copy(heatMode = HeatMode.Normal, setpointReached = true)
        val events = listOf(
            E.Pump(10_000, true), E.Target(12_000, 190.0), E.Pump(13_000, false),
            E.Pump(13_500, true), E.Target(15_000, 200.0), E.Pump(20_000, false), E.Reached(30_000),
        )
        assertEquals(
            listOf(
                S.SetTarget(180.0, waitUntilReached = true), S.Wait(10),
                S.Pump(10, during = listOf(TimedTarget(2, 190.0), TimedTarget(5, 200.0))),
                S.SetTarget(200.0, waitUntilReached = true),
            ),
            RecordingConverter.toSteps(ready, events, endMs = 40_000),
        )
    }

    /** Heater started without a known target, then a merged pump phase with a target change (inbox/vapo-app#102). */
    @Test
    fun heaterWithoutTargetAndMergedPumpPhases() {
        val unknown = VaporizerState(currentTemp = 25.0, targetTemp = null)
        val events = listOf(
            E.Mode(1_000, HeatMode.Normal, null), E.Reached(20_000), E.Mode(25_000, HeatMode.Normal, 185.0),
            E.Target(30_000, 190.0), E.Pump(40_000, true), E.Target(41_000, 195.0), E.Pump(41_500, false),
            E.Pump(42_000, true), E.Pump(50_000, false), E.Reached(60_000),
        )
        assertEquals(
            listOf(
                S.Heater(true), S.Wait(24), S.SetHeatMode(HeatMode.Normal), S.Wait(5),
                S.SetTarget(190.0, waitUntilReached = false), S.Wait(10), S.Pump(11, during = listOf(TimedTarget(1, 195.0))),
                S.SetTarget(195.0, waitUntilReached = true),
            ),
            RecordingConverter.toSteps(unknown, events, endMs = 70_000),
        )
    }

    @Test
    fun pumpStillRunningAtStopIsClosed() {
        val events = listOf(E.Mode(0, HeatMode.Normal, 180.0), E.Reached(30_000), E.Pump(31_000, true))
        assertEquals(
            listOf(S.SetTarget(180.0, waitUntilReached = true), S.Pump(20)),
            RecordingConverter.toSteps(cold, events, endMs = 51_000),
        )
    }

    @Test
    fun ventyBoostFromOff() {
        val events = listOf(E.Mode(0, HeatMode.Boost, 180.0), E.Reached(20_000), E.Mode(80_000, HeatMode.Normal, 180.0))
        assertEquals(
            listOf(S.SetTarget(180.0, waitUntilReached = false), S.SetHeatMode(HeatMode.Boost), S.Wait(80), S.SetHeatMode(HeatMode.Normal)),
            RecordingConverter.toSteps(cold, events, endMs = 90_000),
        )
    }

    /** Already boosting and pumping at the start; quick taps while pumping keep only the last value. */
    @Test
    fun startsWhileBoostingAndPumping() {
        val busy = cold.copy(heatMode = HeatMode.Boost, setpointReached = true, pumpOn = true)
        val events = listOf(
            E.Target(5_000, 190.0), E.Target(6_000, 192.0), E.Pump(10_000, false),
            E.Reached(30_000), E.Mode(40_000, HeatMode.SuperBoost, 192.0), E.Mode(45_000, HeatMode.Off, 192.0),
        )
        assertEquals(
            listOf(
                S.SetTarget(180.0, waitUntilReached = true), S.SetHeatMode(HeatMode.Boost),
                S.Pump(10, during = listOf(TimedTarget(6, 192.0))), S.SetTarget(192.0, waitUntilReached = true),
                S.Wait(10), S.SetHeatMode(HeatMode.SuperBoost), S.Wait(5), S.Heater(false),
            ),
            RecordingConverter.toSteps(busy, events, endMs = 50_000),
        )
    }

    /** A merged pump phase shifts its "during" changes; target changes with the heater off split the pump. */
    @Test
    fun mergedDuringOffsetAndTargetWhileOffSplitsPump() {
        val heating = cold.copy(heatMode = HeatMode.Normal)
        val events = listOf(
            E.Pump(5_000, true), E.Pump(8_000, false), E.Pump(9_000, true), E.Target(11_000, 200.0), E.Pump(14_000, false),
            E.Mode(20_000, HeatMode.Off, 200.0), E.Target(21_000, 170.0), E.Pump(22_000, true), E.Target(23_000, 175.0),
            E.Pump(26_000, false), E.Mode(30_000, HeatMode.Normal, 175.0), E.Reached(40_000),
        )
        assertEquals(
            listOf(
                S.SetTarget(180.0, waitUntilReached = false), S.Wait(5), S.Pump(9, during = listOf(TimedTarget(6, 200.0))),
                S.Wait(6), S.Heater(false), S.Pump(4), S.Wait(4), S.SetTarget(175.0, waitUntilReached = true),
            ),
            RecordingConverter.toSteps(heating, events, endMs = 50_000),
        )
    }

    @Test
    fun recordsDeviceAndReplaysTheSameCommands() = runTest {
        val device = FakeVaporizer()
        val recorder = WorkflowRecorder(backgroundScope, clock = { testScheduler.currentTime })

        recorder.start(device)
        runCurrent()
        advanceTimeBy(2_000)
        device.setTargetTemp(185.0)
        device.setHeater(true)
        runCurrent()
        advanceTimeBy(30_000)
        device.mutableState.update { it.copy(currentTemp = 185.0, setpointReached = true) }
        runCurrent()
        advanceTimeBy(10_000)
        device.setPump(true)
        runCurrent()
        advanceTimeBy(20_000)
        device.setPump(false)
        runCurrent()
        assertIs<RecorderState.Recording>(recorder.state.value)

        val workflow = recorder.stop()!!
        assertIs<RecorderState.Idle>(recorder.state.value)
        assertEquals(
            listOf(S.SetTarget(185.0, waitUntilReached = true), S.Wait(10), S.Pump(20)),
            workflow.steps,
        )
        assertEquals(device.model, workflow.model)

        // Replaying on the same device yields the same commands
        device.commands.clear()
        val runner = WorkflowRunner(backgroundScope, clock = { testScheduler.currentTime })
        runner.start(workflow, device)
        advanceTimeBy(60_000)
        runCurrent()
        assertIs<RunState.Finished>(runner.state.value)
        assertEquals(listOf("target 185.0", "pump true", "pump false", "heater false"), device.commands)
    }

    /** A final "heater off" is dropped: the recorded workflow switches the heater off at the end anyway. */
    @Test
    fun finalHeaterOffIsDropped() = runTest {
        val device = FakeVaporizer()
        val recorder = WorkflowRecorder(backgroundScope, clock = { testScheduler.currentTime })
        recorder.start(device)
        runCurrent()
        device.setTargetTemp(185.0)
        device.setHeater(true)
        runCurrent()
        advanceTimeBy(20_000)
        device.setHeater(false)
        runCurrent()
        val wf = recorder.stop()!!
        assertEquals(listOf(S.SetTarget(185.0, waitUntilReached = false)), wf.steps)
        assertTrue(wf.heaterOffAtEnd)
    }

    @Test
    fun emptyRecordingGivesNull() = runTest {
        val recorder = WorkflowRecorder(backgroundScope, clock = { testScheduler.currentTime })
        recorder.start(FakeVaporizer())
        advanceTimeBy(5_000)
        assertNull(recorder.stop())
    }
}
