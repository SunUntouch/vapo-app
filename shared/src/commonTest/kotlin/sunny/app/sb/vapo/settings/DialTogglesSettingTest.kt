package sunny.app.sb.vapo.settings

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import sunny.app.sb.vapo.storage.VapoJson

/** The "switches at the dial" setting (inbox/vapo-app#56): on by default, also for installed apps. */
class DialTogglesSettingTest {
    @Test
    fun onByDefault() {
        assertTrue(AppSettings().dialToggles)
    }

    @Test
    fun settingsSavedBeforeTheKeyExistedGetTheDefault() {
        // A settings file of v0.56.0: has ringStart, but no dialToggles yet
        val old = VapoJson.decodeFromString<AppSettings>("""{"ringStart":true}""")
        assertTrue(old.dialToggles)
    }

    @Test
    fun switchedOffSurvivesSaving() {
        val off = AppSettings().copy(dialToggles = false)
        val text = VapoJson.encodeToString(AppSettings.serializer(), off)
        assertFalse(VapoJson.decodeFromString<AppSettings>(text).dialToggles)
    }
}
