package sunny.app.sb.vapo.workflow

import sunny.app.sb.vapo.i18n.En
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.DESIGN_VERSION
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.settings.ThemeMode
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.storage.VapoJson

/** Saving/loading workflows and settings incl. robustness against broken files. */
class WorkflowRepositoryTest {

    private val allSteps = Workflow(
        id = "w1",
        name = "Alle Schritte",
        model = DeviceModel.Venty,
        steps = listOf(
            WorkflowStep.SetTarget(185.0, waitUntilReached = false),
            WorkflowStep.Heater(true),
            WorkflowStep.Wait(30),
            WorkflowStep.Pump(10),
            WorkflowStep.SetHeatMode(HeatMode.SuperBoost),
            WorkflowStep.Notify("Hallo"),
        ),
        heaterOffAtEnd = false,
    )

    @Test
    fun firstStartCreatesDefaults() = runTest {
        val store = InMemoryTextStore()
        val repo = WorkflowRepository(store, backgroundScope)
        repo.load()
        assertEquals(DefaultWorkflows.all(En), repo.workflows.value)
        assertNotNull(store.files[WorkflowRepository.FILE])
    }

    @Test
    fun saveRoundTripsAllStepTypes() = runTest {
        val store = InMemoryTextStore()
        val repo = WorkflowRepository(store, backgroundScope, clock = { 5_000L })
        repo.load()
        repo.save(allSteps)
        runCurrent()

        val json = store.files.getValue(WorkflowRepository.FILE)
        assertTrue("\"type\": \"pump\"" in json, json)

        val reloaded = WorkflowRepository(store, backgroundScope).apply { load() }
        // Saving stamps the change time (history sync, inbox/vapo-app#128)
        assertEquals(allSteps.copy(changedAt = 5_000L), reloaded.get("w1"))
    }

    @Test
    fun saveReplacesDeleteRemovesDuplicateCopies() = runTest {
        val repo = WorkflowRepository(InMemoryTextStore(), backgroundScope)
        repo.load()
        val n = repo.workflows.value.size

        repo.save(allSteps)
        repo.save(allSteps.copy(name = "Umbenannt"))
        assertEquals(n + 1, repo.workflows.value.size)
        assertEquals("Umbenannt", repo.get("w1")?.name)

        repo.duplicate("w1", " (copy)")
        assertEquals(n + 2, repo.workflows.value.size)
        assertTrue(repo.workflows.value.any { it.name == "Umbenannt (copy)" && it.id != "w1" })

        repo.delete("w1")
        assertEquals(null, repo.get("w1"))
    }

    @Test
    fun locksFavoritesUndoAndStatistics() = runTest {
        var now = 1_000L
        val repo = WorkflowRepository(InMemoryTextStore(), backgroundScope, clock = { now })
        repo.load()
        repo.save(allSteps)
        val order = repo.workflows.value.map { it.id }

        // Delete protection: delete refuses, editing still works
        repo.setLock("w1", WorkflowLock.Delete)
        assertEquals(null, repo.delete("w1"))
        repo.save(repo.get("w1")!!.copy(name = "Neu"))
        assertEquals("Neu", repo.get("w1")?.name)

        // Full lock: editing refused too, the star still works
        repo.setLock("w1", WorkflowLock.Full)
        repo.save(repo.get("w1")!!.copy(name = "Nochmal"))
        assertEquals("Neu", repo.get("w1")?.name)
        repo.setFavorite("w1", true)
        assertTrue(repo.get("w1")!!.favorite)

        // Statistics survive an edit made with an older copy; a copy starts fresh
        repo.setLock("w1", WorkflowLock.None)
        val opened = repo.get("w1")!!
        repo.recordRun("w1")
        now = 2_000L
        repo.recordRun("w1")
        repo.save(opened.copy(name = "Edit"))
        assertEquals(2, repo.get("w1")?.runCount)
        assertEquals(2_000L, repo.get("w1")?.lastRunAt)
        repo.duplicate("w1", " (copy)")
        val copy = repo.workflows.value.first { it.name == "Edit (copy)" }
        assertEquals(0, copy.runCount)
        assertEquals(false, copy.favorite)

        // Undo puts a deleted workflow back at its place
        repo.delete(copy.id)
        val deleted = assertNotNull(repo.delete("w1"))
        repo.restore(deleted)
        assertEquals(order, repo.workflows.value.map { it.id })
    }

