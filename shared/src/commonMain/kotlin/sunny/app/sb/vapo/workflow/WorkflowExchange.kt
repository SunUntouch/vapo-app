package sunny.app.sb.vapo.workflow

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import sunny.app.sb.vapo.storage.FileContent
import sunny.app.sb.vapo.storage.OwnFile
import sunny.app.sb.vapo.storage.TextInMemory
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.storage.TolerantJson
import sunny.app.sb.vapo.storage.VapoJson
import sunny.app.sb.vapo.storage.decodeOrNull
import sunny.app.sb.vapo.storage.readOwn

private const val MAX_FILE_NAME_LENGTH = 40

/**
 * Exchange format for sharing workflows (file, share sheet, clipboard, QR code):
 *
 * ```json
 * {"format":"vapo-workflows","version":1,"workflows":[ … ]}
 * ```
 *
 * Only what describes a workflow travels; the personal state (favorite, lock, usage counter, change times) stays
 * on the device. On import every workflow gets a new id, so it never replaces an existing one.
 */
object WorkflowExchange {
    const val FORMAT = "vapo-workflows"

    /** Format version this app writes and reads, see [OwnFile.version]. */
    const val VERSION = 1

    /** Mime type and file name ending of exported files. */
    const val MIME = "application/json"
    const val FILE_SUFFIX = ".vapo.json"

    /**
     * Format and version always go into the text, also into the compact one without defaults: only then an app that
     * cannot read a QR code can say "from a newer version" (before inbox/vapo-app#140 the QR codes had neither).
     */
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    private data class Bundle(
        @EncodeDefault override val format: String = FORMAT,
        @EncodeDefault override val version: Int = VERSION,
        val workflows: List<Workflow>,
    ) : OwnFile

    /** Compact JSON for the QR code and the clipboard: no defaults, no indentation. */
    private val compact = Json(VapoJson) {
        encodeDefaults = false
        prettyPrint = false
    }

    /** [workflows] without their personal state. */
    private fun clean(workflows: List<Workflow>) =
        workflows.map {
            it.copy(favorite = false, lock = WorkflowLock.None, runCount = 0, lastRunAt = null).withoutTimes()
        }

    /** Readable file content (indented). */
    fun toFile(workflows: List<Workflow>): String =
        VapoJson.encodeToString(Bundle.serializer(), Bundle(workflows = clean(workflows)))

    /** Short text for the QR code and the clipboard. */
    fun toCompact(workflows: List<Workflow>): String =
        compact.encodeToString(Bundle.serializer(), Bundle(workflows = clean(workflows)))

    /**
     * Reads shared workflows from [source]: the exchange format, a plain list of workflows or a
     * single workflow (e.g. copied from workflows.json). Without a workflow with steps it counts as something else.
     * Every workflow gets a new id and starts unlocked, without star or statistics.
     */
    fun read(source: TextSource): FileContent<List<Workflow>> = when (val bundle = source.readOwn(Bundle.serializer(), FORMAT, VERSION)) {
        is FileContent.Found -> offered(bundle.value.workflows)
        FileContent.TooNew -> FileContent.TooNew
        FileContent.Unreadable -> FileContent.Unreadable
        FileContent.Other -> offered(
            source.decodeOrNull(TolerantJson, ListSerializer(Workflow.serializer()))
                ?: listOfNotNull(source.decodeOrNull(TolerantJson, Workflow.serializer())),
        )
    }

    private fun offered(found: List<Workflow>): FileContent<List<Workflow>> {
        val usable = clean(found).filter { it.steps.isNotEmpty() }.map { it.copy(id = Workflow.newId()) }
        return if (usable.isEmpty()) FileContent.Other else FileContent.Found(usable, complete = true)
    }

    /** The shared workflows in [text], null when there are none this app can read ([read]). */
    fun parse(text: String): List<Workflow>? = (read(TextInMemory(text)) as? FileContent.Found)?.value

    /** A file name for [workflows]: the name of a single one, otherwise a generic one. */
    fun fileName(workflows: List<Workflow>): String {
        val base = workflows.singleOrNull()?.name ?: "workflows"
        return base.replace(Regex("""[^\p{L}\d _-]"""), "").trim().ifEmpty { "workflow" }.take(MAX_FILE_NAME_LENGTH) + FILE_SUFFIX
    }

    /** Largest text that still fits into a QR code we can show and scan reliably. */
    const val QR_MAX_CHARS = 1800
}
