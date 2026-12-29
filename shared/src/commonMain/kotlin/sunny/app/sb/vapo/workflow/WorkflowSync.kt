package sunny.app.sb.vapo.workflow

import sunny.app.sb.vapo.storage.MAX_REPLACED
import sunny.app.sb.vapo.storage.VapoJson

private const val BASE_36 = 36

/**
 * What the history sync does with a workflow whose content was changed on both devices: the later version keeps the id, the
 * other one stays as a copy.
 *
 * @param ownSuffix added to the name of a copy of the version made here, e.g. " (PC)"
 * @param otherSuffix the same for the other device
 * @param first the first sync after switching on: a version replaced here stays as a copy in any case. Workflows stored before
 *   inbox/vapo-app#128 have the change time 0, so nothing says which one is later.
 * @param otherWinsTies with the first sync the other device wins when both change times are equal. True on the PC only, so
 *   both devices agree on the phone's version.
 */
data class WorkflowConflicts(
    val ownSuffix: String = " (copy)",
    val otherSuffix: String = " (copy)",
    val first: Boolean = false,
    val otherWinsTies: Boolean = false,
)

/** What the history sync makes of a workflow known on both devices ([broughtTogether]). */
internal class SyncedWorkflow(
    val result: Workflow,
    /** The version that must not be lost, null = [result] was made from it. */
    val loser: Workflow? = null,
    /** [loser] is the version of the other device. */
    val loserIsThere: Boolean = false,
)

/**
 * Brings the version [here] and the version of the other device [there] together (inbox/vapo-app#141):
 *
 * - **Content:** the later time wins. A version made from the other one always has a later time, whatever the clocks say
 *   ([sunny.app.sb.vapo.storage.ChangeTimes]). If the winner was not made from the loser ([Workflow.replaced]), both devices changed
 *   it: then the loser is kept as a copy, by the device that holds it. That device may run an app that does not know this yet;
 *   then the copy is made here.
 * - **⭐ and lock** each come from the device that changed them later ([Workflow.favoriteAt], [Workflow.lockAt]). So a star on one device
 *   and a lock or an edit on the other all count. The lock that lost is noted as replaced: a marker set afterwards knows it, so
 *   the other device, which may still have it, follows the deletion (inbox/vapo-app#152).
 * - **Runs:** the larger counter and the later start.
 *
 * Versions of an app that kept no [Workflow.replaced] can only be told by the time. Two of them follow it without a copy.
 */
internal fun broughtTogether(here: Workflow, there: Workflow, conflicts: WorkflowConflicts): SyncedWorkflow {
    val same = there.hasContentOf(here)
    val thereWins = thereWins(here, there, conflicts)
    val winner = if (thereWins) there else here
    val loser = if (thereWins) here else there
    val starred = if (there.favoriteVersion > here.favoriteVersion) there else here
    val locked = if (there.lockVersion > here.lockVersion) there else here
    val changedAt = maxOf(here.changedAt, there.changedAt)
    val result = winner.copy(
        favorite = starred.favorite,
        lock = locked.lock,
        changedAt = changedAt,
        contentAt = winner.contentVersion.takeIf { it != changedAt },
        favoriteAt = starred.favoriteVersion.takeIf { it != changedAt },
        lockAt = locked.lockVersion.takeIf { it != changedAt },
        runCount = maxOf(here.runCount, there.runCount),
        lastRunAt = listOfNotNull(here.lastRunAt, there.lastRunAt).maxOrNull(),
    )
        .replacingLocksOf(here, there)
    if (same || DefaultWorkflows.isExample(loser))
        return SyncedWorkflow(result)
    val bothChanged = bothChanged(winner, loser)
    val keep = if (thereWins) conflicts.first || bothChanged else bothChanged && there.isFromOldApp
    return if (keep) SyncedWorkflow(result, loser, loserIsThere = !thereWins) else SyncedWorkflow(result)
}

/**
 * This result of [here] and [there] with the lock that lost among the versions it replaces. Not a lock as old as the content of its
 * version: that time names the content, and the device holding it would take it for merged and keep no copy.
 */
private fun Workflow.replacingLocksOf(here: Workflow, there: Workflow): Workflow {
    val lost = listOf(here, there).filter { it.lockVersion != it.contentVersion }.map { it.lockVersion }.filter { it !in versions }
    return if (lost.isEmpty()) this else copy(replaced = (replaced + lost).distinct().sortedDescending().take(MAX_REPLACED))
}

/**
 * The [winner] was not made from the [loser]. Content that differs at the same time is no conflict, just a balloon step with another
 * fill time here.
 */
private fun bothChanged(winner: Workflow, loser: Workflow): Boolean =
    winner.contentVersion != loser.contentVersion && loser.contentVersion !in winner.replaced &&
        (winner.replaced.isNotEmpty() || loser.replaced.isNotEmpty())

/** Whether the content of [there] is taken; at equal times only with the first sync ([WorkflowConflicts.otherWinsTies]). */
private fun thereWins(here: Workflow, there: Workflow, conflicts: WorkflowConflicts): Boolean = when {
    there.contentVersion != here.contentVersion -> there.contentVersion > here.contentVersion
    else -> conflicts.first && conflicts.otherWinsTies && !there.hasContentOf(here)
}

/** Neither made nor changed by an app that keeps [Workflow.replaced], or new. */
private val Workflow.isFromOldApp: Boolean get() = contentAt == null && replaced.isEmpty()

/**
 * This version as a workflow of its own: unlocked, no star, no statistics. The id follows from the version and its content, so the
 * same version is never kept twice, on whichever device and however often the same file is read.
 */
internal fun Workflow.asConflictCopy(nameSuffix: String): Workflow {
    val content = copy(
        id = "", favorite = false, lock = WorkflowLock.None, runCount = 0, lastRunAt = null,
    ).withoutTimes().copy(changedAt = contentVersion)
    val hash = VapoJson.encodeToString(Workflow.serializer(), content).hashCode().toUInt().toString(BASE_36)
    return content.copy(id = "$id-${contentVersion.toString(BASE_36)}-$hash", name = name + nameSuffix)
}
