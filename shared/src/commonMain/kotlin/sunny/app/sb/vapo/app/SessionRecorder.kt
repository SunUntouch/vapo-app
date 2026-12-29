package sunny.app.sb.vapo.app

import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.history.RunLog
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionMarker
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.history.SessionSummary
import sunny.app.sb.vapo.history.toSessionEvents
import sunny.app.sb.vapo.util.currentTimeMillis
import sunny.app.sb.vapo.util.realtimeMillis
import sunny.app.sb.vapo.workflow.RunState

/**
 * Records the temperature course of the connected device as a [Session].
 *
 * - **Start:** when a device is connected and no session of it is open.
 * - **Samples:** every [SAMPLE_MS] while something happens (heater on, pump on, values change),
 *   otherwise at least every [IDLE_SAMPLE_SEC] s, so idle phases stay small.
 * - **Markers:** each workflow step that begins.
 * - **Run log:** the events collected by the controller's [RunLog] (workflow writes, device
 *   reports, errors) are taken into the open session on every tick and at its end.
 * - **End:** when another device is chosen, the device is disconnected, or it stays unreachable for
 *   [GRACE_MS] (a short drop with a quick reconnect continues the same session).
 * - **Saved** every [SAVE_EVERY_MS] while running and at the end, but only when the heater was on.
 * - **Times:** only the start is read from the wall clock, everything after it is the start plus the time that really
 *   passed. A wall clock set back meanwhile would otherwise stop the interim saves and the end of the session, and the
 *   curve would run backwards (inbox/vapo-app#142).
 *
 * @param label display name of a device (own name or model name), stored with the session.
 * @param clock wall clock (epoch ms)
 * @param elapsed clock for the time that passes; it never jumps, see [realtimeMillis]
 * @param runLog where the events come from; its times are those of [clock]
 */
