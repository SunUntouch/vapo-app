package sunny.app.sb.vapo.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.storage.Tombstone
import sunny.app.sb.vapo.ui.EditorKind
import sunny.app.sb.vapo.ui.WorkflowEditorState

/** Saving from the editor while the workflow was replaced underneath it (inbox/vapo-app#141). */
class WorkflowSaveEditTest {
    private var now = 1_000_000L

    private suspend fun TestScope.repo() =
        WorkflowRepository(InMemoryTextStore(), backgroundScope, defaults = { emptyList() }, clock = { now }).apply {
            load()
            save(Workflow(id = "w", name = "Old", steps = listOf(WorkflowStep.Wait(1))))
            now += 1_000
        }

    /** Opens "w", lets [meanwhile] happen, types [name] (null = nothing) and saves, like the app. */
    private fun WorkflowRepository.edit(name: String?, meanwhile: () -> Unit): Workflow {
        // Also through the saved state of the activity
        val editor = WorkflowEditorState.decode(WorkflowEditorState(EditorKind.Existing, get("w")!!).encode())!!
        if (name != null)
            editor.name = name
        meanwhile()
        now += 1_000
        return saveEdit(editor.original, editor.toSave(get("w"), "?"), " (PC)")
    }

    private fun WorkflowRepository.syncedFromPhone(change: (Workflow) -> Workflow) {
        val old = get("w")!!
        syncIn(listOf(change(old).changedFrom(old, now + 2)), emptyList())
    }

    private val WorkflowRepository.names get() = workflows.value.map { it.name }

    @Test
    fun aVersionThatArrivedMeanwhileStaysAndTheEditsBecomeACopy() = runTest {
        val repo = repo()
        val saved = repo.edit("Typed") { repo.syncedFromPhone { it.copy(name = "From phone") } }
        assertEquals(listOf("From phone", "Typed (PC)"), repo.names)
        assertNotEquals("w", saved.id)
        assertEquals("Typed (PC)", saved.name)
    }

    @Test
    fun withoutAnythingTypedTheNewVersionJustStays() = runTest {
        val repo = repo()
        repo.edit(null) { repo.syncedFromPhone { it.copy(name = "From phone") } }
        assertEquals(listOf("From phone"), repo.names)
    }

    @Test
    fun aStarARunOrTheSameEditMeanwhileMakesNoCopy() = runTest {
        val repo = repo()
        val saved = repo.edit("Typed") {
            repo.syncedFromPhone { it.copy(favorite = true) }
            repo.recordRun("w")
        }
        assertEquals("w", saved.id)
        assertEquals(listOf("Typed"), repo.names)
        assertEquals(true to 1, saved.favorite to saved.runCount)
        repo.edit("Same") { repo.syncedFromPhone { it.copy(name = "Same") } }
        assertEquals(listOf("Same"), repo.names)
    }

    @Test
    fun lockedMeanwhileTheEditsBecomeACopy() = runTest {
        val repo = repo()
        repo.edit("Typed") { repo.syncedFromPhone { it.copy(lock = WorkflowLock.Full) } }
        assertEquals(listOf("Old", "Typed (PC)"), repo.names)
    }

    @Test
    fun deletedMeanwhileItComesBackWithTheEdits() = runTest {
        val repo = repo()
        val marker = Tombstone("w", now + 60_000, known = repo.get("w")!!.versions)
        val saved = repo.edit("Typed") { repo.syncIn(emptyList(), listOf(marker)) }
        assertEquals(listOf("Typed"), repo.names)
        // The same marker comes with every backup of the other device
        repo.syncIn(emptyList(), listOf(marker))
        assertEquals(listOf("w"), repo.workflows.value.map { it.id })
        assertEquals(emptyList(), repo.deleted.value)
        assertEquals("Typed", saved.name)
    }

    @Test
    fun aNewWorkflowIsSavedAsItIs() = runTest {
        val repo = repo()
        val draft = Workflow(name = "New", steps = listOf(WorkflowStep.Wait(3)))
        val saved = repo.saveEdit(draft, draft.copy(name = "Named"), " (PC)")
        assertEquals(draft.copy(name = "Named", changedAt = now), saved)
    }
}
