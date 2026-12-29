package sunny.app.sb.vapo.history

import sunny.app.sb.vapo.storage.MAX_REPLACED
import sunny.app.sb.vapo.storage.Tombstone
import sunny.app.sb.vapo.storage.mergedTombstones
import sunny.app.sb.vapo.storage.syncDeletes

/**
 * What the history sync does with the sessions ([SessionRepository.syncIn]).
 *
 * @property stored summaries to store, new ones and changed ones
 * @property curves ids of those that take the curve of the other device
 * @property gone ids to delete
 * @property markers the deletion markers afterwards
 */
internal class SessionSyncPlan(
    val stored: Map<String, SessionSummary>,
    val curves: Set<String>,
    val gone: Set<String>,
    val markers: List<Tombstone>,
) {
    val isEmpty: Boolean get() = stored.isEmpty() && gone.isEmpty()

    /** The [sessions] after the sync. */
    fun appliedTo(sessions: List<SessionSummary>): List<SessionSummary> {
        val ids = sessions.map { it.id }.toSet()
        val kept = sessions.filterNot { it.id in gone }.map { stored[it.id] ?: it }
        return (kept + stored.values.filter { it.id !in ids }).sortedByDescending { it.startedAt }
    }
}

/**
 * Compares the [sessions] here (deletion markers [deleted]) with those of the other device ([remote], [deletedThere]).
 *
 * @param inUse sessions that are never deleted now: the one being recorded and one whose note is being typed
 * @param curveLimit so many of the newest sessions keep their curve here
 */
internal fun planSessionSync(
    sessions: List<SessionSummary>,
    deleted: List<Tombstone>,
    remote: List<SessionSummary>,
    deletedThere: List<Tombstone>,
    inUse: Set<String>,
    curveLimit: Int,
): SessionSyncPlan {
    val local = sessions.associateBy { it.id }
    val there = remote.associateBy { it.id }
    val markers = mergedTombstones(deleted, deletedThere)
    val markerOf = markers.associateBy { it.id }
    val deletedHere = deleted.map { it.id }.toSet()
    // Only sessions from here on keep a curve: an older one would be taken over and trimmed again with every sync
    val oldestCurve = (there + local).values.map { it.startedAt }.sortedDescending().getOrElse(curveLimit - 1) { Long.MIN_VALUE }
    val stored = mutableMapOf<String, SessionSummary>()
    val curves = mutableSetOf<String>()
    val gone = mutableSetOf<String>()
    for (id in local.keys + there.keys)
    {
        val here = local[id]
        val other = there[id]
        if (id !in inUse && markerOf[id].deletes(listOfNotNull(here, other), deletedHere = here == null && id in deletedHere))
            gone += id
        else if (other != null)
        {
            val result = if (here == null) other else broughtTogether(here, other, curveWanted = other.startedAt >= oldestCurve)
            if (result != here)
                stored[id] = result
            if (result != here && result.takesCurveOf(other, here))
                curves += id
        }
    }
    gone.retainAll(local.keys)
    val alive = (local.keys - gone) + stored.keys
    return SessionSyncPlan(stored, curves, gone, markers.filter { it.id !in alive })
}

/** Whether this result of the sync needs the curve of the version [there] instead of the one [here]. */
internal fun SessionSummary.takesCurveOf(there: SessionSummary, here: SessionSummary?): Boolean =
    hasCurve && (here == null || there.curveEnd > here.curveEnd)

/**
 * Whether this marker deletes the session with these [versions]: it is newer than the last change and the end of each, and the user
 * knew all of them when deleting. A note written or a part recorded on the other device meanwhile keeps the session.
 */
private fun Tombstone?.deletes(versions: List<SessionSummary>, deletedHere: Boolean): Boolean =
    this != null && syncDeletes(at, versions.maxOf { maxOf(it.changedAt, it.endedAt) }, deletedHere) &&
        versions.all { knew(it.changedAt) && (until == 0L || it.endedAt <= until) }

