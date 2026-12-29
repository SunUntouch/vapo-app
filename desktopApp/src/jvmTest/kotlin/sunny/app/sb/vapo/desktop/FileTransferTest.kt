package sunny.app.sb.vapo.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.Backup
import sunny.app.sb.vapo.app.ImportOffer
import sunny.app.sb.vapo.app.readImport
import sunny.app.sb.vapo.settings.AppSettings

/** The file parts of the desktop import/export (inbox/vapo-app#115). */
class FileTransferTest {

    private val dir: File = Files.createTempDirectory("vapo-transfer").toFile().apply { deleteOnExit() }

    @Test
    fun appendsJsonOnlyWhenMissing() {
        assertEquals("backup.json", FileTransfer.withJsonSuffix(File(dir, "backup")).name)
        assertEquals("a.vapo.json", FileTransfer.withJsonSuffix(File(dir, "a.vapo.json")).name)
        assertEquals("B.JSON", FileTransfer.withJsonSuffix(File(dir, "B.JSON")).name)
        assertEquals(dir, FileTransfer.withJsonSuffix(File(dir, "x")).parentFile)
    }

    @Test
    fun aMissingFileSaysSo() {
        val offer = readImport(FileTransfer.source(File(dir, "gone.json")))
        assertEquals(ImportOffer.Refused(AppMessage.ReadFailed), offer)
    }

    @Test
    fun backupSurvivesTheFileWay() = runBlocking {
        // What the phone writes must come back as a backup, umlauts included (UTF-8 both ways)
        val backup = Backup.create(1_766_000_000_000, AppSettings(), emptyList(), sessions = null)
        val file = FileTransfer.withJsonSuffix(File(dir, "vapo-backup-äöü"))
        file.writeText(backup.encode(), Charsets.UTF_8)
        assertEquals(ImportOffer.Restore(backup), readImport(FileTransfer.source(file)))
    }
}
