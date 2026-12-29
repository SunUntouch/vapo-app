package sunny.app.sb.vapo.storage

import kotlinx.coroutines.test.runTest
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * The desktop [FileTextStore]: atomic write via a temporary file, read, overwrite and delete, and
 * damaged files left by a crash (inbox/vapo-app#94).
 */
class FileTextStoreTest {

    private val root: File = Files.createTempDirectory("vapo-store").toFile()

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun writeCreatesTheFolderAndReadsBack() = runTest {
        val dir = File(root, "data")
        val store = FileTextStore(dir)
        assertNull(store.read("settings.json"))

        store.write("settings.json", "{\"a\":1}")
        assertEquals("{\"a\":1}", store.read("settings.json"))
        // No temporary file is left behind
        assertFalse(File(dir, "settings.json.tmp").exists())
    }

    @Test
    fun writeReplacesAnExistingFile() = runTest {
        val store = FileTextStore(root)
        store.write("w.json", "old")
        store.write("w.json", "new äöü °C")
        assertEquals("new äöü °C", store.read("w.json"))
    }

    @Test
    fun deleteRemovesTheFileAndToleratesMissingOnes() = runTest {
        val store = FileTextStore(root)
        store.write("x.json", "1")
        store.delete("x.json")
        assertNull(store.read("x.json"))
        store.delete("never-written.json")
    }

    @Test
    fun aFolderWithTheSameNameIsNotReadAsFile() = runTest {
        File(root, "dir.json").mkdirs()
        assertNull(FileTextStore(root).read("dir.json"))
    }

    @Test
    fun aTemporaryFileLeftByACrashChangesNothing() = runTest {
        val store = FileTextStore(root)
        store.write("settings.json", "good")
        // A process that ended in the middle of the next write leaves a half written temporary file
        File(root, "settings.json.tmp").writeText("{\"half")
        assertEquals("good", store.read("settings.json"))
        store.write("settings.json", "newer")
        assertEquals("newer", store.read("settings.json"))
        assertFalse(File(root, "settings.json.tmp").exists())
    }

    /** A half written backup of several MB would keep a full disk full (inbox/vapo-app#139). */
    @Test
    fun aFailedWriteLeavesNoTemporaryFile() = runTest {
        // A folder with something in it cannot be replaced by a file
        File(root, "restore.json/child").mkdirs()
        assertFailsWith<IOException> { FileTextStore(root).write("restore.json", "content") }
        assertEquals(listOf("restore.json"), root.list().orEmpty().toList())
    }

    @Test
    fun deletingAFileAlsoRemovesWhatACrashLeftOfIt() = runTest {
        File(root, "restore.json.tmp").writeText("{\"half")
        FileTextStore(root).delete("restore.json")
        assertEquals(emptyList(), root.list().orEmpty().toList())
    }

    @Test
    fun anEmptyOrBinaryFileIsReadWithoutCrash() = runTest {
        val store = FileTextStore(root)
        File(root, "empty.json").writeBytes(ByteArray(0))
        assertEquals("", store.read("empty.json"))
        // Bytes that are no UTF-8 are replaced, not thrown; the JSON reader then falls back
        File(root, "binary.json").writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x7B))
        assertEquals(4, store.read("binary.json")?.length)
    }

    /** Null means "new installation", so a file another program holds must not give null (inbox/vapo-app#138). */
    @Test
    fun aFileThatCannotBeOpenedIsNotAMissingOne() = runTest {
        // Only Windows refuses to read what another handle has locked; elsewhere there is nothing to test
        if (!System.getProperty("os.name").startsWith("Windows"))
            return@runTest
        val store = FileTextStore(root)
        store.write("settings.json", "mine")
        RandomAccessFile(File(root, "settings.json"), "rw").use { other ->
            other.channel.lock().use {
                assertFailsWith<IOException> { store.read("settings.json") }
                assertFailsWith<IOException> { store.delete("settings.json") }
            }
        }
        assertEquals("mine", store.read("settings.json"))
    }

    @Test
    fun aReplaceWaitsForAReaderThatHoldsTheFileOpen() = runTest {
        val store = FileTextStore(root)
        // Windows refuses to replace a file another java.io handle holds open (inbox/vapo-app#116:
        // the automatic backup read a session file while the recorder wrote it). The write tries
        // again until the reader is done; on Linux it simply succeeds at once.
        store.write("session.json", "old")
        val target = File(root, "session.json")
        val reader = java.io.FileInputStream(target)
        // The reader lets go after 150 ms, from a timer thread (real time, not the test's virtual time)
        val timer = java.util.Timer()
        timer.schedule(object : java.util.TimerTask() {
            override fun run() = reader.close()
        }, 150)
        store.write("session.json", "new")
        timer.cancel()
        reader.close()
        assertEquals("new", store.read("session.json"))
        assertFalse(File(root, "session.json.tmp").exists())
    }
}
