package sunny.app.sb.vapo

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.io.File
import java.io.FileNotFoundException
import java.io.OutputStream
import kotlin.concurrent.thread
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.offerImport
import sunny.app.sb.vapo.app.offerImportFile
import sunny.app.sb.vapo.backup.withPreparedFile
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.storage.StreamSource
import sunny.app.sb.vapo.storage.writeTo
import sunny.app.sb.vapo.ui.WorkflowTransfer
import sunny.app.sb.vapo.workflow.WorkflowExchange

/** Waits for the "save as" dialog to return a target, then [fill] writes the content; [saved] is reported once it is written. */
class PendingSave(val fill: (OutputStream) -> Unit, val saved: AppMessage?)

/**
 * Android side of sharing workflows: share sheet (file via FileProvider), the system "save as" and
 * "open" dialogs (Storage Access Framework) and the QR scanner of zxing-android-embedded.
 * Everything that brings workflows in ends in VapoController.offerImport (files through
 * offerImportFile, which reports an unreadable file), which shows the dialog.
 *
 * Must be created during the activity's initialisation (it registers activity result launchers).
 */
class AndroidWorkflowTransfer(private val activity: ComponentActivity) : WorkflowTransfer {

    private val app get() = activity.application as VapoApplication

    /**
     * The result comes to the activity that is there then: turning the phone creates a new one behind the dialog, so
     * the content waits in the app ([VapoApplication.pendingSave]). It is only lost when Android ends the whole app
     * meanwhile: the target then comes back without a content.
     */
    private val saveLauncher = activity.registerForActivityResult(ActivityResultContracts.CreateDocument(WorkflowExchange.MIME)) { uri ->
        val pending = app.pendingSave
        app.pendingSave = null
        if (uri != null)
            write(uri, pending)
    }

    private val openLauncher = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null)
            importFrom(uri)
    }

    private val scanLauncher = activity.registerForActivityResult(ScanContract()) { result ->
        // Null = cancelled
        result.contents?.let { app.controller.offerImport(it) }
    }

    override fun share(fileName: String, content: String) {
        // The file goes to the cache; the FileProvider hands a readable link to the receiving app
        val dir = File(activity.cacheDir, SHARE_DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, fileName)
        file.writeText(content)
        val uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(WorkflowExchange.MIME)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The app itself accepts workflow files too, but sharing to itself makes no sense
        val chooser = Intent.createChooser(send, null)
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(activity, MainActivity::class.java)))
        activity.startActivity(chooser)
    }

    override fun save(fileName: String, content: String, saved: AppMessage?) = save(fileName, PendingSave({ it.write(content.toByteArray(Charsets.UTF_8)) }, saved))

    override fun save(fileName: String, text: JsonText<*>, saved: AppMessage?) = save(fileName, PendingSave({ text.writeTo(it) }, saved))

    private fun save(fileName: String, pending: PendingSave) {
        // One dialog at a time: a second one would find its content already used up by the first
        if (app.pendingSave != null)
            return
        app.pendingSave = pending
        saveLauncher.launch(fileName)
    }

    override fun open() {
        // Any type: file managers and clouds often report .json files as octet-stream
        openLauncher.launch(arrayOf("*/*"))
    }

    override fun scanQr() {
        val s = stringsFor(app.settings.settings.value.language)
        val options = ScanOptions()
            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt(s.importQr)
            .setBeepEnabled(false)
            .setOrientationLocked(false)
        scanLauncher.launch(options)
    }

    /**
     * Handles an incoming intent: a file opened with the app (VIEW) or shared to it (SEND, as file
     * or as text). Returns true when it was one of those.
     */
    fun handle(intent: Intent?): Boolean {
        intent ?: return false
        when (intent.action)
        {
            Intent.ACTION_VIEW -> intent.data?.let { importFrom(it); return true }
            Intent.ACTION_SEND -> {
                val stream = if (android.os.Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
                if (stream != null)
                {
                    importFrom(stream)
                    return true
                }
                intent.getStringExtra(Intent.EXTRA_TEXT)?.let { app.controller.offerImport(it); return true }
            }
        }
        return false
    }

    /**
     * Has [uri] read in the background and its content offered. A file that cannot be read (no permission, no stream)
     * gives "could not be read" instead of "nothing found" (inbox/vapo-app#125).
     */
    private fun importFrom(uri: Uri) {
        val resolver = app.contentResolver
        app.controller.offerImportFile(
            StreamSource(size = { sizeOf(uri) }) { resolver.openInputStream(uri) ?: throw FileNotFoundException("no stream") },
        )
    }

    /** Size of the document at [uri] in bytes, null when its provider does not say. */
    private fun sizeOf(uri: Uri): Long? = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()

    /**
     * Writes [pending] to the chosen [uri] off the main thread. Without a content (see [saveLauncher])
     * or when writing fails, the user is told and the empty file the dialog created is removed. An existing file the user chose is
     * only touched when the whole content is ready ([withPreparedFile]).
     */
    private fun write(uri: Uri, pending: PendingSave?) {
        thread(name = "workflow-export") {
            val ok = pending != null && runCatching {
                withPreparedFile(activity, pending.fill) { file ->
                    file.inputStream().use { content -> activity.contentResolver.openOutputStream(uri, "wt")?.use { content.copyTo(it) } != null }
                }
            }.getOrDefault(false)
            if (!ok)
                deleteIfEmpty(uri)
            val message = if (ok) pending.saved else AppMessage.SaveFailed
            if (message != null)
                activity.runOnUiThread { app.controller.report(message) }
        }
    }

    /** Deletes the document at [uri] only when it is surely empty: the user may have picked an existing file. */
    private fun deleteIfEmpty(uri: Uri) {
        runCatching {
            val empty = activity.contentResolver.openInputStream(uri)?.use { it.read() == -1 } ?: false
            if (empty)
                DocumentsContract.deleteDocument(activity.contentResolver, uri)
        }
    }

    private companion object {
        /** Folder in the cache for shared files (see res/xml/file_paths.xml). */
        const val SHARE_DIR = "shared"
    }
}
