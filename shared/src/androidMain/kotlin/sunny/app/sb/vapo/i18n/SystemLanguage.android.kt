package sunny.app.sb.vapo.i18n

import java.util.Locale

/** Current device language; Android updates the default locale when the user changes it. */
actual fun systemLanguage(): String = Locale.getDefault().language

actual fun nameComparator(language: String): Comparator<String> {
    val collator = java.text.Collator.getInstance(Locale.forLanguageTag(language))
    // SECONDARY: accents count, upper/lower case does not
    collator.strength = java.text.Collator.SECONDARY
    return Comparator { a, b -> collator.compare(a, b) }
}

// Date in the form of the language, the time by the one clock rule of the app (TimeFormat), so a
// list never mixes "22:49" and "3:27 PM" (inbox/vapo-app#50)
actual fun formatDateTime(epochMs: Long, language: String): String =
    formatDate(epochMs, language) + ", " + formatTimeOfDay(epochMs)



actual fun weekdayAndHour(epochMs: Long): Pair<Int, Int> {
    val t = java.time.Instant.ofEpochMilli(epochMs).atZone(java.time.ZoneId.systemDefault())
    return t.dayOfWeek.value to t.hour
}

actual fun weekdayShort(day: Int, language: String): String =
    java.time.DayOfWeek.of(day).getDisplayName(java.time.format.TextStyle.SHORT, Locale.forLanguageTag(language)).removeSuffix(".")

actual fun weekdayLong(day: Int, language: String): String =
    java.time.DayOfWeek.of(day).getDisplayName(java.time.format.TextStyle.FULL, Locale.forLanguageTag(language))

actual fun dateParts(epochMs: Long): DateParts {
    val t = java.time.Instant.ofEpochMilli(epochMs).atZone(java.time.ZoneId.systemDefault())
    return DateParts(t.year, t.monthValue, t.dayOfMonth, t.hour, t.dayOfWeek.value)
}

actual fun epochOfDate(year: Int, month: Int, day: Int): Long =
    // From January 1st, so month and day may run over (day 0 = last day of the month before)
    java.time.LocalDate.of(year, 1, 1)
        .plusMonths((month - 1).toLong())
        .plusDays((day - 1).toLong())
        .atStartOfDay(java.time.ZoneId.systemDefault())
        .toInstant().toEpochMilli()

actual fun monthName(month: Int, language: String, short: Boolean): String =
    java.time.Month.of(month).getDisplayName(
        if (short) java.time.format.TextStyle.SHORT else java.time.format.TextStyle.FULL_STANDALONE,
        Locale.forLanguageTag(language),
    )

actual fun isoWeekOf(epochMs: Long): Int =
    java.time.Instant.ofEpochMilli(epochMs).atZone(java.time.ZoneId.systemDefault())
        .get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR)

actual fun formatDate(epochMs: Long, language: String): String =
    java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.SHORT)
        .withLocale(Locale.forLanguageTag(language))
        .format(java.time.Instant.ofEpochMilli(epochMs).atZone(java.time.ZoneId.systemDefault()))

actual fun formatTimeOfDay(epochMs: Long, seconds: Boolean): String =
    java.time.format.DateTimeFormatter.ofPattern(
        when {
            TimeFormat.use24Hour -> if (seconds) "HH:mm:ss" else "HH:mm"
            else -> if (seconds) "h:mm:ss a" else "h:mm a"
        },
        Locale.getDefault(),
    ).format(java.time.Instant.ofEpochMilli(epochMs).atZone(java.time.ZoneId.systemDefault()))