    /** Each undo brings back its own workflow, at its own place, whatever was deleted before or after (inbox/vapo-app#145). */
    @Test
    fun everyDeletionHasItsOwnUndo() = runTest {
        suspend fun deletedTwo(first: String, second: String) = WorkflowRepository(InMemoryTextStore(), backgroundScope, defaults = { emptyList() }).also { repo ->
            repo.load()
            listOf("a", "b", "c", "d").forEach { repo.save(Workflow(id = it, name = it)) }
            assertTrue(repo.deleteUndoable(first))
            assertTrue(repo.deleteUndoable(second))
        }
        fun WorkflowRepository.ids() = workflows.value.map { it.id }
        for ((first, second) in listOf("a" to "b", "b" to "a", "b" to "d", "c" to "b")) {
            val both = deletedTwo(first, second)
            assertEquals(listOf(first, second), both.undoable.value.map { it.workflow.id })
            both.restore(both.undoable.value.first())
            assertEquals(listOf("a", "b", "c", "d") - second, both.ids())
            both.restore(both.undoable.value.single())
            assertEquals(listOf("a", "b", "c", "d"), both.ids(), "$first, then $second")
            assertEquals(emptyList(), both.undoable.value)
            assertEquals(emptyList(), both.deleted.value)

            val onlySecond = deletedTwo(first, second)
            onlySecond.forget(onlySecond.undoable.value.first())
            onlySecond.restore(onlySecond.undoable.value.single())
            assertEquals(listOf("a", "b", "c", "d") - first, onlySecond.ids())
        }
    }

    @Test
    fun aProtectedWorkflowIsNotOfferedForUndo() = runTest {
        val repo = WorkflowRepository(InMemoryTextStore(), backgroundScope)
        repo.load()
        repo.save(allSteps)
        repo.setLock("w1", WorkflowLock.Delete)
        assertEquals(false, repo.deleteUndoable("w1"))
        assertEquals(emptyList(), repo.undoable.value)
    }

    @Test
    fun corruptFileFallsBackToDefaults() = runTest {
        val store = InMemoryTextStore(mapOf(WorkflowRepository.FILE to "{ kaputt"))
        val repo = WorkflowRepository(store, backgroundScope)
        repo.load()
        assertEquals(DefaultWorkflows.all(En), repo.workflows.value)
    }

    @Test
    fun unknownFieldsAreIgnored() = runTest {
        val json = """{"version":1,"workflows":[{"id":"a","name":"A","futureField":42,"steps":[{"type":"wait","seconds":5}]}]}"""
        val repo = WorkflowRepository(InMemoryTextStore(mapOf(WorkflowRepository.FILE to json)), backgroundScope)
        repo.load()
        assertEquals(listOf<WorkflowStep>(WorkflowStep.Wait(5)), repo.get("a")?.steps)
    }

    @Test
    fun settingsRoundTrip() = runTest {
        val store = InMemoryTextStore()
        val repo = SettingsRepository(store, backgroundScope)
        repo.load()
        // A fresh installation: current design, and the guided tour waits to be offered (#18)
        assertEquals(AppSettings(designVersion = DESIGN_VERSION, tutorial = sunny.app.sb.vapo.app.TutorialSettings(offerPending = true)), repo.settings.value)

        repo.updateTheme { it.copy(mode = ThemeMode.Dark, primary = "#123456", cornerRadius = 4) }
        repo.update { it.copy(quickTemps = listOf(175.0, 195.0)) }
        runCurrent()

        val reloaded = SettingsRepository(store, backgroundScope).apply { load() }
        assertEquals(repo.settings.value, reloaded.settings.value)
        assertEquals(ThemeMode.Dark, reloaded.settings.value.theme.mode)
        // Pump steps with "during" changes survive the round trip, old pump JSON without it still loads
        val withDuring = Workflow(id = "d", name = "D", steps = listOf(WorkflowStep.Pump(25, listOf(TimedTarget(10, 200.0)))))
        assertEquals(withDuring, VapoJson.decodeFromString<Workflow>(VapoJson.encodeToString(Workflow.serializer(), withDuring)))
        val old = VapoJson.decodeFromString<Workflow>("""{"id":"o","name":"O","steps":[{"type":"pump","seconds":30}]}""")
        assertEquals(WorkflowStep.Pump(30), old.steps.single())

        // Remembered devices survive the round trip; files from before this field load with an empty list
        val known = AppSettings(knownDevices = listOf(KnownDevice("C1:23:45:67:89:AB", "S&B VOLCANO H", DeviceModel.VolcanoHybrid)))
        assertEquals(known, VapoJson.decodeFromString<AppSettings>(VapoJson.encodeToString(AppSettings.serializer(), known)))
        assertEquals(emptyList(), VapoJson.decodeFromString<AppSettings>("""{"keepScreenOn":true}""").knownDevices)

        // The file is human-readable
        assertTrue("\"primary\": \"#123456\"" in store.files.getValue(SettingsRepository.FILE))
    }

    @Test
    fun oldSettingsFileWithoutNewFieldsStillLoads() {
        val s = VapoJson.decodeFromString<AppSettings>("""{"theme":{"mode":"Light"}}""")
        assertEquals(ThemeMode.Light, s.theme.mode)
        assertEquals(AppSettings().quickTemps, s.quickTemps)
    }
}
