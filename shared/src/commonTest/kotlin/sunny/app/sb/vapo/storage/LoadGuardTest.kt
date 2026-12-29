package sunny.app.sb.vapo.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.app.SafetySettings
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.DESIGN_VERSION
import sunny.app.sb.vapo.settings.HistorySettings
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.testing.FaultyTextStore
import sunny.app.sb.vapo.i18n.epochOfDate
import sunny.app.sb.vapo.usage.UsageStats
import sunny.app.sb.vapo.usage.UsageTracker
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRepository

/**
 * Data is never overwritten with defaults (inbox/vapo-app#138): changes made before a repository has loaded its
 * file wait for it, and a file that cannot be read is not written at all.
 */
class LoadGuardTest {

    private val userSettings = AppSettings(
        designVersion = DESIGN_VERSION,
        knownDevices = listOf(KnownDevice("AA:BB", "Volcano", DeviceModel.VolcanoHybrid)),
        safety = SafetySettings(maxTargetOn = true),
        widgetDevices = mapOf("7" to "AA:BB", "8" to "AA:BB"),
    )
    private val settingsText = VapoJson.encodeToString(AppSettings.serializer(), userSettings)

    private fun stored(store: FaultyTextStore) = VapoJson.decodeFromString<AppSettings>(store.files.getValue(SettingsRepository.FILE))

    private fun session(id: String, day: Int) = Session(
        id, "addr", "Volcano", DeviceModel.VolcanoHybrid,
        1_796_551_200_000L + day * 86_400_000L, 1_796_551_200_000L + day * 86_400_000L + 60_000,
        samples = listOf(Sample(0, heater = true), Sample(60)),
    )

    /** A disk with a history of [count] sessions, s0 the oldest. */
    private suspend fun TestScope.history(count: Int): FaultyTextStore {
        val store = FaultyTextStore()
        val repo = SessionRepository(store, backgroundScope).apply { load() }
        repeat(count) { repo.save(session("s$it", it)) }
        runCurrent()
        store.log.clear()
        return store
    }

    // ------------------------------------------------------------------------- changes before loading

    /** Removing a widget starts the dead app, and the broadcast changes the settings before they are read. */
    @Test
    fun aSettingChangedBeforeLoadingKeepsAllOthers() = runTest {
        val store = FaultyTextStore(mapOf(SettingsRepository.FILE to settingsText)).apply { readDelayMs = 50 }
        val repo = SettingsRepository(store, backgroundScope)
        val loading = launch { repo.load() }
        runCurrent()
        repo.update { it.copy(widgetDevices = it.widgetDevices - "7") }
        repo.update { it.copy(pumpBurstSec = 9) }
        repo.updateUncounted { it.copy(pumpBurstSec = it.pumpBurstSec + 1) }
        assertEquals(10, repo.settings.value.pumpBurstSec, "the caller sees its change at once")
        advanceTimeBy(40)
        assertEquals(settingsText, store.files[SettingsRepository.FILE], "nothing is written before loading")

        loading.join()
        runCurrent()
        val expected = userSettings.copy(widgetDevices = mapOf("8" to "AA:BB"), pumpBurstSec = 10)
        assertEquals(expected, repo.settings.value)
        assertEquals(expected, stored(store))
    }

    @Test
    fun aSettingChangedLongBeforeLoadingIsNotWrittenAlone() = runTest {
        val store = FaultyTextStore(mapOf(SettingsRepository.FILE to settingsText))
        val repo = SettingsRepository(store, backgroundScope)
        repo.update { it.copy(pumpBurstSec = 9) }
        advanceTimeBy(120_000)
        assertEquals(0, store.attempts)
        repo.load()
        runCurrent()
        assertEquals(userSettings.copy(pumpBurstSec = 9), stored(store))
    }

    @Test
    fun aFreshInstallationStillOffersTheTourAfterAnEarlyChange() = runTest {
        val store = FaultyTextStore()
        val repo = SettingsRepository(store, backgroundScope)
        repo.update { it.copy(pumpBurstSec = 9) }
        repo.load()
        runCurrent()
        assertTrue(stored(store).tutorial.offerPending)
        assertEquals(DESIGN_VERSION, stored(store).designVersion)
        assertEquals(9, stored(store).pumpBurstSec)
    }

