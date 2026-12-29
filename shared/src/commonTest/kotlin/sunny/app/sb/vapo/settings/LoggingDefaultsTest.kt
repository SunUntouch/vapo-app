package sunny.app.sb.vapo.settings

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import sunny.app.sb.vapo.storage.VapoJson

/** Run log and usage statistics are off for new installations, kept for old ones (inbox/vapo-app#127). */
class LoggingDefaultsTest {
    @Test
    fun newInstallationHasBothOff() {
        val s = AppSettings()
        assertFalse(s.history.runLog)
        assertFalse(s.usageLog)
    }

    @Test
    fun savedTrueStaysTrue() {
        // Saved by a test version: encodeDefaults wrote both values out explicitly
        val saved = VapoJson.encodeToString(
            AppSettings.serializer(),
            AppSettings().copy(history = HistorySettings(runLog = true), usageLog = true),
        )
        assertTrue("\"runLog\":true" in saved.replace(" ", ""))
        val loaded = VapoJson.decodeFromString<AppSettings>(saved)
        assertTrue(loaded.history.runLog)
        assertTrue(loaded.usageLog)
    }

    @Test
    fun handWrittenOldFileKeepsTrue() {
        val loaded = VapoJson.decodeFromString<AppSettings>("""{"history":{"runLog":true},"usageLog":true}""")
        assertTrue(loaded.history.runLog)
        assertTrue(loaded.usageLog)
    }
}
