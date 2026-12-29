package sunny.app.sb.vapo.usage

import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.DayKey
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.HistorySettings
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.storage.VapoJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UsageTrackerTest {

    /** A tracker on a hand-driven clock. */
    private class Fixture(scope: kotlinx.coroutines.CoroutineScope, enabled: () -> Boolean = { true }) {
        var now = 1_000_000L
        val store = InMemoryTextStore()
        val tracker = UsageTracker(store, scope, enabled, appVersion = "0.44.0", clock = { now })
    }

    @Test
    fun screensCountVisitsTimeAndQuickExits() = runTest {
        val f = Fixture(backgroundScope)
        f.tracker.screen("screen.control.volcano")
        f.now += 30_000
        f.tracker.screen("screen.history")
        f.now += 500 // left again at once
        f.tracker.screen("screen.control.volcano")
        f.now += 10_000
        f.tracker.screen("screen.control.volcano") // same key: no new visit

        val st = f.tracker.stats.value
        assertEquals(ScreenUsage(opens = 2, totalMs = 30_000, quickExits = 0), st.screens["screen.control.volcano"])
        assertEquals(ScreenUsage(opens = 1, totalMs = 500, quickExits = 1), st.screens["screen.history"])
        assertEquals("0.44.0", st.firstVersion)
        assertEquals(DayKey.of(1_000_000L).epoch(), st.since, "the day, not the moment")
    }

    @Test
    fun backgroundStopsTheScreenTime() = runTest {
        val f = Fixture(backgroundScope)
        f.tracker.load()
        f.tracker.screen("screen.workflows")
        f.now += 5_000
        f.tracker.background()
        f.now += 3_600_000 // an hour in the pocket
        f.tracker.foreground()
        f.now += 1_000
        f.tracker.screen("screen.history")
        assertEquals(6_000, f.tracker.stats.value.screens["screen.workflows"]?.totalMs)
        // Saved when going to the background
        testScheduler.runCurrent()
        assertTrue(f.store.files[UsageTracker.FILE].orEmpty().contains("screen.workflows"))
    }

    @Test
    fun repeatsOfOneActionCountOnce() = runTest {
        val f = Fixture(backgroundScope)
        repeat(20) {
            f.tracker.action("target.dial") // a drag over the dial
            f.now += 100
        }
        f.now += UsageTracker.REPEAT_MS
        f.tracker.action("target.dial")
        f.tracker.action("target.stepper")
        f.tracker.action("target.dial")
        assertEquals(mapOf("target.dial" to 3, "target.stepper" to 1), f.tracker.stats.value.actions)
    }

    @Test
    fun switchedOffCountsNothing() = runTest {
        var on = false
        val f = Fixture(backgroundScope, enabled = { on })
        f.tracker.screen("screen.history")
        f.tracker.action("pump.button")
        assertTrue(f.tracker.stats.value.isEmpty)
        on = true
        f.tracker.action("pump.button")
        assertEquals(1, f.tracker.stats.value.actions["pump.button"])
    }

    @Test
    fun settingsAreDiffedByPathWithoutDeviceData() {
        val old = AppSettings()
        val new = old.copy(
            steamAnimation = true,
            history = HistorySettings(runLog = true),
            theme = old.theme.copy(primary = "#123456"),
            quickTemps = listOf(175.0),
            knownDevices = listOf(KnownDevice("AA:BB:CC:DD:EE:FF", "Volcano", DeviceModel.VolcanoHybrid)),
            widgetDevices = mapOf("12" to "AA:BB:CC:DD:EE:FF"),
        )
        val changed = changedSettings(old, new)
        assertEquals("true", changed["steamAnimation"])
        assertEquals("true", changed["history.runLog"])
        assertEquals("#123456", changed["theme.primary"])
        assertEquals("changed", changed["quickTemps"])
        assertEquals("changed", changed["widgetDevices"])
        assertFalse("knownDevices" in changed)
        assertFalse(changed.values.any { "AA:BB" in it })
    }

    @Test
    fun settingChangesAreCountedAndExported() = runTest {
        val f = Fixture(backgroundScope)
        val a = AppSettings()
        val b = a.copy(voiceControl = true)
        f.tracker.settingsChanged(a, b)
        f.tracker.settingsChanged(b, a)
        assertEquals(SettingUsage(2, "false"), f.tracker.stats.value.settings["voiceControl"])
        val again = VapoJson.decodeFromString<UsageStats>(f.tracker.export())
        assertEquals(f.tracker.stats.value.settings, again.settings)
    }

    @Test
    fun resetStartsAgainAndLoadReadsTheFile() = runTest {
        val f = Fixture(backgroundScope)
        f.tracker.load()
        f.tracker.action("backup.create")
        f.tracker.background()
        testScheduler.runCurrent()
        val loaded = UsageTracker(f.store, backgroundScope)
        loaded.load()
        assertEquals(1, loaded.stats.value.actions["backup.create"])

        f.now += 5_000
        f.tracker.reset()
        assertTrue(f.tracker.stats.value.isEmpty)
        assertEquals(DayKey.of(f.now).epoch(), f.tracker.stats.value.since)
    }

    /** Versions before 1.0 stored the moment of the first count; the privacy policy promises "no times of day" (inbox/vapo-app#143). */
    @Test
    fun theMomentInAnOldFileBecomesTheDay() = runTest {
        val moment = 1_796_000_123_456L
        val day = DayKey.of(moment).epoch()
        val old = UsageStats(since = moment, firstVersion = "0.44.0", actions = mapOf("pump" to 41))
        val store = InMemoryTextStore(mapOf(UsageTracker.FILE to VapoJson.encodeToString(UsageStats.serializer(), old)))
        val tracker = UsageTracker(store, backgroundScope, enabled = { false })
        tracker.load()
        assertTrue(tracker.flush())
        assertEquals(old.copy(since = day), tracker.stats.value)
        assertFalse(moment.toString() in store.files.getValue(UsageTracker.FILE), "also in the file, with the counting switched off")

        // The backup of an old version
        tracker.restore(old)
        assertEquals(old.copy(since = day), tracker.stats.value)
        assertFalse(moment.toString() in tracker.export())
    }
}
