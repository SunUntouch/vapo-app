package sunny.app.sb.vapo.history

/*
 * The protocol page of the history: the run logs of all sessions as one list, newest first.
 */

/**
 * One line of the protocol.
 *
 * @property atMs wall clock time of the event (session start + time in the session)
 * @property session the session the event belongs to
 */
data class ProtocolLine(val atMs: Long, val session: Session, val event: SessionEvent)

/**
 * What the protocol page shows.
 *
 * @property hiddenDevices device labels switched off by their chip
 * @property errorsOnly only entries that show a problem ([isProblem])
 * @property technical also the entries that only matter when searching for a fault ([isTechnical])
 */
data class ProtocolFilter(
    val hiddenDevices: Set<String> = emptySet(),
    val errorsOnly: Boolean = false,
    val technical: Boolean = false,
)

private val PROBLEMS = setOf(
    EventKind.TargetMismatch, EventKind.TargetGaveUp, EventKind.TargetReverted, EventKind.Error, EventKind.RunFailed,
    EventKind.TickGap, EventKind.Disconnected,
)

private val TECHNICAL = setOf(EventKind.BleWrite, EventKind.TickGap, EventKind.TargetStillSet)

/** Entries that show something went wrong (error color in the run log). */
val SessionEvent.isProblem: Boolean get() = kind in PROBLEMS

/** Details of the machinery: Bluetooth writes, late countdowns and repeated checks of a target. */
val SessionEvent.isTechnical: Boolean get() = kind in TECHNICAL

/**
 * The events of [sessions] that pass [filter], newest first. A session that appears twice (the
 * running one, also stored meanwhile) counts only once: the first one wins.
 */
fun protocolLines(sessions: List<Session>, filter: ProtocolFilter = ProtocolFilter()): List<ProtocolLine> =
    sessions
        .distinctBy { it.id }
        .filterNot { it.label in filter.hiddenDevices }
        .flatMap { session ->
            session.events
                .filter { event ->
                    when {
                        filter.errorsOnly -> event.isProblem
                        filter.technical -> true
                        else -> !event.isTechnical
                    }
                }
                .map { ProtocolLine(session.startedAt + it.t, session, it) }
        }
        // Reversed first, so entries of the same millisecond also come newest first
        .asReversed()
        .sortedByDescending { it.atMs }

/**
 * [newer] and [older] lines (each newest first, from [protocolLines]) as one list. The page of the protocol adds the
 * lines of the running session every 2 s this way, without looking at all stored sessions again.
 */
fun mergedLines(newer: List<ProtocolLine>, older: List<ProtocolLine>): List<ProtocolLine> = when {
    older.isEmpty() -> newer
    newer.isEmpty() -> older
    // Usual case: nothing overlaps
    newer.last().atMs >= older.first().atMs -> newer + older
    else -> (newer + older).sortedByDescending { it.atMs }
}

/** The lines (newest first) grouped by their local day, the newest day first (keeps the order inside a day). */
fun List<ProtocolLine>.byDay(): List<Pair<DayKey, List<ProtocolLine>>> {
    val days = mutableListOf<Pair<DayKey, List<ProtocolLine>>>()
    var from = 0
    while (from < size) {
        val day = DayKey.of(this[from].atMs)
        val midnight = day.epoch()
        // The calendar is asked once per day, not once per line
        var to = from + 1
        while (to < size && this[to].atMs >= midnight)
            to++
        days += day to subList(from, to)
        from = to
    }
    return days
}

/**
 * The ids of the sessions to load for the newest [days] days that have a stored curve (the events
 * live in the curve files), newest first, and whether there are older ones left.
 */
fun protocolSessions(summaries: List<SessionSummary>, days: Int): Pair<List<String>, Boolean> {
    val ids = mutableListOf<String>()
    var found = 0
    var midnight = Long.MAX_VALUE
    for (summary in summaries.filter { it.hasCurve }.sortedByDescending { it.startedAt }) {
        if (summary.startedAt < midnight) {
            if (found == days)
                return ids to true
            found++
            midnight = DayKey.of(summary.startedAt).epoch()
        }
        ids += summary.id
    }
    return ids to false
}