class SessionRecorder(
    private val controller: VapoController,
    private val repo: SessionRepository,
    private val scope: CoroutineScope,
    private val label: (Vaporizer) -> String,
    private val clock: () -> Long = { currentTimeMillis() },
    private val elapsed: () -> Long = { realtimeMillis() },
    private val runLog: RunLog = controller.runLog,
) {
    private val _live = MutableStateFlow<Session?>(null)

    /** The session that is being recorded right now (null = none). */
    val live: StateFlow<Session?> = _live.asStateFlow()

    /**
     * The stored sessions without the one that is running, for the automatic backup and the sync. That one is saved every
     * minute, and with each time the whole backup was written and uploaded again (inbox/vapo-app#142). It appears here when it
     * has ended.
     */
    val finished: Flow<List<SessionSummary>> =
        combine(repo.summaries, live.map { it?.id }.distinctUntilChanged()) { all, running -> all.filterNot { it.id == running } }.distinctUntilChanged()

    private var lastStep: Pair<String, Int>? = null
    private var unreachableSince: Long? = null

    /** When the last interim save was ([elapsed]), null = none yet. */
    private var lastSave: Long? = null

    /** What the wall clock was ahead of [elapsed] when the open session began. */
    private var clockOffset = 0L

    /** The hits of the open session: time on the wall clock to second in the session. */
    private val hitSeconds = mutableMapOf<Long, Int>()

    /** Now, in the time of the open session. */
    private fun now(): Long = elapsed() + clockOffset

    private var job: Job? = null

    fun start(): Job = scope.launch {
        while (isActive) {
            tick()
            delay(SAMPLE_MS)
        }
    }.also { job = it }

    /**
     * The app ends: stops recording and stores the running session up to this moment. Without it the time since the
     * last interim save was missing, up to a minute (inbox/vapo-app#137). The caller waits for the repository.
     */
    fun close() {
        job?.cancel()
        _live.value?.let { finish(it, unreachableSince ?: now()) }
    }

    private fun tick() {
        val device = recordedDevice()
        val open = _live.value
        if (open == null)
            clockOffset = clock() - elapsed()
        val now = now()
        when {
            // Another device (or none): the open session ends
            open != null && open.address != device?.address -> finish(open, now)
            // No device: nothing can belong to a later session
            device == null -> runLog.clear()
            device.connectionState.value != ConnectionState.Connected -> onUnreachable(open, now)
            else -> record(device, open, now)
        }
    }

    /**
     * The active device, unless it is the demo device of a guided tour: no session of the user's (#18).
     * A device the user just disconnected stays recorded until its workflow has finished cancelling,
     * also when another device is active already (#106).
     */
    private fun recordedDevice(): Vaporizer? = (
        controller.closingDevice.value?.takeIf { it.address == _live.value?.address } ?: controller.activeDevice.value
        )
        ?.takeUnless { controller.tutorialActive.value && sunny.app.sb.vapo.sim.DemoBlePlatform.isDemo(it.address) }

    /** Short drops continue the session, one longer than [GRACE_MS] ends it at the moment of the drop. */
    private fun onUnreachable(open: Session?, now: Long) {
        if (open == null)
            return
        val since = unreachableSince ?: now.also { unreachableSince = it }
        if (now - since > GRACE_MS)
            finish(open, since)
        else
            _live.value = withEvents(open)
    }

    /** Takes the current state of the connected [device] into the [open] session (or a new one). */
    private fun record(device: Vaporizer, open: Session?, now: Long) {
        unreachableSince = null
        val session = open ?: Session(
            id = newId(now),
            address = device.address,
            label = label(device),
            model = device.model,
            startedAt = now,
            endedAt = now,
        ).also {
            lastStep = null
            hitSeconds.clear()
        }

        val t = ((now - session.startedAt) / 1000).toInt()
        val samples = withSample(session, device, t)
        val markers = withMarker(session, t)
        val updated = withEvents(session.copy(endedAt = now, samples = samples, markers = markers, hits = hitsOf(session, now)))
        _live.value = updated
        val saved = lastSave
        if (updated.heated && (saved == null || elapsed() - saved >= SAVE_EVERY_MS)) {
            lastSave = elapsed()
            repo.save(updated)
        }
    }

    /** Hose hits of this connection that fall into the session. Each is placed when it is new, before the wall clock can jump. */
    private fun hitsOf(session: Session, now: Long): List<Int> {
        val ahead = clock() - now
        return controller.hose.hits.value
            .map { hit -> hitSeconds.getOrPut(hit) { (hit - ahead - session.startedAt).floorDiv(1_000L).toInt() } }
            .filter { it >= 0 }
    }

    /** The samples plus one at [t] while something happens or changed, else at most every [IDLE_SAMPLE_SEC]. */
    private fun withSample(session: Session, device: Vaporizer, t: Int): List<Sample> {
        val st = device.state.value
        val sample = Sample(t, st.currentTemp, st.targetTemp, st.heaterOn, st.pumpOn)
        val last = session.samples.lastOrNull()
        val busy = sample.heater || sample.pump
        val changed = last == null || last.copy(t = 0) != sample.copy(t = 0)
        return if (busy || changed || t - last.t >= IDLE_SAMPLE_SEC) session.samples + sample else session.samples
    }

    /** The markers plus one for a workflow step that began since the last tick. */
    private fun withMarker(session: Session, t: Int): List<SessionMarker> {
        val run = controller.workflowRunner.state.value as? RunState.Running
        val step = run?.let { it.workflow.id to it.stepIndex }
        val markers = if (run != null && step != lastStep)
            session.markers + SessionMarker(t, run.workflow.name, run.stepIndex, run.step, runStart = run.planIndex == 0)
        else session.markers
        lastStep = step
        return markers
    }

    /** Takes the collected run log events into [session] (bounded to [RunLog.MAX_PER_SESSION]). */
    private fun withEvents(session: Session): Session {
        val fresh = runLog.drain()
        if (fresh.isEmpty())
            return session
        // The events have wall clock times
        val startedAt = session.startedAt + clock() - now()
        val events = (session.events + fresh.toSessionEvents(startedAt)).takeLast(RunLog.MAX_PER_SESSION)
        return session.copy(events = events)
    }

    private fun finish(open: Session, endedAt: Long) {
        // Events of the last moments (e.g. "disconnected") still belong to this session
        val session = withEvents(open)
        _live.value = null
        unreachableSince = null
        lastStep = null
        if (session.heated)
            repo.save(session.copy(endedAt = maxOf(endedAt, session.startedAt)))
        else
            // Never heated, so not worth keeping. Not the user's deletion: no marker for the history sync
            repo.delete(session.id, mark = false)
    }

    private fun newId(now: Long) = now.toString(36) + Random.nextInt(0, 36 * 36).toString(36)

    companion object {
        const val SAMPLE_MS = 2_000L
        const val IDLE_SAMPLE_SEC = 30
        const val GRACE_MS = 120_000L
        const val SAVE_EVERY_MS = 60_000L
    }
}
