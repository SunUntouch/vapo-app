package sunny.app.sb.vapo.history

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.SessionRecorder
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.toggleHeater
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/** Sessions recorded from the demo Volcano with virtual time. */
class SessionRecorderTest {

    private val noHardware = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
        }
        override fun connectionTo(address: String): BleConnection = error("no hardware")
    }

    @Test
    fun recordsHeatingAndPumpAndSavesOnDisconnect() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        val store = InMemoryTextStore()
        val repo = SessionRepository(store, backgroundScope).apply { load() }
        val rec = SessionRecorder(c, repo, backgroundScope, label = { "Kitchen" }, clock = { currentTime }, elapsed = { currentTime })
        rec.start()

        c.connect(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid))
        advanceTimeBy(4_000)
        c.command { setTargetTemp(180.0) }
        c.toggleHeater()
        advanceTimeBy(60_000) // demo heats 5 °C/s
        c.command { setPump(true) }
        advanceTimeBy(20_000)
        c.command { setPump(false) }
        advanceTimeBy(10_000)

        val live = assertNotNull(rec.live.value)
        assertEquals("Kitchen", live.label)
        val stats = live.stats()
        assertTrue(stats.heatingSec in 80..95, "heating ${stats.heatingSec}")
        assertTrue(stats.pumpSec in 18..22, "pump ${stats.pumpSec}")
        assertEquals(1, stats.pumpPhases)
        assertEquals(180.0, stats.maxTarget)
        assertTrue((stats.maxTemp ?: 0.0) >= 175.0)

        // "Disconnect" ends and stores the session
        c.disconnect()
        advanceTimeBy(4_000)
        assertNull(rec.live.value)
        val saved = repo.summaries.value.single()
        assertEquals(live.id, saved.id)
        assertNotNull(repo.get(saved.id)).also { assertTrue(it.samples.size > 10) }

        // The run log went into the stored session: connection, manual heater, what the device
        // reported, and the writes over the air (the Volcano target decoded)
        val kinds = assertNotNull(repo.get(saved.id)).events.map { it.kind }.toSet()
        listOf(EventKind.Connected, EventKind.ManualHeater, EventKind.DeviceHeater, EventKind.DeviceTarget, EventKind.DevicePump, EventKind.BleWrite)
            .forEach { assertTrue(it in kinds, "$it in $kinds") }
        val targetWrite = assertNotNull(repo.get(saved.id)).events.first { it.kind == EventKind.BleWrite && "180.0 °C" in it.text }
        assertTrue(targetWrite.text.startsWith("Target temp"), "no time or arrow in front: ${targetWrite.text}")
    }

    /** The app closes: the time since the last interim save (up to a minute) was missing (inbox/vapo-app#137, F19). */
    @Test
    fun closingStoresTheRunningSessionUpToNow() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        val repo = SessionRepository(InMemoryTextStore(), backgroundScope).apply { load() }
        val rec = SessionRecorder(c, repo, backgroundScope, label = { "Kitchen" }, clock = { currentTime }, elapsed = { currentTime })
        rec.start()
        c.connect(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid))
        advanceTimeBy(4_000)
        c.toggleHeater()
        advanceTimeBy(50_000)
        rec.close()
        assertTrue(repo.flush())
        assertNull(rec.live.value)
        assertEquals(currentTime, repo.summaries.value.single().endedAt)
        // And nothing is recorded any more
        advanceTimeBy(10_000)
        assertNull(rec.live.value)
        c.disconnect()
    }

    /**
     * The wall clock is set back by an hour in the middle: the interim saves, the curve and the end of the session go on as if
     * nothing had happened (inbox/vapo-app#142, F18).
     */
    @Test
    fun aClockSetBackStopsNeitherTheSavesNorTheEndOfTheSession() = runTest {
        val demo = DemoBlePlatform(noHardware, backgroundScope) { true }
        val conn = DroppingConnection(demo.connectionTo(DemoBlePlatform.VOLCANO_ADDRESS))
        val platform = object : BlePlatform {
            override val scanner = demo.scanner
            override fun connectionTo(address: String): BleConnection = conn
        }
        var setBack = 0L
        val wallClock = { 1_796_551_200_000L + currentTime - setBack }
        val c = VapoController(platform, backgroundScope, clock = { testScheduler.currentTime })
        val log = RunLog(clock = wallClock)
        val repo = SessionRepository(InMemoryTextStore(), backgroundScope).apply { load() }
        val rec = SessionRecorder(c, repo, backgroundScope, label = { "x" }, clock = wallClock, elapsed = { currentTime }, runLog = log)
        rec.start()
        c.connect(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid))
        advanceTimeBy(4_000)
        c.toggleHeater()
        advanceTimeBy(120_000)
        val before = repo.summaries.value.single()

        setBack = 3_600_000
        advanceTimeBy(120_000)
        val after = repo.summaries.value.single()
        assertTrue(after.endedAt - before.endedAt in 60_000..130_000, "saved on: ${after.endedAt - before.endedAt} ms later")
        val times = assertNotNull(rec.live.value).samples.map { it.t }
        assertEquals(times.sorted(), times)

        conn.failures = 1_000
        conn.disconnect()
        log.add(EventKind.Disconnected)
        advanceTimeBy(SessionRecorder.GRACE_MS + 10_000)
        assertNull(rec.live.value, "the session ends although the clock was set back")
        val saved = repo.summaries.value.single()
        assertTrue(saved.stats.durationSec in 240..246, "4 minutes and a few seconds: ${saved.stats.durationSec}")
        // The run log has wall clock times: its last entry, the drop, lies at the end of the session and not an hour before
        val drop = assertNotNull(repo.get(saved.id)).events.single()
        assertTrue(drop.t in 240_000..250_000, "${drop.t}")
        c.disconnect()
    }

    /** The automatic backup listens to this: it must not run with every interim save (inbox/vapo-app#142, F11). */
    @Test
    fun theRunningSessionIsNoChangeUntilItEnds() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        val repo = SessionRepository(InMemoryTextStore(), backgroundScope).apply { load() }
        val old = Session("old", "AA", "Volcano", DeviceModel.VolcanoHybrid, 1, 2, samples = listOf(Sample(0, heater = true)))
        repo.save(old)
        val rec = SessionRecorder(c, repo, backgroundScope, label = { "x" }, clock = { currentTime }, elapsed = { currentTime })
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch { rec.finished.collect { all -> seen += all.map { "${it.id} ${it.note}" } } }
        rec.start()
        c.connect(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid))
        advanceTimeBy(4_000)
        c.toggleHeater()
        advanceTimeBy(300_000)
        val id = assertNotNull(rec.live.value).id
        assertEquals(setOf("old", id), repo.summaries.value.map { it.id }.toSet(), "the interim saves are there")
        assertEquals(listOf(listOf("old ")), seen)
        // Another change counts at once
        repo.annotate("old", "fruity", 0)
        advanceTimeBy(10)
        assertEquals(listOf("old fruity"), seen.last())
        c.disconnect()
        advanceTimeBy(4_000)
        assertEquals(listOf("$id ", "old fruity"), seen.last())
        assertEquals(3, seen.size, "$seen")
    }

    @Test
    fun sessionWithoutHeatingIsNotKept() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        val repo = SessionRepository(InMemoryTextStore(), backgroundScope)
        val rec = SessionRecorder(c, repo, backgroundScope, label = { "x" }, clock = { currentTime }, elapsed = { currentTime })
        rec.start()
        c.connect(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid))
        advanceTimeBy(120_000)
        c.disconnect()
        advanceTimeBy(4_000)
        assertEquals(emptyList(), repo.summaries.value)
        // Nobody deleted anything: no deletion marker for the history sync (inbox/vapo-app#128)
        assertEquals(emptyList(), repo.deleted.value)
    }

    /** Demo Volcano connection that refuses the next [failures] connect attempts (out of reach). */
    private class DroppingConnection(private val delegate: BleConnection) : BleConnection by delegate {
        var failures = 0
        override suspend fun connect() {
            if (failures-- > 0) throw sunny.app.sb.vapo.ble.BleException("out of reach")
            delegate.connect()
        }
    }

    @Test
    fun shortDropContinuesTheSessionALongOneEndsIt() = runTest {
        val demo = DemoBlePlatform(noHardware, backgroundScope) { true }
        val conn = DroppingConnection(demo.connectionTo(DemoBlePlatform.VOLCANO_ADDRESS))
        val platform = object : BlePlatform {
            override val scanner = demo.scanner
            override fun connectionTo(address: String): BleConnection = conn
        }
        val c = VapoController(platform, backgroundScope, clock = { testScheduler.currentTime })
        val repo = SessionRepository(InMemoryTextStore(), backgroundScope)
        val rec = SessionRecorder(c, repo, backgroundScope, label = { "x" }, clock = { currentTime }, elapsed = { currentTime })
        rec.start()
        c.connect(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid))
        advanceTimeBy(4_000)
        c.toggleHeater()
        advanceTimeBy(10_000)
        val id = assertNotNull(rec.live.value).id

        // A drop with a quick reconnect: the same session goes on
        conn.disconnect()
        advanceTimeBy(6_000)
        assertEquals(id, assertNotNull(rec.live.value).id)

        // The device stays out of reach: the session waits for the grace time, then ends at the drop
        conn.failures = 1_000
        val droppedAt = currentTime
        conn.disconnect()
        advanceTimeBy(SessionRecorder.GRACE_MS - 10_000)
        assertEquals(id, assertNotNull(rec.live.value).id)
        advanceTimeBy(20_000)
        assertNull(rec.live.value)
        val saved = repo.summaries.value.single()
        assertEquals(id, saved.id)
        assertTrue(saved.endedAt in droppedAt..droppedAt + SessionRecorder.SAMPLE_MS + 500, "ended ${saved.endedAt - droppedAt} ms after the drop")
        c.disconnect()
    }

    @Test
    fun marksEveryWorkflowStepAndSamplesIdlePhasesRarely() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        val repo = SessionRepository(InMemoryTextStore(), backgroundScope)
        val rec = SessionRecorder(c, repo, backgroundScope, label = { "x" }, clock = { currentTime }, elapsed = { currentTime })
        rec.start()
        c.connect(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid))
        advanceTimeBy(10_000)

        // Idle (heater and pump off, nothing changes): a sample at most every IDLE_SAMPLE_SEC
        advanceTimeBy(120_000)
        val idle = assertNotNull(rec.live.value).samples
        assertTrue(idle.size <= 10, "idle samples: ${idle.size}")
        idle.zipWithNext().filter { (a, b) -> a.copy(t = 0) == b.copy(t = 0) }
            .forEach { (a, b) -> assertTrue(b.t - a.t >= SessionRecorder.IDLE_SAMPLE_SEC, "idle gap ${a.t}..${b.t}") }

        val flow = Workflow(id = "w", name = "Two waits", steps = listOf(WorkflowStep.Wait(5), WorkflowStep.Wait(5)), heaterOffAtEnd = false)
        c.startWorkflow(flow)
        advanceTimeBy(20_000)
        val markers = assertNotNull(rec.live.value).markers
        assertEquals(listOf(0, 1), markers.map { it.stepIndex })
        assertEquals(listOf("Two waits", "Two waits"), markers.map { it.workflow })
        assertEquals(listOf(WorkflowStep.Wait(5), WorkflowStep.Wait(5)), markers.map { it.step })
        c.disconnect()
    }

    /** "Disconnect" during a workflow: its cancellation still lands in the stored session (inbox/vapo-app#106). */
    @Test
    fun disconnectDuringWorkflowKeepsTheCancellationInTheSession() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope, clock = { testScheduler.currentTime })
        val repo = SessionRepository(InMemoryTextStore(), backgroundScope).apply { load() }
        val rec = SessionRecorder(c, repo, backgroundScope, label = { "x" }, clock = { currentTime }, elapsed = { currentTime })
        rec.start()
        c.connect(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid))
        advanceTimeBy(4_000)
        val flow = Workflow(
            id = "w", name = "Heat and wait",
            steps = listOf(WorkflowStep.SetTarget(180.0, waitUntilReached = false), WorkflowStep.Wait(300)),
            heaterOffAtEnd = true,
        )
        c.startWorkflow(flow)
        advanceTimeBy(30_000)
        assertNotNull(rec.live.value)

        c.disconnect()
        assertNull(c.activeDevice.value, "the UI goes back to the start screen at once")
        advanceTimeBy(10_000)

        val events = assertNotNull(repo.get(repo.summaries.value.single().id)).events
        val kinds = events.map { it.kind }
        assertTrue(EventKind.RunCancelled in kinds, "$kinds")
        // The switch-off at the end went out over the air while the session was still open
        assertTrue(kinds.indexOf(EventKind.RunCancelled) > kinds.indexOf(EventKind.RunStart), "$kinds")
    }
}
