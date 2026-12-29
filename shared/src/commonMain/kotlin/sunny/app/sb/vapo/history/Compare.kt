package sunny.app.sb.vapo.history

/** Steps around the color wheel that keep neighbouring hues far apart. */
private const val GOLDEN_ANGLE_DEG = 137.508f

/** Which moment of each session lies at 0:00 when sessions are compared on one time axis. */
enum class CompareAlign { HeaterOn, Start, FirstWorkflow }

/**
 * Seconds into the session that become 0:00 for [align]: the first sample with the heater on, the
 * session start, or the start of the first workflow. Without such a moment it falls back to the
 * heater (for "first workflow") and then to the session start.
 */
fun Session.alignOffset(align: CompareAlign): Int {
    val heaterOn = samples.firstOrNull { it.heater }?.t
    return when (align) {
        CompareAlign.Start -> 0
        CompareAlign.HeaterOn -> heaterOn ?: 0
        CompareAlign.FirstWorkflow -> markers.minOfOrNull { it.t } ?: heaterOn ?: 0
    }
}

/**
 * How many sessions one comparison shows at most. More curves cannot be told apart, and hundreds would freeze the page
 * (inbox/vapo-app#147).
 */
const val MAX_COMPARED = 30

/**
 * Opacity of a session in the comparison by its age: [rank] 0 is the newest of [count] sessions
 * (fully opaque), the oldest fades down to [oldest].
 */
fun ageAlpha(rank: Int, count: Int, oldest: Float = MIN_AGE_ALPHA): Float {
    if (count <= 1)
        return 1f
    val share = rank.coerceIn(0, count - 1) / (count - 1).toFloat()
    return 1f - share * (1f - oldest)
}

/** Opacity of the oldest session in a comparison. */
const val MIN_AGE_ALPHA = 0.45f

/** The same on a light background, where a faint line disappears sooner. */
const val MIN_AGE_ALPHA_LIGHT = 0.55f

/** How the sessions of a comparison are colored. */
enum class CompareColors {
    /** Every session its own color, older ones fainter. */
    Distinct,

    /** One chosen color for all, older ones fainter. */
    Single,

    /** One color per day / week / month ([CompareGroup]), fading from newer to older inside the group. */
    Grouped,
}

/** Group size for [CompareColors.Grouped]. */
enum class CompareGroup { Day, Week, Month }

/** The group of a session that started at [epochMs]: the first day of its day / week (Monday) / month. */
fun compareGroupOf(epochMs: Long, group: CompareGroup): DayKey {
    val p = sunny.app.sb.vapo.i18n.dateParts(epochMs)
    return when (group) {
        CompareGroup.Day -> DayKey(p.year, p.month, p.day)
        CompareGroup.Week -> DayKey.of(sunny.app.sb.vapo.i18n.epochOfDate(p.year, p.month, p.day - (p.weekday - 1)))
        CompareGroup.Month -> DayKey(p.year, p.month, 1)
    }
}

/**
 * Color slot and opacity of each session for [mode]. [startedAt] must be sorted newest first.
 * Returns per session (color index, opacity): Distinct = own index and age over all, Single = index
 * 0 and age over all, Grouped = index of its group (newest group 0) and age inside the group.
 * [oldest] is the opacity of the oldest one.
 */
fun compareShades(
    startedAt: List<Long>,
    mode: CompareColors,
    group: CompareGroup,
    oldest: Float = MIN_AGE_ALPHA,
): List<Pair<Int, Float>> = when (mode) {
    CompareColors.Distinct -> startedAt.indices.map { it to ageAlpha(it, startedAt.size, oldest) }
    CompareColors.Single -> startedAt.indices.map { 0 to ageAlpha(it, startedAt.size, oldest) }
    CompareColors.Grouped -> {
        val keys = startedAt.map { compareGroupOf(it, group) }
        val order = keys.distinct()
        val sizes = keys.groupingBy { it }.eachCount()
        val seen = mutableMapOf<DayKey, Int>()
        keys.map { k ->
            val rank = seen[k] ?: 0
            seen[k] = rank + 1
            order.indexOf(k) to ageAlpha(rank, sizes.getValue(k), oldest)
        }
    }
}

/** Hue (0–360°) of the [index]-th session: the golden angle keeps neighbors clearly apart. */
fun compareHue(index: Int): Float = (index * GOLDEN_ANGLE_DEG) % 360f
