package sunny.app.sb.vapo.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Back steps and usage keys inside the history tab. */
class HistoryNavTest {

    @Test
    fun backClosesPagesBeforeTheSection() {
        val nav = HistoryNav()
        assertFalse(nav.canGoBack)
        nav.section = HistorySection.Protocol
        nav.bleLog = true
        assertEquals("screen.history.ble", nav.screenKey)
        nav.back()
        assertEquals("screen.history.log", nav.screenKey)
        nav.back()
        assertEquals("screen.history", nav.screenKey)
        assertFalse(nav.canGoBack)
    }

    @Test
    fun openingTheSessionsClosesEverything() {
        val nav = HistoryNav(HistorySection.Stats, sessionId = "a", compareIds = listOf("a", "b"))
        assertTrue(nav.canGoBack)
        assertEquals("screen.history.compare", nav.screenKey)
        nav.closePages()
        assertEquals("screen.history.stats", nav.screenKey)
        nav.sessionId = "a"
        nav.openSessions()
        assertEquals("screen.history", nav.screenKey)
    }
}
