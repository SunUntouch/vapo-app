package sunny.app.sb.vapo.testing

import kotlinx.coroutines.delay
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.storage.TextStore

/** A disk with faults: slow reads, reads and writes that fail; [log] lists every write and delete that worked. */
class FaultyTextStore(initial: Map<String, String> = emptyMap()) : TextStore {
    private val disk = InMemoryTextStore(initial)

    /** What is on the disk. */
    val files: Map<String, String> get() = disk.files

    var readDelayMs = 0L

    /** How many of the next reads fail. */
    var failingReads = 0

    /** Names of the files that cannot be read right now, however often it is tried. */
    var unreadable: (String) -> Boolean = { false }

    /** Names of the files that cannot be written or deleted right now. */
    var failingWrites: (String) -> Boolean = { false }

    /** Every write and delete that was tried. */
    var attempts = 0

    val log = mutableListOf<String>()

    override suspend fun read(name: String): String? {
        delay(readDelayMs)
        if (unreadable(name) || failingReads > 0) {
            failingReads = (failingReads - 1).coerceAtLeast(0)
            throw DiskFault("$name is in use by another process")
        }
        return disk.read(name)
    }

    override suspend fun write(name: String, content: String) {
        check(name)
        disk.write(name, content)
        log += name
    }

    override suspend fun delete(name: String) {
        check(name)
        disk.delete(name)
        log += "-$name"
    }

    override suspend fun list(): Collection<String> = disk.list()

    private fun check(name: String) {
        attempts++
        if (failingWrites(name))
            throw DiskFault("No space left on device: $name")
    }

    private class DiskFault(message: String) : Exception(message)

    companion object {
        /** More failing reads than any store repeats. */
        const val ALWAYS = Int.MAX_VALUE
    }
}
