package sunny.app.sb.vapo.workflow

import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.storage.EnumWithFallback
import sunny.app.sb.vapo.storage.MAX_REPLACED

/**
 * A workflow (command chain): a sequence of steps executed one after another on the device.
 * Example: heat to 180 °C → pump 30 s → heat to 190 °C → pump 30 s.
 *
 * Workflows are stored as JSON (see [WorkflowRepository]). New step types are added as further
 * subclasses of [WorkflowStep]; old files stay readable, and older apps show such a step as
 * [WorkflowStep.Unknown] and do not run the workflow.
 */
/**
 * Protection of a workflow against accidents (like the alarm lock of Smart Sunrise): [Delete] only
 * blocks deleting, [Full] also blocks editing. Running, copying and the favorite star always work.
 */
@Serializable(with = WorkflowLockSerializer::class)
enum class WorkflowLock { None, Delete, Full }

/** A lock only a newer app knows protects as much as possible; the user can always open it. */
internal object WorkflowLockSerializer : EnumWithFallback<WorkflowLock>("WorkflowLock", WorkflowLock.entries, WorkflowLock.Full)

@Serializable
data class Workflow(
    val id: String = newId(),
    val name: String,
    /** Device the workflow is meant for; null = all devices. */
    val model: DeviceModel? = null,
    val steps: List<@Serializable(with = StepSerializer::class) WorkflowStep> = emptyList(),
    /** Turn the heater off at the end, also on cancel or failure. */
    val heaterOffAtEnd: Boolean = true,
    /** Marked with ⭐: shown first on the control page. */
    val favorite: Boolean = false,
    val lock: WorkflowLock = WorkflowLock.None,
    /** How often the workflow was started. */
    val runCount: Int = 0,
    /** Last start (epoch milliseconds), null = never. */
    val lastRunAt: Long? = null,
    /**
     * Last change by the user (saved, ⭐, lock, copied, brought back after a deletion), epoch ms; 0 = never (the
     * examples and everything stored before inbox/vapo-app#128). Starts ([runCount], [lastRunAt]), the own order
     * and balloon updates do not count. For the history sync; made by [sunny.app.sb.vapo.storage.ChangeTimes].
     */
    val changedAt: Long = 0,
    /**
     * Last change of the content ([hasContentOf]), null = the same as [changedAt]. Content, ⭐ and lock have times of their own, because
     * a change of one only carries the others along: it must not undo what the other device did to them (inbox/vapo-app#141).
     */
    val contentAt: Long? = null,
    /** Last change of [favorite], null = the same as [changedAt]. */
    val favoriteAt: Long? = null,
    /** Last change of [lock], null = the same as [changedAt]. */
    val lockAt: Long? = null,
    /**
     * The times of the versions this content was made from, newest first, at most [MAX_REPLACED]. With them the history sync
     * tells a later version from one made on the other device at the same time (inbox/vapo-app#141). The times of replaced locks are
     * among them, too, for the deletion marker. Empty for a new workflow and for one changed by an app that did not know this yet.
     */
    val replaced: List<Long> = emptyList(),
) {
    /** Names the version of the content. */
    val contentVersion: Long get() = contentAt ?: changedAt

    /** The time of the last ⭐ on or off. */
    val favoriteVersion: Long get() = favoriteAt ?: changedAt

    /** The time of the last change of the lock. */
    val lockVersion: Long get() = lockAt ?: changedAt

    /** The times of this version and of those it was made from, newest first. */
    val versions: List<Long> get() = (listOf(changedAt, contentVersion, lockVersion) + replaced).distinct()

    /** This workflow as the user's change of [old] at [at]; what is the same as in [old] keeps its time. */
    fun changedFrom(old: Workflow, at: Long): Workflow = copy(
        changedAt = at,
        contentAt = old.contentVersion.takeIf { hasContentOf(old) },
        favoriteAt = old.favoriteVersion.takeIf { favorite == old.favorite },
        lockAt = old.lockVersion.takeIf { lock == old.lock },
        replaced = when {
            !hasContentOf(old) -> old.versions.take(MAX_REPLACED)
            lock != old.lock && old.lockVersion != old.contentVersion -> (listOf(old.lockVersion) + old.replaced).distinct().take(MAX_REPLACED)
            else -> old.replaced
        },
    )

    /** This workflow without the times of its changes, as if it had never been changed. */
    fun withoutTimes(): Workflow = copy(changedAt = 0, contentAt = null, favoriteAt = null, lockAt = null, replaced = emptyList())

    /** What the workflow does is the same as in [other] (name, device, steps); star, lock, runs and times do not count. */
    fun hasContentOf(other: Workflow): Boolean =
        name == other.name && model == other.model && steps == other.steps && heaterOffAtEnd == other.heaterOffAtEnd

    /** A newer app made it with something this version does not know: it must not run, see [WorkflowStep.Unknown]. */
    val hasUnknownStep: Boolean get() = steps.any { it is WorkflowStep.Unknown }

    /** Its repeats unroll to more than [MAX_PLAN_STEPS] steps: it must not run, and [executionPlan] is cut off. */
    val hasTooManySteps: Boolean get() = !fitsIntoPlan()

    val canDelete: Boolean get() = lock == WorkflowLock.None
    val canEdit: Boolean get() = lock != WorkflowLock.Full

    /**
     * Target temperatures in the order they are set (including targets changed while pumping), for
     * the small temperature profile in the lists.
     */
    val targetProfile: List<Double>
        get() = executionPlan().map { it.step }.flatMap { step ->
            when (step) {
                is WorkflowStep.SetTarget -> listOf(step.celsius)
                else -> step.duringTargets.map { it.celsius }
            }
        }

    /** Number of pump steps (shown as 💨×n). */
    val pumpCount: Int get() = executionPlan().count { it.step is WorkflowStep.Pump || it.step is WorkflowStep.FillBalloon }

    /** Required device capabilities (e.g. pump), derived from the steps. */
    val requiredCapabilities: Set<Capability>
        get() = steps.mapNotNull { it.requiredCapability }.toSet()

    /** Rough minimum duration in seconds (without heat-up times), for display. */
    val fixedDurationSec: Int
        get() = executionPlan().map { it.step }.sumOf {
            when (it) {
                is WorkflowStep.Wait -> it.seconds
                is WorkflowStep.Pump -> it.seconds
                is WorkflowStep.FillBalloon -> ((it.ms + 999) / 1_000).toInt()
                else -> 0
            }
        }

    companion object {
        fun newId(): String = Random.nextLong().toULong().toString(36)
    }
}

