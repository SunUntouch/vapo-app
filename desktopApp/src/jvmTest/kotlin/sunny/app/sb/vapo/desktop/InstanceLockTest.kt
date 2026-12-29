package sunny.app.sb.vapo.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Only one app per data folder, and no lock is left behind by a crash (inbox/vapo-app#137). */
class InstanceLockTest {
    private val root: File = Files.createTempDirectory("vapo-lock").toFile()
    private val dataDir = File(root, "data")

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    private fun mine() = assertNotNull(assertIs<InstanceLock.Result.Mine>(InstanceLock.acquire(dataDir)).lock)

    @Test
    fun aSecondStartLearnsWhoHasTheLock() {
        val first = mine()
        assertEquals(ProcessHandle.current().pid(), assertIs<InstanceLock.Result.Taken>(InstanceLock.acquire(dataDir)).pid)
        first.close()
        mine().close()
    }

    @Test
    fun anotherDataFolderIsAnotherApp() {
        val first = mine()
        val other = assertIs<InstanceLock.Result.Mine>(InstanceLock.acquire(File(root, "other")))
        assertNotNull(other.lock).close()
        first.close()
    }

    @Test
    fun aFileLeftBehindDoesNotBlock() {
        InstanceLock.fileFor(dataDir).writeText("4711")
        mine().close()
    }

    /** The real thing: another process takes the lock and is killed, as in a crash. */
    @Test
    fun aKilledAppFreesTheLock() {
        val java = File(System.getProperty("java.home"), "bin/java").path
        // A small heap: with the default (a quarter of the memory) a busy PC could not start it
        val other = ProcessBuilder(java, "-Xmx32m", "-XX:+UseSerialGC", "-cp", System.getProperty("java.class.path"), LockHolder::class.java.name, dataDir.path).start()
        try {
            assertEquals("locked", other.inputStream.bufferedReader().readLine())
            assertEquals(other.pid(), assertIs<InstanceLock.Result.Taken>(InstanceLock.acquire(dataDir)).pid)
        } finally {
            other.destroyForcibly().waitFor()
        }
        mine().close()
    }

    @Test
    fun theSecondStartShowsTheWindowOfTheFirst() {
        val first = mine()
        val shown = mutableListOf<Long>()
        // No window yet at the first look: the first app is still starting
        val result = takeOrShowOther(dataDir, bringToFront = { shown += it; shown.size == 2 }, pause = {})
        assertEquals(ProcessHandle.current().pid(), assertIs<InstanceLock.Result.Taken>(result).pid)
        assertEquals(2, shown.size)
        first.close()
    }

    @Test
    fun theSecondStartTakesOverFromAnAppThatIsJustClosing() {
        val first = mine()
        val result = takeOrShowOther(dataDir, bringToFront = { false }, pause = first::close)
        assertNotNull(assertIs<InstanceLock.Result.Mine>(result).lock).close()
    }

    @Test
    fun withoutAWindowToShowTheUserIsTold() {
        val first = mine()
        assertNull(assertIs<InstanceLock.Result.Taken>(takeOrShowOther(dataDir, bringToFront = { false }, pause = {})).pid)
        first.close()
    }
}

/** Main class of the other process in [InstanceLockTest]. */
object LockHolder {
    private var result: InstanceLock.Result? = null

    @JvmStatic
    fun main(args: Array<String>) {
        result = InstanceLock.acquire(File(args.single()))
        println(if (result is InstanceLock.Result.Mine) "locked" else "taken")
        Thread.sleep(60_000)
    }
}
