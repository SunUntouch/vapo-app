package sunny.app.sb.vapo.util

import kotlin.test.Test
import kotlin.test.assertEquals

/** [withUnit], [fmt1] and [fmtShort]: the number formatting of live values and sentences. */
class NumberFormatTest {

    @Test
    fun withUnitJoinsWithANarrowNoBreakSpace() {
        assertEquals("190${UNIT_SPACE}°C", withUnit(190, "°C"))
        assertEquals("12.5${UNIT_SPACE}min", withUnit("12.5", "min"))
        assertEquals("7", withUnit(7, ""))
        assertEquals('\u202F', UNIT_SPACE)
    }

    @Test
    fun fmt1AlwaysShowsOneDecimal() {
        assertEquals("185.0", 185.0.fmt1())
        assertEquals("185.3", 185.25.fmt1())
        assertEquals("0.0", 0.0.fmt1())
        assertEquals("185,5", 185.5.fmt1(','))
    }

    @Test
    fun fmt1KeepsTheSignOfNegativeValues() {
        assertEquals("-0.5", (-0.5).fmt1())
        assertEquals("-12.3", (-12.34).fmt1())
        // Rounds to zero: no "-0.0"
        assertEquals("0.0", (-0.04).fmt1())
    }

    @Test
    fun fmtShortDropsATrailingZero() {
        assertEquals("185", 185.0.fmtShort())
        assertEquals("185.5", 185.5.fmtShort())
        assertEquals("185", 185.0.fmtShort(','))
        assertEquals("185,5", 185.5.fmtShort(','))
        assertEquals("-2", (-2.0).fmtShort())
        assertEquals("200", 199.96.fmtShort())
    }
}
