package sunny.app.sb.vapo.history

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.LimitRefusal
import sunny.app.sb.vapo.workflow.RunFailure
import sunny.app.sb.vapo.workflow.StepSerializer
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * What happened, for the run log of a session. The log answers "what did the app do, and what did
 * the device report" with millisecond times, e.g. to find out why a target change of a workflow
 * did not arrive (a planned change → its write → the read-back → what the device reports later).
 *
 * The fields of [SessionEvent] used by each kind are listed here.
 */
@Serializable
enum class EventKind {
    /** A workflow starts. text = workflow name, number = steps in the execution plan. */
    RunStart,
    /** The workflow ran to the end. text = workflow name. */
    RunFinished,
    /** The workflow was stopped (by the user or a new workflow). text = workflow name. */
    RunCancelled,
    /**
     * The workflow failed. failure = why, with celsius for [RunFailureCode.HeatTimeout], and with the fields of
     * [LimitRefusal.LOG_MODE] for [RunFailureCode.AboveLimit]; text = the technical reason. The text is what is left for an unexpected error, for old entries without a code and for other readers of a backup.
     */
    RunFailed,
    /** A workflow step begins. number = index of the step (0-based). */
    StepStart,
    /**
     * The workflow wrote a target. celsius = target; number = planned second inside the pump/balloon
     * step (null for a "heat to" step); ms = elapsed milliseconds since the step began.
     */
    TargetSent,
    /** The device reports the target that was sent. celsius = target, number = attempt, ms = time since the first write. */
    TargetConfirmed,
    /** The device still reports the old target after the write. celsius = wanted, reported = device value, number = attempt. */
    TargetMismatch,
    /** The target was written again after a mismatch. celsius = target, number = attempt (2, 3, …). */
    TargetRetry,
    /** All attempts failed; the device kept another value. celsius = wanted, reported = device value. */
    TargetGaveUp,
    /** Someone else (hand, notification, device buttons) changed the target meanwhile; no retry. celsius = wanted, reported = new value. */
    TargetOverridden,
    /** The later check ([TargetConfirmed] + about 2 s) read the target again: still there. celsius = target, ms = time since the first write. */
    TargetStillSet,
    /** The later check found the old target again: the device dropped it after confirming; it is written again. celsius = wanted, reported = device value. */
    TargetReverted,
    /** The user paused the workflow. */
    Pause,
    /** The paused workflow continues. */
    Resume,
    /** "Continue" was tapped for a wait-for-tap step. */
    TapContinue,
    /** The countdown woke up late (the phone slept or was busy). ms = time between two wake-ups. */
    TickGap,
    /** The user set a target (control page, notification, widget, voice, hose stairs). celsius = target. */
    ManualTarget,
    /** The user switched the heater. number = 1 on, 0 off. */
    ManualHeater,
    /** The user switched the pump. number = 1 on, 0 off. */
    ManualPump,
    /** The device reports a new target. celsius = target. */
    DeviceTarget,
    /** The device reports the heater. number = 1 on, 0 off. */
    DeviceHeater,
    /** The device reports the pump. number = 1 on, 0 off. */
    DevicePump,
    /** A Bluetooth write went to the device. text = characteristic and data (hex, decoded where known). */
    BleWrite,
    /** Connection established. */
    Connected,
    /** Connection lost. */
    Disconnected,
    /** An error. text = technical message. */
    Error,
}

/** The known reasons of a [EventKind.RunFailed]: stored as a code, so the log shows them in the current language and unit. */
@Serializable
enum class RunFailureCode { Disconnected, HeatTimeout, UnknownStep, AboveLimit, SafetyOff, HeaterStaysOff, TooManySteps, HoseIdle, HeaterOffInWait, HeaterSwitchedOff }

/** The code of this failure in the run log, null when only its text can be stored. */
internal val RunFailure.code: RunFailureCode?
    get() = when (this) {
        RunFailure.Disconnected -> RunFailureCode.Disconnected
        RunFailure.UnknownStep -> RunFailureCode.UnknownStep
        is RunFailure.HeatTimeout -> RunFailureCode.HeatTimeout
        is RunFailure.AboveLimit -> RunFailureCode.AboveLimit
        RunFailure.SafetyOff -> RunFailureCode.SafetyOff
        RunFailure.HeaterStaysOff -> RunFailureCode.HeaterStaysOff
        RunFailure.TooManySteps -> RunFailureCode.TooManySteps
        RunFailure.HoseIdle -> RunFailureCode.HoseIdle
        RunFailure.HeaterOffInWait -> RunFailureCode.HeaterOffInWait
        RunFailure.HeaterSwitchedOff -> RunFailureCode.HeaterSwitchedOff
        is RunFailure.Unsupported, is RunFailure.Error -> null
    }