/**
 * One session known on both devices: the key figures of the version that ends later, the curve that goes further, note and rating
 * as [withNotesOf] says. A curve of the first part only stays until a longer one comes ([SessionSummary.withCurveOf]). A session trimmed here gets its curve back only when it still is among the newest ([curveWanted]).
 */
internal fun broughtTogether(here: SessionSummary, there: SessionSummary, curveWanted: Boolean): SessionSummary {
    val longer = if (there.endedAt > here.endedAt) there else here
    val takesCurve = there.curveEnd > here.curveEnd && (here.hasCurve || longer === there || curveWanted)
    return longer.withNotesOf(here, there).withCurveOf(if (takesCurve) there else here)
}

/**
 * This version with the notes and ratings of [here] and [there] brought together. Note and rating each come from the device that
 * changed them later; a version made from the other one is always later, whatever the clocks say. When both devices changed the note,
 * the later one gets the lines of the other that it does not have (inbox/vapo-app#141). Both devices arrive at the same text and
 * times, so they settle.
 *
 * At equal times those [here] stay and empty ones are filled.
 */
private fun SessionSummary.withNotesOf(here: SessionSummary, there: SessionSummary): SessionSummary {
    val note = noteOf(here, there)
    val rating = ratingOf(here, there)
    val changedAt = maxOf(here.changedAt, there.changedAt, note.at)
    return copy(
        note = note.value, rating = rating.value, changedAt = changedAt,
        noteAt = note.at.takeIf { it != changedAt }, ratingAt = rating.at.takeIf { it != changedAt },
        replaced = replacedBy(here, there, changedAt),
    )
}

/** A note or rating with the time of its change. */
private class Changed<T>(val value: T, val at: Long)

private fun noteOf(here: SessionSummary, there: SessionSummary): Changed<String> {
    if (there.noteVersion == here.noteVersion)
        return Changed(here.note.ifEmpty { there.note }, here.noteVersion)
    val winner = if (there.noteVersion > here.noteVersion) there else here
    val loser = if (winner === there) here else there
    // Without the times of an older app nobody knows whether both were changed: then the later one counts alone
    val bothChanged = loser.noteVersion > 0 && loser.noteVersion !in winner.replaced && (winner.replaced.isNotEmpty() || loser.replaced.isNotEmpty())
    val note = if (bothChanged) winner.note.withLinesOf(loser.note) else winner.note
    return Changed(note, if (note == winner.note) winner.noteVersion else winner.noteVersion + 1)
}

private fun ratingOf(here: SessionSummary, there: SessionSummary): Changed<Int> {
    if (there.ratingVersion == here.ratingVersion)
        return Changed(if (here.rating > 0) here.rating else there.rating, here.ratingVersion)
    val winner = if (there.ratingVersion > here.ratingVersion) there else here
    val loser = if (winner === there) here else there
    // An older app has one time for both: it may have changed only the note and not know the rating yet
    val isUnsure = winner.rating == 0 && winner.replaced.isEmpty() && loser.replaced.isNotEmpty()
    return Changed(if (isUnsure) loser.rating else winner.rating, winner.ratingVersion)
}

/** What the result of [here] and [there], changed at [changedAt], replaces: all versions of both, unless one was made from the other. */
private fun replacedBy(here: SessionSummary, there: SessionSummary, changedAt: Long): List<Long> {
    val later = if (there.changedAt > here.changedAt) there else here
    val earlier = if (later === there) here else there
    if (later.changedAt == changedAt && earlier.changedAt in later.versions)
        return later.replaced
    return (here.versions + there.versions).distinct().filter { it != changedAt }.sortedDescending().take(MAX_REPLACED)
}

/** This note plus the lines of [other] that neither it nor [except] has. */
internal fun String.withLinesOf(other: String, except: String = ""): String =
    (lines() + other.lines().filter { line -> line.isNotBlank() && line !in lines() && line !in except.lines() }).joinToString("\n").trim()