    @Test
    fun aFlowOfTheSettingsSeesEarlyChangeAndLoadedValue() = runTest {
        val store = FaultyTextStore(mapOf(SettingsRepository.FILE to settingsText))
        val repo = SettingsRepository(store, backgroundScope)
        val seen = mutableListOf<Int>()
        backgroundScope.launch { repo.settings.collect { seen += it.pumpBurstSec } }
        runCurrent()
        repo.update { it.copy(pumpBurstSec = 9) }
        runCurrent()
        repo.load()
        repo.update { it.copy(pumpBurstSec = 11) }
        runCurrent()
        assertEquals(11, seen.last())
        assertEquals(listOf(AppSettings().pumpBurstSec, 9), seen.take(2))
    }

    @Test
    fun workflowsChangedBeforeLoadingAreAddedToTheStoredOnes() = runTest {
        val store = FaultyTextStore()
        WorkflowRepository(store, backgroundScope, defaults = { emptyList() }).apply {
            load()
            save(Workflow(id = "mine", name = "Mine"))
            save(Workflow(id = "other", name = "Other"))
        }
        runCurrent()

        val repo = WorkflowRepository(store, backgroundScope, defaults = { listOf(Workflow(id = "example", name = "Example")) })
        repo.save(Workflow(id = "new", name = "New"))
        repo.recordRun("mine")
        assertEquals("New", repo.get("new")?.name)
        repo.load()
        runCurrent()
        assertEquals(listOf("mine", "other", "new"), repo.workflows.value.map { it.id })
        assertEquals(1, repo.get("mine")?.runCount)
        val again = WorkflowRepository(store, backgroundScope).apply { load() }
        assertEquals(repo.workflows.value, again.workflows.value)
    }

    @Test
    fun sessionsChangedBeforeLoadingAreAddedToTheStoredOnes() = runTest {
        val store = history(3)
        val repo = SessionRepository(store, backgroundScope)
        repo.save(session("new", 9))
        repo.delete("s1")
        repo.annotate("s0", "good", 5)
        advanceTimeBy(60_000)
        assertEquals(emptyList(), store.log, "neither index nor curves are touched before loading")
        repo.load()
        runCurrent()
        assertEquals(listOf("new", "s2", "s0"), repo.summaries.value.map { it.id })
        assertEquals("good", repo.summaries.value.last().note)
        assertEquals(listOf("s1"), repo.deleted.value.map { it.id })
        assertEquals(setOf("sessions.json", "session-s0.json", "session-s2.json", "session-new.json"), store.files.keys)
        assertEquals(SessionRepository.INDEX, store.log.last(), "the index comes after the curves it lists")
    }

    @Test
    fun mergingWaitsForTheHistory() = runTest {
        val store = history(2)
        val repo = SessionRepository(store, backgroundScope)
        var added = -1
        val merging = launch { added = repo.mergeIn(listOf(session("s0", 0).summary(), session("x", 5).summary()), emptyList()) }
        runCurrent()
        assertEquals(-1, added)
        repo.load()
        merging.join()
        assertEquals(1, added, "s0 is known here, which only the loaded history tells")
        assertEquals(listOf("x", "s1", "s0"), repo.summaries.value.map { it.id })
    }

    /** The first `onStop` can come before the counts are read. */
    @Test
    fun goingToTheBackgroundBeforeLoadingKeepsTheCounts() = runTest {
        val before = UsageStats(since = epochOfDate(2026, 12, 1), firstVersion = "0.44.0", actions = mapOf("pump" to 41, "heater" to 3))
        val store = FaultyTextStore(mapOf(UsageTracker.FILE to VapoJson.encodeToString(UsageStats.serializer(), before)))
        val usage = UsageTracker(store, backgroundScope)
        usage.action("pump")
        usage.background()
        runCurrent()
        assertEquals(0, store.attempts)
        usage.load()
        runCurrent()
        val expected = before.copy(actions = mapOf("pump" to 42, "heater" to 3))
        assertEquals(expected, usage.stats.value)
        assertEquals(expected, VapoJson.decodeFromString(store.files.getValue(UsageTracker.FILE)))
    }

