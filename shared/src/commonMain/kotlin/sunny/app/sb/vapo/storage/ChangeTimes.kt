package sunny.app.sb.vapo.storage

/**
 * The times that mark a change by the user for the history sync between phone and PC (inbox/vapo-app#141). The clocks of the
 * two devices differ, by minutes or, after an empty battery, by years. So a time only says what it can say without them:
 *
 * - It is later than the times of everything the change replaces, however far ahead the other clock was.
 * - No two changes have the same time, so it also names a version: the phone uses even milliseconds, the PC odd ones.
 *
 * So a version made from another one always has the larger time. Whether it was made from it is told by the times each version
 * replaced (`replaced` in workflows and session summaries). If not, both devices changed the same thing: the larger time still
 * decides, but nothing of the other version may be lost.
 *
 * @param clock wall clock (epoch ms)
 * @param onPc this device is the PC
 */
class ChangeTimes(private val clock: () -> Long, private val onPc: Boolean = false) {
    /** The time of a change made now that replaces versions or deletion markers with the times [replaced]. */
    fun after(vararg replaced: Long): Long {
        val earliest = maxOf(clock(), (replaced.maxOrNull() ?: 0) + 1)
        val isOdd = earliest % 2 != 0L
        return if (isOdd == onPc) earliest else earliest + 1
    }
}

/** So many replaced versions are remembered. More changes than that between two syncs at worst leave a copy too many. */
const val MAX_REPLACED = 30