/**
 * One entry of a session's run log.
 *
 * @property t milliseconds since the start of the session
 * @property step the workflow step a [EventKind.StepStart] begins (for its description)
 * @property failure why a run failed, for [EventKind.RunFailed]
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SessionEvent(
    val t: Long,
    val kind: EventKind,
    val celsius: Double? = null,
    val number: Long? = null,
    val reported: Double? = null,
    val ms: Long? = null,
    val text: String = "",
    @Serializable(with = StepSerializer::class) val step: WorkflowStep? = null,
    // Not written into every one of thousands of entries as "failure": null
    @EncodeDefault(EncodeDefault.Mode.NEVER) val failure: RunFailureCode? = null,
) {
    /**
     * The reason of a [EventKind.RunFailed]. Entries from before inbox/vapo-app#147 hold only the text of the
     * [RunFailure] ("HeatTimeout(celsius=180.0)"); it is recognized, anything else is shown as it is.
     */
    val runFailure: RunFailure
        get() {
            val code = failure ?: RunFailureCode.entries.firstOrNull { text == it.name || text.startsWith("${it.name}(celsius=") }
            val target = celsius ?: text.substringAfter("(celsius=", "").removeSuffix(")").toDoubleOrNull()
            return when {
                code == RunFailureCode.Disconnected -> RunFailure.Disconnected
                code == RunFailureCode.UnknownStep -> RunFailure.UnknownStep
                code == RunFailureCode.SafetyOff -> RunFailure.SafetyOff
                code == RunFailureCode.HeaterStaysOff -> RunFailure.HeaterStaysOff
                code == RunFailureCode.TooManySteps -> RunFailure.TooManySteps
                code == RunFailureCode.HoseIdle -> RunFailure.HoseIdle
                code == RunFailureCode.HeaterOffInWait -> RunFailure.HeaterOffInWait
                code == RunFailureCode.HeaterSwitchedOff -> RunFailure.HeaterSwitchedOff
                code == RunFailureCode.HeatTimeout && target != null -> RunFailure.HeatTimeout(target)
                code == RunFailureCode.AboveLimit -> aboveLimit() ?: RunFailure.Error(text)
                else -> RunFailure.Error(text)
            }
        }

    private fun aboveLimit(): RunFailure.AboveLimit? {
        val mode = HeatMode.entries.getOrNull(number?.toInt() ?: return null) ?: return null
        return RunFailure.AboveLimit(LimitRefusal(mode, coolestC = reported ?: return null, limitC = celsius ?: return null))
    }
}

/**
 * Collects run log events from the controller and the workflow runner until the [SessionRecorder]
 * takes them into the open session ([drain]). Thread-safe: events come from BLE callbacks and
 * coroutines alike.
 *
 * Purely local (never leaves the phone except in a backup the user makes). Switched off by
 * [enabled], nothing is collected.
 *
 * @param clock wall clock in milliseconds (the session start is a wall clock time too)
 */
class RunLog(
    private val enabled: () -> Boolean = { true },
    private val clock: () -> Long = { sunny.app.sb.vapo.util.currentTimeMillis() },
) {
    /** An event with its wall clock time; turned into a [SessionEvent] by the recorder. */
    data class Entry(
        val atMs: Long,
        val kind: EventKind,
        val celsius: Double?,
        val number: Long?,
        val reported: Double?,
        val ms: Long?,
        val text: String,
        val step: WorkflowStep? = null,
        val failure: RunFailureCode? = null,
    )

    private val pending = MutableStateFlow<List<Entry>>(emptyList())

    val isEnabled: Boolean get() = enabled()

    /** Never throws: an entry that cannot be written must not stop the command it is about (inbox/vapo-app#134). */
    fun add(
        kind: EventKind,
        celsius: Double? = null,
        number: Long? = null,
        reported: Double? = null,
        ms: Long? = null,
        text: String = "",
        step: WorkflowStep? = null,
        failure: RunFailureCode? = null,
    ) {
        runCatching {
            if (!enabled())
                return
            val entry = Entry(clock(), kind, celsius, number, reported, ms, text, step, failure)
            // Bounded: without an open session (no device) nothing takes the entries
            pending.update { (it + entry).takeLast(MAX_PENDING) }
        }
    }

    /** The safety limit did not allow a boost mode or an offset; [text] is one of the markers in [LimitRefusal]. */
    fun addLimit(text: String, refusal: LimitRefusal) =
        add(EventKind.Error, celsius = refusal.limitC, number = refusal.mode.ordinal.toLong(), reported = refusal.coolestC, text = text)

    /** A workflow ended because of [reason]. */
    internal fun addFailure(reason: RunFailure) {
        val refusal = (reason as? RunFailure.AboveLimit)?.refusal
        add(
            EventKind.RunFailed, celsius = refusal?.limitC ?: (reason as? RunFailure.HeatTimeout)?.celsius,
            number = refusal?.mode?.ordinal?.toLong(), reported = refusal?.coolestC, text = reason.toString(), failure = reason.code,
        )
    }

    /** Takes all collected entries (oldest first) and empties the buffer. */
    fun drain(): List<Entry> = pending.getAndUpdate { emptyList() }

    /** Drops collected entries (e.g. when no device is active, so they cannot land in a later session). */
    fun clear() {
        pending.value = emptyList()
    }

    companion object {
        /** Entries kept while no session takes them. */
        const val MAX_PENDING = 200

        /** Entries per session at most (a few KB each 100); older ones are dropped first. */
        const val MAX_PER_SESSION = 3_000
    }
}

/** Converts collected entries to session events relative to [startedAt] (earlier ones count as 0). */
fun List<RunLog.Entry>.toSessionEvents(startedAt: Long): List<SessionEvent> =
    map { SessionEvent((it.atMs - startedAt).coerceAtLeast(0), it.kind, it.celsius, it.number, it.reported, it.ms, it.text, it.step, it.failure) }