    /** Whether counting is switched on is a setting, so only the loaded settings can tell. */
    @Test
    fun earlyCountsAreDroppedWhenCountingIsSwitchedOff() = runTest {
        var on = true // the default, before the settings are read
        val usage = UsageTracker(FaultyTextStore(), backgroundScope, enabled = { on })
        usage.action("pump")
        on = false
        usage.load()
        assertTrue(usage.stats.value.isEmpty)
    }

    // --------------------------------------------------------------------------------- unreadable files

    @Test
    fun aFileHeldForAMomentIsReadAfterAll() = runTest {
        val store = FaultyTextStore(mapOf(SettingsRepository.FILE to settingsText)).apply { failingReads = 3 }
        val problems = StorageProblems()
        val repo = SettingsRepository(store, backgroundScope, problems = problems).apply { load() }
        assertEquals(userSettings, repo.settings.value)
        assertTrue(problems.notice.value.isEmpty)
    }

    @Test
    fun unreadableSettingsAreNeverWritten() = runTest {
        val store = FaultyTextStore(mapOf(SettingsRepository.FILE to settingsText)).apply { failingReads = FaultyTextStore.ALWAYS }
        val problems = StorageProblems()
        val repo = SettingsRepository(store, backgroundScope, problems = problems)
        repo.update { it.copy(pumpBurstSec = 9) }
        repo.load()
        repo.update { it.copy(quickTemps = listOf(180.0)) }
        advanceTimeBy(120_000)
        // Not even when the file could be read again: the app does not know what is in it
        store.failingReads = 0
        repo.update { it.copy(quickTemps = listOf(190.0)) }
        repo.load()
        advanceTimeBy(120_000)

        assertEquals(0, store.attempts)
        assertEquals(settingsText, store.files[SettingsRepository.FILE])
        assertEquals(listOf(190.0), repo.settings.value.quickTemps, "the app itself goes on")
        assertEquals(setOf(StoredData.Settings), problems.notice.value.unreadable)
        assertFalse(problems.complete)

        problems.dismiss()
        repo.update { it.copy(pumpBurstSec = 3) }
        advanceTimeBy(120_000)
        assertTrue(problems.notice.value.isEmpty, "told once")
        assertFalse(problems.complete, "but still no backup in this run")
    }

    @Test
    fun unreadableWorkflowsAreNotReplacedByTheExamples() = runTest {
        val text = """{"version":1,"workflows":[{"id":"mine","name":"Mine"}]}"""
        val store = FaultyTextStore(mapOf(WorkflowRepository.FILE to text)).apply { failingReads = FaultyTextStore.ALWAYS }
        val problems = StorageProblems()
        val repo = WorkflowRepository(store, backgroundScope, problems = problems).apply { load() }
        repo.save(Workflow(id = "new", name = "New"))
        advanceTimeBy(120_000)
        assertEquals(mapOf(WorkflowRepository.FILE to text), store.files)
        assertEquals(setOf(StoredData.Workflows), problems.unreadable.value)
    }

    @Test
    fun anUnreadableHistoryLosesNeitherIndexNorCurves() = runTest {
        val store = history(3)
        val before = store.files.toMap()
        store.failingReads = FaultyTextStore.ALWAYS
        val problems = StorageProblems()
        val repo = SessionRepository(store, backgroundScope, problems = problems).apply { load() }
        assertTrue(repo.loaded.value, "the history page does not wait forever")
        repo.save(session("new", 9))
        repo.delete("s1")
        repo.replaceAll(listOf(session("s2", 2).summary()), emptyList())
        advanceTimeBy(120_000)
        assertEquals(before, store.files)
        assertEquals(setOf(StoredData.History), problems.unreadable.value)
    }

    @Test
    fun unreadableUsageCountsStayAndDoNotStopTheBackup() = runTest {
        val store = FaultyTextStore(mapOf(UsageTracker.FILE to "{}")).apply { failingReads = FaultyTextStore.ALWAYS }
        val problems = StorageProblems()
        val usage = UsageTracker(store, backgroundScope, problems = problems).apply { load() }
        usage.action("pump")
        usage.background()
        usage.reset()
        advanceTimeBy(120_000)
        assertEquals("{}", store.files[UsageTracker.FILE])
        assertTrue(problems.complete)
    }

