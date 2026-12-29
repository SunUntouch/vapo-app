package sunny.app.sb.vapo.storage

import kotlinx.serialization.Serializable

/**
 * Deletion marker for the history sync between phone and PC (inbox/vapo-app#128): entry [id] was deleted
 * by the user at [at] (epoch ms). It holds nothing of the content, only times.
 *
 * Only an explicit delete sets a marker; trimming, restoring a backup, a damaged file or the clean-up of
 * the guided tour never do. Markers do not expire, but each list keeps only the newest [MAX_TOMBSTONES].
 */
@Serializable
data class Tombstone(
    val id: String,
    val at: Long,
    /**
     * The change times of the deleted version and of those it had replaced (inbox/vapo-app#141); empty = not known (older app,
     * balloons). A version that is not among them was changed on the other device without the user knowing it here: it stays.
     */
    val known: List<Long> = emptyList(),
    /** End of the deleted session (epoch ms); one that went on after that stays. 0 = not known, or no session. */
    val until: Long = 0,
) {
    /** The version changed at [version] was known when the user deleted the entry. */
    fun knew(version: Long): Boolean = known.isEmpty() || version in known
}

/** Upper limit of markers per list (sessions, workflows, balloons); the oldest fall out first. */
const val MAX_TOMBSTONES = 5_000

/** These markers plus one for [id] deleted at [at] (an older marker for [id] is replaced). */
fun List<Tombstone>.marked(id: String, at: Long): List<Tombstone> = marked(Tombstone(id, at))

/** These markers plus [marker], which replaces an older one for the same id. */
fun List<Tombstone>.marked(marker: Tombstone): List<Tombstone> = (filterNot { it.id == marker.id } + marker).capped()

/** These markers without those for [ids] (the entry is back: undo, added again, restored). */
fun List<Tombstone>.unmarked(ids: Collection<String>): List<Tombstone> {
    if (ids.isEmpty() || none { it.id in ids })
        return this
    val gone = ids.toSet()
    return filterNot { it.id in gone }
}

/** One marker per id, the newest of [a] and [b] (of the same one the version that holds more); capped at [MAX_TOMBSTONES]. The order of [a] is kept, new ones follow. */
fun mergedTombstones(a: List<Tombstone>, b: List<Tombstone>): List<Tombstone> {
    val newest = (a + b).groupBy { it.id }.mapValues { (_, all) -> all.maxWith(compareBy({ it.at }, { it.known.size })) }
    return (a + b).map { it.id }.distinct().map { newest.getValue(it) }.capped()
}

/** At most [MAX_TOMBSTONES] markers: the oldest (smallest [Tombstone.at]) fall out, the order stays. */
fun List<Tombstone>.capped(): List<Tombstone> {
    if (size <= MAX_TOMBSTONES)
        return this
    val keep = withIndex().sortedWith(compareByDescending<IndexedValue<Tombstone>> { it.value.at }.thenByDescending { it.index })
        .take(MAX_TOMBSTONES).map { it.index }.toSet()
    return filterIndexed { i, _ -> i in keep }
}

/**
 * Whether an entry ends up deleted after a sync: a marker ([markerAt], the newest of both sides) deletes
 * only when it is newer than the newest change of every existing version ([liveAt]). On a tie the state
 * of this device stays ([deletedHere] = it was deleted here and is not here).
 */
internal fun syncDeletes(markerAt: Long?, liveAt: Long, deletedHere: Boolean): Boolean =
    markerAt != null && (markerAt > liveAt || (markerAt == liveAt && deletedHere))

/** What one side of the history sync did to one list: entries [added], [changed] (completed or newer note, stars, content) and [deleted]. */
@Serializable
data class SyncCount(val added: Int = 0, val changed: Int = 0, val deleted: Int = 0) {
    operator fun plus(other: SyncCount) = SyncCount(added + other.added, changed + other.changed, deleted + other.deleted)

    /** Nothing was added, changed or deleted. */
    val isEmpty: Boolean get() = added == 0 && changed == 0 && deleted == 0
}
