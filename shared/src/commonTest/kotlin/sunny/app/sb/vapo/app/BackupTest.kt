package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.storage.TextInMemory
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.storage.VapoJson
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowExchange
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * Full backup: round trip, recognition, what stays of the phone (widgets, safety limits) and how
 * damaged or unexpected files are read (fault injection, inbox/vapo-app#94).
 */
class BackupTest {

    private val workflow = Workflow(name = "Stairs", steps = listOf(WorkflowStep.SetTarget(180.0), WorkflowStep.Pump(20)))

    @Test
    fun roundTripKeepsEverything() {
        val backup = Backup(createdAt = 123L, settings = AppSettings(pumpBurstSec = 5), workflows = listOf(workflow))
        val back = assertNotNull(Backup.parse(backup.encode()))
        assertEquals(backup, back)
    }

    @Test
    fun aWorkflowExportIsNoBackup() {
        assertNull(Backup.parse(WorkflowExchange.toFile(listOf(workflow))))
        assertNull(Backup.parse("not json"))
    }

    @Test
    fun jsonWithoutFormatIsNoBackup() {
        assertNull(Backup.parse("{}"))
        assertNull(Backup.parse(VapoJson.encodeToString(workflow)))
        assertNull(Backup.parse("[]"))
    }

    @Test
    fun aMinimalBackupWithFormatStillReads() {
        val back = assertNotNull(Backup.parse("""{"format":"${Backup.FORMAT}","version":1}"""))
        assertEquals(Backup.FORMAT, back.format)
    }

    @Test
    fun restoreKeepsTheWidgetsOfThisPhone() {
        val backup = Backup(settings = AppSettings(pumpBurstSec = 7, widgetDevices = mapOf("1" to "old")))
        val current = AppSettings(widgetDevices = mapOf("42" to "AA:BB"), widgetHidden = mapOf("42" to setOf("w")))
        val restored = backup.restoredOver(current)
        assertEquals(7, restored.pumpBurstSec)
        assertEquals(mapOf("42" to "AA:BB"), restored.widgetDevices)
        assertEquals(mapOf("42" to setOf("w")), restored.widgetHidden)
    }

    @Test
    fun restoreKeepsTheSafetyLimitsOfThisPhone() {
        // An old or foreign backup with the protection off must not switch it off here (#94)
        val off = Backup(settings = AppSettings(pumpBurstSec = 7, safety = SafetySettings()))
        val here = SafetySettings(
            maxTargetOn = true,
            maxTargetC = mapOf("AA:BB" to 190.0),
            heatWarnOn = true,
            heatWarnMin = 20,
            heatOffAfterWarn = true,
            heatOffGraceMin = 3,
        )
        val restored = off.restoredOver(AppSettings(safety = here))
        assertEquals(here, restored.safety)
        assertEquals(7, restored.pumpBurstSec, "the rest still comes from the backup")

        // Nor may a backup with other limits replace the ones set here
        val other = Backup(settings = AppSettings(safety = SafetySettings(maxTargetOn = true, maxTargetC = mapOf("AA:BB" to 230.0))))
        assertEquals(here, other.restoredOver(AppSettings(safety = here)).safety)
        // A phone without limits stays without, even when the backup has some
        assertEquals(SafetySettings(), other.restoredOver(AppSettings()).safety)
    }

    // ------------------------------------------------------------ reading damaged files (#94)

    private val full = Backup(createdAt = 1_796_551_200_000L, settings = AppSettings(pumpBurstSec = 5), workflows = listOf(workflow))

    @Test
    fun anEmptyOrBlankFileIsNoBackup() {
        for (text in listOf("", " ", "\n", "\uFEFF")) {
            assertNull(Backup.parse(text), "\"$text\"")
            assertFalse(Backup.isNewer(text))
        }
    }

    @Test
    fun aCutOffFileIsNoBackup() {
        val text = full.encode()
        for (length in listOf(1, text.length / 3, text.length / 2, text.length - 1))
            assertNull(Backup.parse(text.take(length)), "cut after $length of ${text.length} characters")
    }

    @Test
    fun otherJsonIsNoBackup() {
        assertNull(Backup.parse("""{"format":"vapo-workflows","version":1,"workflows":[]}"""))
        assertNull(Backup.parse("""{"format":"something-else","version":1}"""))
        assertNull(Backup.parse("[]"))
        assertNull(Backup.parse("\"vapo-control-backup\""))
        assertNull(Backup.parse("null"))
        // Wrong types in known fields
        assertNull(Backup.parse("""{"format":"vapo-control-backup","version":"one"}"""))
        assertNull(Backup.parse("""{"format":"vapo-control-backup","version":1,"workflows":{}}"""))
    }

    /**
     * A JSON object without "format" is no backup (finding of #94, fixed in inbox/vapo-app#99).
     * [Backup.format] defaults to the backup marker, so without the check an empty object (or e.g.
     * a settings or history file) was offered for restoring and, once confirmed, replaced all
     * workflows and the history with nothing. A single workflow object, which
     * [WorkflowExchange.parse] accepts, was caught by this first, so sharing one opened the restore
     * dialog instead of the import.
     */
    @Test
    fun aFileWithoutTheMarkerIsNoBackup() {
        assertNull(Backup.parse("{}"))
        assertNull(Backup.parse("""{"pumpBurstSec":5,"theme":{"mode":"Dark"}}"""))
        val single = """{"name":"Stairs","steps":[{"type":"target","celsius":180.0}]}"""
        assertNotNull(WorkflowExchange.parse(single), "a single workflow is a valid import")
        assertNull(Backup.parse(single))
    }

    @Test
    fun aNewerVersionIsRefusedEvenWithUnknownContent() {
        val newer = """{"format":"vapo-control-backup","version":${Backup.VERSION + 1},"createdAt":1,"settings":{"newThing":{"x":1}},"vaults":[1,2]}"""
        assertNull(Backup.parse(newer))
        assertTrue(Backup.isNewer(newer))
        // Cut off, it is neither restorable nor reported as "newer"
        assertFalse(Backup.isNewer(newer.take(newer.length / 2)))
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val json = full.encode()
        val withExtras = "{\"futureTopLevel\":[1,2,3]," + json.removePrefix("{")
            .replaceFirst("\"settings\":{", "\"settings\":{\"futureSetting\":{\"on\":true},")
        assertEquals(full, Backup.parse(withExtras))
    }

    @Test
    fun missingFieldsTakeTheirDefaults() {
        val minimal = assertNotNull(Backup.parse("""{"format":"vapo-control-backup","version":1}"""))
        assertEquals(AppSettings(), minimal.settings)
        assertTrue(minimal.workflows.isEmpty() && minimal.sessions.isEmpty() && minimal.curves.isEmpty())
        assertEquals(0L, minimal.createdAt)
    }

    @Test
    fun anOlderFileWithoutLaterFieldsIsRead() {
        // A version 1 file of an early app: settings without safety limits, tour, automatic backup,
        // widgets and history options, which were all added later
        val old = """{"format":"vapo-control-backup","version":1,"createdAt":5,
            |"settings":{"pumpBurstSec":6,"theme":{"mode":"Dark"}},
            |"workflows":[{"name":"Stairs","steps":[{"type":"target","celsius":180.0}]}]}""".trimMargin()
        val backup = assertNotNull(Backup.parse(old))
        assertEquals(6, backup.settings.pumpBurstSec)
        assertEquals(AppSettings().safety, backup.settings.safety)
        assertEquals(AppSettings().autoBackup, backup.settings.autoBackup)
        assertEquals(1, backup.workflows.size)
        assertEquals("Stairs", backup.workflows.single().name)
    }

    // ---------------------------------------------------- restoring from an unreadable file (#94)

    private val noHardware = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
        }
        override fun connectionTo(address: String): BleConnection = error("no hardware")
    }

    @Test
    fun anUnreadableFileOffersNothingToRestore() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope)
        val text = full.encode()
        for (broken in listOf("", text.take(text.length / 2), "{\"format\":\"vapo-control-backup\",\"version\":\"x\"}")) {
            c.offerImport(broken)
            // No restore is offered, so the confirmation that replaces everything can never come
            assertNull(c.pendingBackup.value, broken)
            assertNull(c.pendingImport.value, broken)
            // A damaged backup is named as such, not as "nothing found" (inbox/vapo-app#140)
            assertEquals(if (broken.isEmpty()) AppMessage.ImportNothing else AppMessage.FileNewerOrDamaged, c.message.value, broken)
            c.clearMessage()
        }
        // A good file still works afterwards
        c.offerImport(text)
        assertEquals(full, c.pendingBackup.value)
    }

    @Test
    fun aFileThatCannotBeReadSaysSo() = runTest {
        val c = VapoController(DemoBlePlatform(noHardware, backgroundScope) { true }, backgroundScope)
        // Not readable at all (#125): its own message, nothing offered
        c.offerImportFile(object : TextSource {
            override fun start(chars: Int): String = error("no permission")
            override fun <T> decode(json: Json, serializer: DeserializationStrategy<T>): T = error("no permission")
        })
        assertEquals(AppMessage.ReadFailed, c.message.filterNotNull().first())
        assertNull(c.pendingBackup.value)
        assertNull(c.pendingImport.value)
        c.clearMessage()
        // Readable but empty: still "nothing found"
        c.offerImportFile(TextInMemory(""))
        assertEquals(AppMessage.ImportNothing, c.message.filterNotNull().first())
        assertNull(c.pendingBackup.value)
        c.clearMessage()
        // A good backup file is offered for restoring
        c.offerImportFile(TextInMemory(full.encode()))
        assertEquals(full, c.pendingBackup.filterNotNull().first())
        assertNull(c.message.value)
    }
}
