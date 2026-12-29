package sunny.app.sb.vapo.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.togglePump
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.testing.FakeVaporizer
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowExchange
import sunny.app.sb.vapo.workflow.WorkflowRunner
import sunny.app.sb.vapo.workflow.TimedTarget
import sunny.app.sb.vapo.workflow.WorkflowStep

/** Balloon profiles: averaging, margin, linked workflow steps, manual pump limit, measuring. */
class BalloonTest {

    @Test
    fun meanAndMarginPerProfile() {
        val b = BalloonProfile(name = "Big", measurementsMs = listOf(40_000))
        assertEquals(40_000, b.fillMs)
        assertEquals(38_000, b.stopMs) // 95 % by default
        val two = b.withMeasurement(42_000).copy(stopPercent = 90)
        assertEquals(41_000, two.fillMs)
        assertEquals(36_900, two.stopMs)
        // The margin is limited to sensible values
        assertEquals(20_500, two.copy(stopPercent = 10).stopMs)
        // At most 10 measurements, the oldest drops out; the last one cannot be removed
        val many = (1..12).fold(BalloonProfile(name = "x")) { p, i -> p.withMeasurement(i * 1_000L) }
        assertEquals((3..12).map { it * 1_000L }, many.measurementsMs)
        assertEquals(listOf(40_000L), b.withoutMeasurement(0).measurementsMs)
        assertEquals(listOf(42_000L), b.withMeasurement(42_000).withoutMeasurement(0).measurementsMs)
    }

    @Test
    fun linkedStepsFollowTheProfileAndImportsFindTheOwnBalloon() {
        val mine = BalloonProfile(id = "b1", name = "Big", measurementsMs = listOf(40_000))
        val w = Workflow(name = "W", steps = listOf(WorkflowStep.FillBalloon("b1", "Big", 38_000), WorkflowStep.Pump(10)))

        // New measurement / renamed → the step takes over name and stop time
        val synced = w.syncBalloon(mine.withMeasurement(44_000).copy(name = "Large"))
        assertEquals(WorkflowStep.FillBalloon("b1", "Large", 39_900), synced.steps[0])
        assertEquals(WorkflowStep.Pump(10), synced.steps[1])

        // A shared workflow (other id) links to the own balloon with the same name ...
        val shared = Workflow(name = "S", steps = listOf(WorkflowStep.FillBalloon("other", "big", 30_000)))
        assertEquals(WorkflowStep.FillBalloon("b1", "Big", 38_000), shared.relinkBalloons(listOf(mine)).steps[0])
        // ... and keeps its own time without one
        assertEquals(shared, shared.relinkBalloons(emptyList()))

        // The step travels in the exchange format and needs a pump
        val back = assertNotNull(WorkflowExchange.parse(WorkflowExchange.toFile(listOf(w)))).single()
        assertEquals(w.steps, back.steps)
        assertEquals(setOf(Capability.Pump), w.requiredCapabilities)
        assertEquals(48, w.fixedDurationSec)
    }

    @Test
    fun balloonStepPumpsForTheExactStopTime() = runTest {
        val device = FakeVaporizer()
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        runner.start(Workflow(name = "B", heaterOffAtEnd = false, steps = listOf(WorkflowStep.FillBalloon("b1", "Big", 12_345))), device)
        runCurrent()
        assertTrue(device.state.value.pumpOn)
        advanceTimeBy(12_300)
        runCurrent()
        assertTrue(device.state.value.pumpOn, "still filling before 12.345 s")
        advanceTimeBy(100)
        runCurrent()
        assertTrue(!device.state.value.pumpOn, "off after 12.345 s")
        assertTrue(runner.state.value is RunState.Finished)
    }

    @Test
    fun balloonStepChangesTheTargetWhileFilling() = runTest {
        val device = FakeVaporizer()
        val runner = WorkflowRunner(this, clock = { testScheduler.currentTime })
        val step = WorkflowStep.FillBalloon("b1", "Big", 12_345, listOf(TimedTarget(5, 205.0)))
        runner.start(Workflow(name = "B", heaterOffAtEnd = false, steps = listOf(step)), device)
        runCurrent()
        val before = device.state.value.targetTemp
        advanceTimeBy(4_500)
        runCurrent()
        assertEquals(before, device.state.value.targetTemp, "not yet after 4.5 s")
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(205.0, device.state.value.targetTemp, "changed 5 s into the balloon")
        assertTrue(device.state.value.pumpOn)
    }

    private val noHardware = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
        }
        override fun connectionTo(address: String): BleConnection = error("no hardware")
    }

    private fun demoVolcano() = FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid)

    @Test
    fun manualPumpStopsAtTheBalloonLimit() = runTest {
        var limit: Long? = 5_000
        val c = VapoController(
            DemoBlePlatform(noHardware, backgroundScope) { true },
            backgroundScope,
            manualPumpLimitMs = { limit },
            clock = { testScheduler.currentTime },
        )
        c.connect(demoVolcano())
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)

        c.togglePump()
        advanceTimeBy(1_100)
        assertTrue(device.state.value.pumpOn)
        assertEquals(4, c.pumpAutoStopInSec.value)
        advanceTimeBy(4_400)
        assertTrue(!device.state.value.pumpOn, "stopped at the balloon limit")
        assertNull(c.pumpAutoStopInSec.value)
        assertEquals(AppMessage.PumpAutoStopped, c.message.value)

        // Without a balloon chosen the pump runs on
        limit = null
        c.togglePump()
        advanceTimeBy(10_000)
        assertTrue(device.state.value.pumpOn)
        assertNull(c.pumpAutoStopInSec.value)
        c.togglePump()
        c.disconnect()
    }

    @Test
    fun measuringRunsThePumpUntilFull() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        c.connect(demoVolcano())
        advanceTimeBy(2_000)
        val device = assertNotNull(c.activeDevice.value)

        c.startBalloonMeasure()
        advanceTimeBy(41_250)
        assertTrue(device.state.value.pumpOn)
        assertEquals(41_250, c.finishBalloonMeasure())
        advanceTimeBy(500)
        assertTrue(!device.state.value.pumpOn)
        assertNull(c.balloonMeasureMs.value)

        // A forgotten "full" ends after 3 minutes
        c.startBalloonMeasure()
        advanceTimeBy(BalloonProfile.MAX_MEASURE_MS + 1_000)
        assertTrue(!device.state.value.pumpOn)
        assertNull(c.balloonMeasureMs.value)
        assertEquals(AppMessage.BalloonMeasureTooLong, c.message.value)
        c.disconnect()
    }
}
