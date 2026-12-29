package sunny.app.sb.vapo.backup

import android.content.Context
import java.io.File
import java.io.OutputStream

/**
 * Has [fill] write a file in the app's own cache and hands it to [use] when it is complete; afterwards it is deleted.
 *
 * For what is written into a document of another app (a cloud folder, the "save as" dialog). Opening such a document empties it,
 * and it cannot be replaced by a rename ([sunny.app.sb.vapo.app.BackupFolder.write]). So everything that can go wrong while a large text is made
 * (too little memory, a full disk) has to happen before that. What is left is copying the bytes, which needs almost no
 * memory (inbox/vapo-app#151).
 */
internal inline fun <T> withPreparedFile(context: Context, fill: (OutputStream) -> Unit, use: (File) -> T): T {
    val file = File.createTempFile("backup", null, preparedFiles(context).apply { mkdirs() })
    try {
        file.outputStream().use(fill)
        return use(file)
    } finally {
        file.delete()
    }
}

/**
 * Deletes what [withPreparedFile] left over when the system ended the app while it wrote: a whole backup, which nobody needs any
 * more. Only for the start of the process, when nothing is being written yet.
 */
internal fun deletePreparedFiles(context: Context) {
    preparedFiles(context).deleteRecursively()
}

private fun preparedFiles(context: Context) = File(context.cacheDir, "outgoing")