/** A single step of a [Workflow]. `@SerialName` = stable type name in the JSON. */
@Serializable
sealed interface WorkflowStep {

    /**
     * Set the target temperature and switch the heater on. Optionally wait until it is reached
     * (±[WorkflowRunner.TEMP_TOLERANCE] °C), at most [WorkflowRunner.MAX_HEAT_WAIT_MS].
     */
    @Serializable
    @SerialName("target")
    data class SetTarget(val celsius: Double, val waitUntilReached: Boolean = true) : WorkflowStep

    /** Switch the heater on or off. */
    @Serializable
    @SerialName("heater")
    data class Heater(val on: Boolean) : WorkflowStep

    /** Just wait (e.g. hold time). */
    @Serializable
    @SerialName("wait")
    data class Wait(val seconds: Int) : WorkflowStep

    /**
     * Run the pump for [seconds] seconds (Volcano). Reliably stopped on cancel.
     * [during]: target changes while pumping (e.g. already heating towards the next balloon stage),
     * each [TimedTarget.atSec] seconds after the pump started. Old files without it stay valid.
     */
    @Serializable
    @SerialName("pump")
    data class Pump(val seconds: Int, val during: List<TimedTarget> = emptyList()) : WorkflowStep

    /** Change the heat mode, e.g. boost (Venty). */
    @Serializable
    @SerialName("heatMode")
    data class SetHeatMode(val mode: HeatMode) : WorkflowStep

