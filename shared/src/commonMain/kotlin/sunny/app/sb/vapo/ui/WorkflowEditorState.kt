package sunny.app.sb.vapo.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import sunny.app.sb.vapo.storage.VapoJson
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * What the editor was opened for. The keys are the names of the usage statistics, so they must
 * stay stable.
 *
 * @property screenKey page name while the editor is shown.
 * @property saveAction counted when the workflow is saved.
 * @property discardAction counted when the edits are thrown away.
 */
enum class EditorKind(val screenKey: String, val saveAction: String, val discardAction: String) {
    /** A stored workflow is changed. */
    Existing("screen.workflows.editor", "workflow.editor.save", "workflow.editor.cancel"),

    /** A new workflow from "+ New". */
    New("screen.workflows.editor-new", "workflow.editor.save-new", "workflow.editor.cancel-new"),

    /** The draft of the recording mode; it exists nowhere else until it is saved. */
    Recording("screen.workflows.record-editor", "workflow.record.save", "workflow.record.discard"),
}

/**
 * The open workflow editor: what it started from and what it holds now.
 *
 * The edits live here and not inside the editor composable, so they survive everything that
 * rebuilds the page: another page on top, a rotated screen, a recreated activity (via [Saver]) and
 * changes of the stored workflow (e.g. its run counter when it is started from a widget).
 *
 * @param original the workflow as it was when the editor opened.
 * @param edited the current edits, equal to [original] right after opening.
 * @param selected the step chosen at first.
 */
@Stable
class WorkflowEditorState(
    val kind: EditorKind,
    val original: Workflow,
    edited: Workflow = original,
    selected: Int? = null,
) {
    var name by mutableStateOf(edited.name)

    /** Target device, null = all devices. */
    var model by mutableStateOf(edited.model)

    var heaterOffAtEnd by mutableStateOf(edited.heaterOffAtEnd)

    val steps = mutableStateListOf<WorkflowStep>().apply { addAll(edited.steps) }

    /** Index of the chosen step, whose settings are shown; null = none. */
    var selected by mutableStateOf(selected)

    /** [original] with the current edits. */
    val edited: Workflow
        get() = original.copy(name = name, model = model, steps = steps.toList(), heaterOffAtEnd = heaterOffAtEnd)

    /**
     * Number of differences to [original]: name, target device and "heater off" count once each,
     * the steps by [stepChanges]. Changing a value back makes it disappear from the count.
     */
    val changeCount: Int
        get() = listOf(name != original.name, model != original.model, heaterOffAtEnd != original.heaterOffAtEnd).count { it } +
            stepChanges(original.steps, steps)

    /** True if closing the editor would lose something. A recording is unsaved even without edits. */
    val hasUnsavedWork: Boolean
        get() = kind == EditorKind.Recording || changeCount > 0

    /** A workflow without steps cannot be saved. */
    val canSave: Boolean
        get() = steps.isNotEmpty()

    /**
     * The workflow that "save" writes: the edits on top of [stored] (the current version in the
     * repository, null if it is gone or new), so favorite and lock set in the meantime stay.
     */
    fun toSave(stored: Workflow?, fallbackName: String): Workflow =
        (stored ?: original).copy(
            name = name.ifBlank { fallbackName },
            model = model,
            steps = steps.toList(),
            heaterOffAtEnd = heaterOffAtEnd,
        )

    /** Saved form of the editor for the instance state of the platform. */
    @Serializable
    private data class Snapshot(val kind: EditorKind, val original: Workflow, val edited: Workflow, val selected: Int? = null)

    /** Text form of the editor, read back by [decode]. */
    fun encode(): String = VapoJson.encodeToString(Snapshot.serializer(), Snapshot(kind, original, edited, selected))

    companion object {
        /** Editor restored from [encode]; null for an empty or unreadable text (= editor closed). */
        fun decode(text: String): WorkflowEditorState? =
            runCatching { VapoJson.decodeFromString(Snapshot.serializer(), text) }
                .getOrNull()
                ?.let { WorkflowEditorState(it.kind, it.original, it.edited, it.selected) }

        /** For `rememberSaveable`: an empty text stands for the closed editor. */
        val Saver: Saver<WorkflowEditorState?, String> = Saver(
            save = { it?.encode().orEmpty() },
            restore = { decode(it) },
        )
    }
}

/**
 * Number of steps that differ between [before] and [after]: the fewest additions, removals and
 * replacements that turn one list into the other (edit distance). A changed value counts 1, an
 * inserted step 1, two swapped steps 2.
 */
internal fun stepChanges(before: List<WorkflowStep>, after: List<WorkflowStep>): Int {
    // One row of the distance table: row[j] = distance of the first i steps of "before" to the first j of "after"
    var row = IntArray(after.size + 1) { it }
    for (i in 1..before.size) {
        val next = IntArray(after.size + 1)
        next[0] = i
        for (j in 1..after.size) {
            val replace = row[j - 1] + if (before[i - 1] == after[j - 1]) 0 else 1
            next[j] = minOf(replace, row[j] + 1, next[j - 1] + 1)
        }
        row = next
    }
    return row[after.size]
}
