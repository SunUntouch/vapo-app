package sunny.app.sb.vapo.i18n

/**
 * A moment as local calendar parts (the phone's time zone).
 *
 * @property weekday 1 = Monday … 7 = Sunday
 */
data class DateParts(val year: Int, val month: Int, val day: Int, val hour: Int, val weekday: Int)

/** The local calendar parts of [epochMs]. */
expect fun dateParts(epochMs: Long): DateParts

/**
 * Local midnight of a date. [month] and [day] may run over or under (month 13 = January of the
 * next year, day 0 = last day of the month before), which keeps period arithmetic simple.
 */
expect fun epochOfDate(year: Int, month: Int, day: Int): Long

/** Month name in [language], e.g. "November" / "Nov". */
expect fun monthName(month: Int, language: String, short: Boolean): String

/** ISO calendar week of [epochMs] (weeks start on Monday). */
expect fun isoWeekOf(epochMs: Long): Int