    /** Show a notice (snackbar; optionally also a notification that watches pass on). */
    @Serializable
    @SerialName("notify")
    data class Notify(val text: String) : WorkflowStep

    /**
     * Repeat the [steps] steps before this one [times] more times (so they run [times] + 1 times
     * in all). Steps that are repeats themselves are repeated with their repetitions.
     */
    @Serializable
    @SerialName("repeat")
    data class Repeat(val steps: Int, val times: Int) : WorkflowStep

    /**
     * Pump until the balloon of a measured profile is full. Linked to the profile by [profileId]:
     * a new measurement updates [name] and [ms] in every workflow. [ms] is the stop time (already
     * including the profile's safety margin) and also travels when the workflow is shared.
     * [during]: target changes while the balloon fills, as with [Pump.during]. Old files without
     * it stay valid.
     */
    @Serializable
    @SerialName("balloon")
    data class FillBalloon(
        val profileId: String,
        val name: String,
        val ms: Long,
        val during: List<TimedTarget> = emptyList(),
    ) : WorkflowStep

    /** Pause until the user taps "continue" (e.g. to change the balloon); [text] says why. */
    @Serializable
    @SerialName("waitTap")
    data class WaitForTap(val text: String = "") : WorkflowStep

    /**
     * A step this version cannot read, from a newer app ([json] = as it stands in the file, and written back like
     * that, so updating the app makes it usable again). A workflow with such a step never runs, not even without the
     * step: it could be the one that switches the heater or the pump off (inbox/vapo-app#140).
     */
    @Serializable
    @SerialName("unknown")
    data class Unknown(val json: JsonObject) : WorkflowStep
}

/** One step of the execution plan: the step and its index in [Workflow.steps]. */
data class PlannedStep(val index: Int, val step: WorkflowStep)

/**
 * The steps in the order they run, with [WorkflowStep.Repeat] unrolled: a repeat appends the
 * already planned run of the [WorkflowStep.Repeat.steps] steps before it, [WorkflowStep.Repeat.times]
 * times. Repeat steps themselves do not appear in the plan.
 *
 * Repeats of repeats multiply, so a few of them in a shared file could fill the whole memory (inbox/vapo-app#136). The plan
 * therefore ends at [MAX_PLAN_STEPS]. That is enough to show such a workflow; it never runs ([Workflow.hasTooManySteps]).
 */
fun Workflow.executionPlan(): List<PlannedStep> {
    val plan = mutableListOf<PlannedStep>()
    /** Where the run of each step starts in the plan. */
    val startOf = IntArray(steps.size)
    steps.forEachIndexed { i, step ->
        startOf[i] = plan.size
        if (step is WorkflowStep.Repeat) {
            val first = (i - step.steps.coerceIn(0, i)).coerceAtLeast(0)
            val block = plan.subList(startOf[first], plan.size).toList()
            repeat(step.times.coerceIn(0, MAX_REPEATS)) {
                plan += block.take(MAX_PLAN_STEPS - plan.size)
            }
        } else if (plan.size < MAX_PLAN_STEPS) {
            plan += PlannedStep(i, step)
        }
    }
    return plan
}

/** Whether the whole plan has at most [MAX_PLAN_STEPS] steps. Only counts, like [executionPlan] but without building it. */
private fun Workflow.fitsIntoPlan(): Boolean {
    var size = 0L
    val startOf = LongArray(steps.size)
    steps.forEachIndexed { i, step ->
        startOf[i] = size
        size += when (step) {
            is WorkflowStep.Repeat -> (size - startOf[i - step.steps.coerceIn(0, i)]) * step.times.coerceIn(0, MAX_REPEATS)
            else -> 1
        }
        if (size > MAX_PLAN_STEPS)
            return false
    }
    return true
}

/** Upper limit for [WorkflowStep.Repeat.times] (protects against huge plans). */
const val MAX_REPEATS = 50

