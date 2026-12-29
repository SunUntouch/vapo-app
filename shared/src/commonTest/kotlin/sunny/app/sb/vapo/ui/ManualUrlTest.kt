package sunny.app.sb.vapo.ui

import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import kotlin.test.Test
import kotlin.test.assertEquals

/** The "Help / Manual" row opens the manual in the app language (inbox/vapo-app#69). */
class ManualUrlTest {
    @Test
    fun manualLinkFollowsTheAppLanguage() {
        assertEquals("https://github.com/SunUntouch/vapo-app/blob/main/docs/manual/en/README.md", manualUrl(En))
        assertEquals("https://github.com/SunUntouch/vapo-app/blob/main/docs/manual/de/README.md", manualUrl(De))
    }
}