    /** Without the user's limit the default one would delete the curves of the older sessions. */
    @Test
    fun unknownSettingsDeleteNoCurves() = runTest {
        val store = history(4)
        store.failingReads = FaultyTextStore.ALWAYS
        val settings = SettingsRepository(store, backgroundScope, problems = StorageProblems())
        assertEquals(Int.MAX_VALUE, settings.curveLimit, "not read yet")
        settings.load()
        assertEquals(Int.MAX_VALUE, settings.curveLimit, "unreadable")
        store.failingReads = 0
        SessionRepository(store, backgroundScope, keepCurves = { settings.curveLimit }).load()
        runCurrent()
        assertEquals(emptyList(), store.log)

        val known = SettingsRepository(FaultyTextStore(), backgroundScope).apply { load() }
        known.update { it.copy(history = HistorySettings(keepCurves = 50)) }
        assertEquals(50, known.curveLimit)
    }

    /**
     * A damaged settings file loses the user's curve limit: the default must delete nothing, also after the next start,
     * when the file is whole again but still without the user's choice (inbox/vapo-app#147).
     */
    @Test
    fun aLostCurveLimitDeletesNoCurves() = runTest {
        val unknownStyle = VapoJson.encodeToString(AppSettings.serializer(), AppSettings(history = HistorySettings(keepCurves = 50)))
            .replace(Regex("\"widgetStyle\": \"\\w+\""), "\"widgetStyle\": \"FromTheFuture\"")
        for (text in listOf("{ damaged", unknownStyle)) {
            val store = FaultyTextStore(mapOf(SettingsRepository.FILE to text))
            val settings = SettingsRepository(store, backgroundScope).apply { load() }
            assertEquals(Int.MAX_VALUE, settings.curveLimit, text.take(20))
            settings.update { it.copy(pumpBurstSec = 9) }
            runCurrent()

            val again = SettingsRepository(store, backgroundScope).apply { load() }
            assertEquals(9, again.settings.value.pumpBurstSec)
            assertEquals(Int.MAX_VALUE, again.curveLimit, "the choice is still missing: ${text.take(20)}")
            // Confirming the very value that is shown counts as a choice too
            val limits = mutableListOf<Int>()
            backgroundScope.launch { again.curveLimitChanges.collect { limits += it } }
            runCurrent()
            again.update { it.copy(history = it.history.withCurveLimit(it.history.keepCurves)) }
            runCurrent()
            assertEquals(listOf(again.settings.value.history.keepCurves), limits, "applied right away")
        }
    }

    /** A damaged file is replaced only after its copy was written (inbox/vapo-app#100). */
    @Test
    fun aDamagedFileThatCannotBeCopiedIsNotOverwritten() = runTest {
        val store = FaultyTextStore(mapOf(SettingsRepository.FILE to "{ damaged")).apply { failingWrites = { "damaged" in it } }
        val problems = StorageProblems()
        val repo = SettingsRepository(store, backgroundScope, problems = problems).apply { load() }
        repo.update { it.copy(pumpBurstSec = 9) }
        advanceTimeBy(120_000)
        assertEquals("{ damaged", store.files[SettingsRepository.FILE])
        assertEquals(setOf(StoredData.Settings), problems.unreadable.value)
    }

    @Test
    fun theDamagedNoticeNeedsNoWorkingDisk() = runTest {
        val store = FaultyTextStore(mapOf(SettingsRepository.FILE to "{ damaged"))
        store.failingWrites = { it == DamagedFiles.NOTICE_FILE }
        val damaged = DamagedFiles(store)
        val repo = SettingsRepository(store, backgroundScope, damaged).apply { load() }
        assertEquals(setOf(StoredData.Settings), damaged.pending.value)
        repo.update { it.copy(pumpBurstSec = 9) }
        runCurrent()
        assertEquals(9, stored(store).pumpBurstSec, "the copy exists, so the file may be written")
        damaged.dismiss()
        assertTrue(damaged.pending.value.isEmpty())
        store.failingReads = FaultyTextStore.ALWAYS
        damaged.load()
        assertNull(store.files[DamagedFiles.NOTICE_FILE])
    }
}
