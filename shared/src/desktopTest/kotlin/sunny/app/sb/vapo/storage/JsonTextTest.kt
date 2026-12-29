package sunny.app.sb.vapo.storage

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import sunny.app.sb.vapo.app.Backup
import sunny.app.sb.vapo.app.FullData
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session

/** Large texts are written piece by piece (inbox/vapo-app#151); what is written stays the same. */
class JsonTextTest {
    private fun bytesOf(text: JsonText<*>): ByteArray = ByteArrayOutputStream().also { text.writeTo(it) }.toByteArray()

    /** [count] sessions of an hour each. */
    private fun history(count: Int): Backup {
        val curves = List(count) { n -> Session("s$n", "A", "Volcano", DeviceModel.VolcanoHybrid, n * 1_000L, n * 1_000L + 1, List(1_800) { Sample(it * 2, 150.5, 185.0) }) }
        return Backup(createdAt = 1, sessions = curves.map { it.summary() }, curves = curves)
    }

    @Test
    fun theWrittenFileIsTheSameAsTheTextInMemory() {
        val backup = Backup(
            createdAt = 1, settings = FullData.settings, workflows = FullData.workflows, sessions = FullData.summaries,
            curves = FullData.curves, usage = FullData.usage,
        )
        val withNote = backup.copy(sessions = backup.sessions.map { it.copy(note = "Zitrone \uD83C\uDF4B, \"süß\"\n\u0001 \uD800") })
        for (it in listOf(backup, withNote, Backup()))
            assertEquals(it.encode().encodeToByteArray().decodeToString(), bytesOf(it.text).decodeToString())
        assertEquals(withNote.sessions.size, Backup.parse(bytesOf(withNote.text).decodeToString())?.sessions?.size)
    }

    @Test
    fun theHashTellsTextsApartAndStaysTheSame() {
        val text = JsonText(Json, String.serializer(), "äb")
        assertEquals("\"äb\"".encodeToByteArray().fold(0) { hash, byte -> 31 * hash + byte }, text.contentHash())
        assertEquals(history(2).text.contentHash(), history(2).text.contentHash())
        assertTrue(history(2).text.contentHash() != history(2).copy(createdAt = 2).text.contentHash())
    }

    @Test
    fun aLargeBackupIsNeverInMemoryAsOneText() {
        var largest = 0
        var all = 0L
        history(100).text.writeTo(object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(b: ByteArray, off: Int, len: Int) {
                largest = maxOf(largest, b.size)
                all += len
            }
        })
        assertTrue(all > 5_000_000, "$all bytes")
        assertTrue(largest <= 64 * 1024, "a piece of $largest bytes")
    }

    @Test
    fun theDataFolderKeepsTheOldFileWhenATextCannotBeMadeToTheEnd() = runBlocking {
        val dir = Files.createTempDirectory("vapo-json").toFile()
        try {
            val store = FileTextStore(dir)
            store.write("a.json", history(3).text)
            assertEquals(history(3).encode(), store.read("a.json"))
            assertEquals(history(3).encode().take(20), store.open("a.json")?.start(20))
            val halfway = object : AbstractList<String>() {
                override val size = 200_000
                override fun get(index: Int): String = if (index < 100_000) "0123456789" else throw OutOfMemoryError("stands for a full memory")
            }
            assertFailsWith<OutOfMemoryError> { store.write("a.json", JsonText(Json, ListSerializer(String.serializer()), halfway)) }
            assertEquals(history(3).encode(), store.read("a.json"))
            assertEquals(listOf("a.json"), store.list().toList())
        } finally {
            dir.deleteRecursively()
        }
    }
}
