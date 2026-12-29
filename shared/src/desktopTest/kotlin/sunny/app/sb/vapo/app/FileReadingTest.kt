package sunny.app.sb.vapo.app

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.storage.StreamSource

/** Opened files, read from their stream (inbox/vapo-app#140): large ones, damaged ones and ones without enough memory. */
class FileReadingTest {

    /** With names in two, three and four byte characters, so some lie across the borders of the read blocks. */
    private fun session(n: Int) = Session(
        id = "s$n", address = "AA:BB", label = "Küche € 🎈", model = DeviceModel.VolcanoHybrid,
        startedAt = n * 10_000_000L, endedAt = n * 10_000_000L + 7_200_000L,
        samples = List(3_600) { Sample(it * 2, 170.0 + it % 20, 185.0, heater = true, pump = it % 40 == 0) },
    )

    /** More than the 32 MB at which reading stopped without a word. */
    private val large = List(150, ::session).let { curves -> Backup(createdAt = 5, sessions = curves.map { it.summary() }, curves = curves) }

    private fun source(bytes: ByteArray, free: Long = Long.MAX_VALUE) =
        StreamSource(size = { bytes.size.toLong() }, freeMemory = { free }) { ByteArrayInputStream(bytes) }

    @Test
    fun aBackupOfAnySizeIsReadAgain() {
        val bytes = large.encode().encodeToByteArray()
        assertTrue(bytes.size > 32_000_000, "${bytes.size}")
        assertEquals(large, assertIs<ImportOffer.Restore>(readImport(source(bytes))).backup)

        // Cut off, or with the rest of a longer file behind it
        for (broken in listOf(bytes.copyOf(32_000_000), bytes + "]}".encodeToByteArray()))
            assertEquals(ImportOffer.Refused(AppMessage.FileNewerOrDamaged), readImport(source(broken)))
    }

    @Test
    fun aFileThatDoesNotFitIntoTheMemorySaysSo() {
        val bytes = Backup(createdAt = 5).encode().encodeToByteArray()
        val tooLarge = ImportOffer.Refused(AppMessage.FileTooLarge)
        assertEquals(tooLarge, readImport(source(bytes, free = bytes.size.toLong())))
        assertIs<ImportOffer.Restore>(readImport(source(bytes, free = bytes.size * 2L)))
        // The provider does not say the size, and the memory runs out while reading
        val full = object : InputStream() {
            override fun read(): Int = throw OutOfMemoryError("test")
        }
        assertEquals(tooLarge, readImport(StreamSource(size = { null }) { full }))
    }

    @Test
    fun aConnectionThatBreaksIsNoDamagedFile() {
        val bytes = Backup(createdAt = 5).encode().encodeToByteArray()
        val breaking = object : InputStream() {
            private var at = 0
            override fun read(): Int = if (at < 100) bytes[at++].toInt() else throw IOException("connection lost")
        }
        assertEquals(ImportOffer.Refused(AppMessage.ReadFailed), readImport(StreamSource(size = { null }) { breaking }))
    }
}
