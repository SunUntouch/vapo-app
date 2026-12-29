package sunny.app.sb.vapo.desktop

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.OverlappingFileLockException

/**
 * Only one app per data folder (inbox/vapo-app#137, F5): two of them would overwrite each other's data, because each
 * writes complete files from its own memory.
 *
 * It is a lock of the operating system on `<data folder>.lock` beside the data folder, not the mere existence of the
 * file: when the app crashes or is killed, the system frees it, so a file left behind never blocks a start. The app
 * writes its process id into the file, for the second start to find the window.
 */
class InstanceLock private constructor(private val file: RandomAccessFile) : AutoCloseable {

    /** Frees the lock; the end of the process does the same. */
    override fun close() = file.close()

    /** Outcome of [acquire]. */
    sealed interface Result {
        /** This is the only app; keep [lock] until the end. Null = the lock does not work here, better start without it. */
        class Mine(val lock: InstanceLock?) : Result

        /** Another app holds it; [pid] is its process id if it could be read. */
        class Taken(val pid: Long?) : Result
    }

    companion object {
        /** Far behind the content: Windows keeps other processes from reading a locked range. */
        private const val LOCK_POSITION = 1L shl 40
        private const val MAX_PID_BYTES = 20

        fun fileFor(dataDir: File): File = dataDir.absoluteFile.let { File(it.parentFile ?: it, it.name + ".lock") }

        /** Tries once to take the lock for [dataDir]. */
        fun acquire(dataDir: File, pid: Long = ProcessHandle.current().pid()): Result {
            val path = fileFor(dataDir)
            val file = try {
                path.parentFile.mkdirs()
                RandomAccessFile(path, "rw")
            } catch (e: IOException) {
                systemLog.failure("Start", "No instance lock", e)
                return Result.Mine(null)
            }
            return try {
                if (file.channel.tryLock(LOCK_POSITION, 1, false) == null)
                    taken(file)
                else {
                    file.setLength(0)
                    file.channel.write(ByteBuffer.wrap(pid.toString().toByteArray()), 0)
                    Result.Mine(InstanceLock(file))
                }
            } catch (_: OverlappingFileLockException) {
                // Held within this very process (tests)
                taken(file)
            } catch (e: IOException) {
                // A file system without locks (some network drives)
                systemLog.failure("Start", "No instance lock", e)
                file.close()
                Result.Mine(null)
            }
        }

        private fun taken(file: RandomAccessFile): Result.Taken = file.use {
            val buffer = ByteBuffer.allocate(MAX_PID_BYTES)
            val length = runCatching { it.channel.read(buffer, 0) }.getOrDefault(0)
            Result.Taken(String(buffer.array(), 0, length.coerceAtLeast(0)).trim().toLongOrNull())
        }
    }
}

/**
 * Takes the lock for [dataDir], or shows the window of the app that has it. While neither works the first app is
 * just starting or closing, so this tries again for a moment.
 *
 * @param bringToFront shows the window of the process with this id; false = it has none (yet)
 * @param pause waits between two attempts
 * @return the outcome; `Taken` with a null pid = no window could be shown, tell the user
 */
fun takeOrShowOther(
    dataDir: File,
    bringToFront: (Long) -> Boolean,
    attempts: Int = 20,
    pause: () -> Unit = { Thread.sleep(250) },
): InstanceLock.Result {
    repeat(attempts) {
        when (val result = InstanceLock.acquire(dataDir)) {
            is InstanceLock.Result.Mine -> return result
            is InstanceLock.Result.Taken -> if (result.pid != null && bringToFront(result.pid)) return result
        }
        pause()
    }
    return InstanceLock.Result.Taken(null)
}