/**
 * Most steps a workflow may run, repeats unrolled. Far more than anyone needs (50 repeats of a block of 50 steps are half of
 * it), and still small enough to build and draw at once.
 */
const val MAX_PLAN_STEPS = 5_000

/** A target change [atSec] seconds into a pump step (see [WorkflowStep.Pump.during]). */
@Serializable
data class TimedTarget(val atSec: Int, val celsius: Double)

/** Target changes while pumping (pump and balloon steps); empty for every other step. */
val WorkflowStep.duringTargets: List<TimedTarget>
    get() = when (this) {
        is WorkflowStep.Pump -> during
        is WorkflowStep.FillBalloon -> during
        else -> emptyList()
    }

/**
 * Length of a pump or balloon step in whole seconds (a balloon's started second counts), the
 * range in which target changes can sit; null for steps that do not pump.
 */
val WorkflowStep.pumpLengthSec: Int?
    get() = when (this) {
        is WorkflowStep.Pump -> seconds
        is WorkflowStep.FillBalloon -> ((ms + 999) / 1_000).toInt()
        else -> null
    }

/**
 * The balloon step with a new profile, [name] and length [ms]. The target changes while it fills move
 * along **proportionally** (like keyframes when a clip is time-stretched): a change at 90 % of the old
 * balloon lands at 90 % of the new one, so "pre-heat shortly before the end" stays shortly before the
 * end. Before, the changes kept their second: after a new, shorter measurement they could lie behind
 * the end of the balloon and were never sent (the device stayed at the start temperature).
 */
fun WorkflowStep.FillBalloon.withLength(profileId: String, name: String, ms: Long): WorkflowStep.FillBalloon {
    val oldMs = this.ms
    val scaled = if (oldMs <= 0 || oldMs == ms) {
        during
    } else {
        during.map { t -> t.copy(atSec = (t.atSec * ms.toDouble() / oldMs).roundToInt()) }
    }
    return copy(profileId = profileId, name = name, ms = ms).withDuring(scaled).withDuringInRange() as WorkflowStep.FillBalloon
}

/**
 * The step with its target changes while pumping moved into the step (0 until the last started
 * second, see [pumpLengthSec]). Repairs workflows stored before [withLength] existed, whose changes
 * may lie behind the end; the timeline showed those at the end, but they were never sent.
 */
fun WorkflowStep.withDuringInRange(): WorkflowStep {
    val length = pumpLengthSec ?: return this
    val last = (length - 1).coerceAtLeast(0)
    if (duringTargets.all { it.atSec in 0..last })
        return this
    return withDuring(duringTargets.map { it.copy(atSec = it.atSec.coerceIn(0, last)) })
}

/** The workflow with every step's target changes moved into its step (see [WorkflowStep.withDuringInRange]). */
fun Workflow.withDuringInRange(): Workflow {
    val repaired = steps.map { it.withDuringInRange() }
    return if (repaired == steps) this else copy(steps = repaired)
}

/** The same step with other target changes while pumping; steps that do not pump stay as they are. */
fun WorkflowStep.withDuring(during: List<TimedTarget>): WorkflowStep = when (this) {
    is WorkflowStep.Pump -> copy(during = during)
    is WorkflowStep.FillBalloon -> copy(during = during)
    else -> this
}

/**
 * The target temperature in force just before step [index] (last target set, also while pumping),
 * or null if none was set yet.
 */
fun List<WorkflowStep>.targetBefore(index: Int): Double? =
    take(index.coerceIn(0, size)).flatMap { step ->
        when (step) {
            is WorkflowStep.SetTarget -> listOf(step.celsius)
            else -> step.duringTargets.map { it.celsius }
        }
    }.lastOrNull()

/**
 * The target temperature in force [atSec] seconds into step [index]: the last change of that step
 * up to then, otherwise [targetBefore]. A new target takes this value over, so following targets
 * do not start from scratch.
 */
