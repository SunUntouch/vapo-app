package sunny.app.sb.vapo.desktop

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitDialogParent
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.openFilePicker
import io.github.vinceglb.filekit.dialogs.openFileSaver
import java.awt.Window
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.offerImportFile
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.storage.StreamSource
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.storage.withLargeText
import sunny.app.sb.vapo.storage.writeByRename
import sunny.app.sb.vapo.storage.writeTo
import sunny.app.sb.vapo.ui.WorkflowTransfer

/**
 * Desktop side of moving workflows and full backups in and out of the app (inbox/vapo-app#115):
 * the modern Windows "open" and "save as" dialogs (COM `IFileDialog`, through FileKit and JNA; the
 * older `java.awt.FileDialog` showed the pre-Vista look). There is no share sheet and no camera
 * scanner on the PC, so [canShare] and [canScanQr] are false and the menus hide them.
 *
 * What is opened ends in [VapoController.offerImportFile], exactly as on Android: a full backup from the
 * phone is offered for restoring, a workflow file for importing.
 *
 * @param owner window the dialogs belong to (modal to it).
 * @param scope scope on the UI thread; the file I/O itself runs on [Dispatchers.IO].
 */
class DesktopWorkflowTransfer(
    private val owner: Window,
    private val controller: VapoController,
    private val scope: CoroutineScope,
) : WorkflowTransfer {

    override val canShare: Boolean get() = false
    override val canScanQr: Boolean get() = false

    /** Folder of the last dialog, so the next one starts there (only for this run of the app). */
    private var lastDir: File? = defaultDir()

    private val dialogSettings get() = FileKitDialogSettings(parent = FileKitDialogParent.awt(owner))

    override fun share(fileName: String, content: String) = save(fileName, content)

    override fun scanQr() = Unit

    override fun save(fileName: String, content: String, saved: AppMessage?) = save(fileName, saved) { it.write(content.encodeToByteArray()) }

    override fun save(fileName: String, text: JsonText<*>, saved: AppMessage?) = save(fileName, saved) { text.writeTo(it) }

    private fun save(fileName: String, saved: AppMessage?, fill: (OutputStream) -> Unit) {
        scope.launch {
            val chosen = dialog(AppMessage.SaveFailed) {
                FileKit.openFileSaver(
                    suggestedName = fileName.removeSuffix(FileTransfer.JSON),
                    defaultExtension = FileTransfer.JSON.removePrefix("."),
                    directory = lastDir?.let(::PlatformFile),
                    dialogSettings = dialogSettings,
                )
            } ?: return@launch
            // The Windows dialog asks before overwriting an existing file itself
            val file = FileTransfer.withJsonSuffix(chosen)
            val ok = withContext(Dispatchers.IO) { FileTransfer.write(file, fill) }
            val message = if (ok) saved else AppMessage.SaveFailed
            if (message != null)
                controller.report(message)
        }
    }

    override fun open() {
        scope.launch {
            val file = dialog(AppMessage.ReadFailed) {
                FileKit.openFilePicker(
                    type = FileKitType.File(extensions = setOf(FileTransfer.JSON.removePrefix("."))),
                    directory = lastDir?.let(::PlatformFile),
                    dialogSettings = dialogSettings,
                )
            } ?: return@launch
            controller.offerImportFile(FileTransfer.source(file))
        }
    }

    /**
     * Runs one native dialog and returns the chosen file, null when cancelled. A dialog that fails
     * to open is reported with [failure] (a failed save or a failed read, depending on the dialog)
     * instead of crashing the window.
     */
    private suspend fun dialog(failure: AppMessage, show: suspend () -> PlatformFile?): File? {
        val picked = try {
            show()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            systemLog.failure("Files", "File dialog failed", e)
            controller.report(failure)
            null
        } ?: return null
        return picked.file.also { lastDir = it.parentFile }
    }

    /** First start: the Downloads folder, where a backup from the phone (Nextcloud, mail) usually lands. */
    private fun defaultDir(): File? {
        val home = File(System.getProperty("user.home") ?: return null)
        return File(home, "Downloads").takeIf { it.isDirectory } ?: home
    }
}

/** The plain file parts of [DesktopWorkflowTransfer], without any dialog (unit tested). */
internal object FileTransfer {
    /** Extension of every exchange file (workflows end in `.vapo.json`, backups in `.json`). */
    const val JSON = ".json"

    /** [file] to read it; one that cannot be read or is too large is only noticed then. */
    fun source(file: File): TextSource = StreamSource(size = { file.length() }) { file.inputStream() }

    /**
     * Writes [file] with [fill], false when that failed. A file chosen to be overwritten is only replaced by a complete one
     * (inbox/vapo-app#151).
     */
    suspend fun write(file: File, fill: (OutputStream) -> Unit): Boolean = try {
        withLargeText { writeByRename(File(file.parentFile, "~${file.name}.tmp"), file, mustReachDisk = false, fill = fill) }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        systemLog.failure("Files", "Saving failed", e)
        false
    }

    /** Appends `.json` when the user typed a name without it, so the phone and Windows recognise the file. */
    fun withJsonSuffix(file: File): File =
        if (file.name.endsWith(JSON, ignoreCase = true)) file else File(file.parentFile, file.name + JSON)
}