fun List<WorkflowStep>.targetAt(index: Int, atSec: Int): Double? =
    getOrNull(index)?.duringTargets?.filter { it.atSec <= atSec }?.maxByOrNull { it.atSec }?.celsius
        ?: targetBefore(index)

/** Capability a step requires from the device. */
val WorkflowStep.requiredCapability: Capability?
    get() = when (this) {
        is WorkflowStep.Pump -> Capability.Pump
        is WorkflowStep.FillBalloon -> Capability.Pump
        is WorkflowStep.SetHeatMode -> if (mode == HeatMode.Boost || mode == HeatMode.SuperBoost) Capability.BoostModes else null
        else -> null
    }

/** Short description for lists and the status banner, in the language of [s] and temperature [unit]. */
fun WorkflowStep.describe(s: Strings, unit: TempUnit = TempUnit.Celsius): String = when (this) {
    is WorkflowStep.SetTarget -> s.degrees(celsius, unit).let { if (waitUntilReached) s.heatTo(it) else s.setTo(it) }
    is WorkflowStep.Heater -> if (on) s.heaterOnStep else s.heaterOffStep
    is WorkflowStep.Wait -> s.waitSeconds(seconds)
    is WorkflowStep.Pump -> s.pumpSeconds(seconds) +
        during.joinToString("") { " · " + s.pumpDuring(it.atSec, s.degrees(it.celsius, unit)) }
    is WorkflowStep.SetHeatMode -> when (mode) {
        HeatMode.Off -> s.heaterOffStep
        HeatMode.Normal -> s.normalModeStep
        HeatMode.Boost -> s.modeBoost
        HeatMode.SuperBoost -> s.modeSuperBoost
    }
    is WorkflowStep.Notify -> s.notifyStep(text)
    is WorkflowStep.Repeat -> s.repeatStep(steps, times)
    is WorkflowStep.WaitForTap -> s.waitTapStep(text)
    is WorkflowStep.Unknown -> s.unknownStep
    is WorkflowStep.FillBalloon -> s.balloonStep(name, s.secTenths(ms)) +
        during.joinToString("") { " · " + s.pumpDuring(it.atSec, s.degrees(it.celsius, unit)) }
}

/**
 * Example workflows for the very first start. Created in the language active at that moment;
 * afterwards they are ordinary user data (renaming is up to the user).
 */
object DefaultWorkflows {
    /** [workflow] is an example the user never edited (in either language). */
    fun isExample(workflow: Workflow): Boolean =
        listOf(De, En).any { language -> all(language).any { it.id == workflow.id && it.hasContentOf(workflow) } }

    /** [workflow] is an example exactly as a new installation creates it: never edited, starred, locked or started. */
    fun isUntouched(workflow: Workflow): Boolean =
        workflow.changedAt == 0L && workflow.runCount == 0 && !workflow.favorite && workflow.canDelete && isExample(workflow)

    @Suppress("MagicNumber") // contents of the sample workflows
    fun all(s: Strings): List<Workflow> = listOf(
        Workflow(
            id = "default-volcano-stairs",
            name = s.exampleBalloonStairs,
            model = DeviceModel.VolcanoHybrid,
            steps = listOf(
                WorkflowStep.SetTarget(175.0),
                WorkflowStep.Pump(30),
                WorkflowStep.SetTarget(185.0),
                WorkflowStep.Pump(30),
                WorkflowStep.SetTarget(195.0),
                WorkflowStep.Pump(30),
                WorkflowStep.Notify(s.exampleThreeBalloons),
            ),
        ),
        Workflow(
            id = "default-venty-session",
            name = s.exampleVentyBoost,
            model = DeviceModel.Venty,
            steps = listOf(
                WorkflowStep.SetTarget(180.0),
                WorkflowStep.Notify(s.exampleReady),
                WorkflowStep.Wait(120),
                WorkflowStep.SetHeatMode(HeatMode.Boost),
                WorkflowStep.Wait(60),
            ),
        ),
    )
}
