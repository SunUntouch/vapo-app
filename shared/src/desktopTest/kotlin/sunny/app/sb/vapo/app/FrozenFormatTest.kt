package sunny.app.sb.vapo.app

import java.io.File
import java.security.MessageDigest
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.serializer
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.history.CompareColors
import sunny.app.sb.vapo.history.CompareGroup
import sunny.app.sb.vapo.history.EventKind
import sunny.app.sb.vapo.history.RunFailureCode
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.i18n.TempUnitSetting
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.BadgeIcon
import sunny.app.sb.vapo.settings.BalloonProfile
import sunny.app.sb.vapo.settings.ControlTab
import sunny.app.sb.vapo.settings.HistoryStat
import sunny.app.sb.vapo.settings.MaintenanceUnit
import sunny.app.sb.vapo.settings.ScreenOnMode
import sunny.app.sb.vapo.settings.ThemeMode
import sunny.app.sb.vapo.settings.WidgetListMode
import sunny.app.sb.vapo.settings.WidgetSpacing
import sunny.app.sb.vapo.settings.WidgetStyle
import sunny.app.sb.vapo.settings.WorkflowListView
import sunny.app.sb.vapo.settings.WorkflowSort
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.storage.StoredData
import sunny.app.sb.vapo.storage.TextInMemory
import sunny.app.sb.vapo.storage.VapoJson
import sunny.app.sb.vapo.testing.TestDevice
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowExchange
import sunny.app.sb.vapo.workflow.WorkflowLock

/**
 * The files the app 1.0.0 stored and handed out can still be read (inbox/vapo-app#173): `resources/formats/1.0.0`, written by
 * the code of that version, see the README there. What they hold is in [Release100].
 *
 * Every file is checked in two ways. The values that were read are the ones written down, and reading and writing the file
 * loses nothing ([assertKept]): a renamed or removed field shows up there with its name, a new one is allowed.
 */
class FrozenFormatTest {
    private val timeZone = TimeZone.getDefault()

    /** The days in the files are those of UTC. */
    @BeforeTest
    fun useTheTimeZoneOfTheFiles() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    @AfterTest
    fun resetTimeZone() = TimeZone.setDefault(timeZone)

    private val root = File(assertNotNull(javaClass.getResource("/formats/1.0.0")).toURI())

    private fun text(name: String) = File(root, name).readText()

    /** An installation that finds the files of [folder]. */
    private suspend fun TestScope.deviceWith(folder: String, vararg more: Pair<String, String>): Pair<TestDevice, InMemoryTextStore> {
        val files = InMemoryTextStore(File(root, folder).listFiles().orEmpty().associate { it.name to it.readText() } + more)
        return TestDevice(files, backgroundScope).start() to files
    }

    /**
     * Whoever changes a file to get this test green has changed what the app 1.0.0 wrote, and no longer tests anything. A new
     * format gets a folder of its own.
     */
    @Test
    fun theFilesAreStillTheOnesOfTheRelease() {
        val found = root.walk().filter { it.isFile && it.name != "Generator.kt.txt" }.associate { file ->
            val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            file.relativeTo(root).invariantSeparatorsPath to hash.take(16)
        }
        assertEquals(CHECKSUMS.toSortedMap().toString(), found.toSortedMap().toString())
    }

    @Test
    fun settings() = runTest {
        val (device, files) = deviceWith("data")
        val read = device.settings.settings.value
        assertKept("data/settings.json", encoded(read))
        assertReadCompletely("settings.json", files)
        assertEquals(Release100.settings, read)
        assertTrue(read.tutorial.unfinished, "the step of the guided tour is known")
    }

    /** Said once more on their own and as the numbers in force: they are what protects the user. */
    @Test
    fun theSafetyLimitsStayInForce() = runTest {
        val fromSettings = deviceWith("data").first.settings.settings.value.safety
        val fromBackup = backup(PHONE_BACKUP).settings.safety
        for (safety in listOf(fromSettings, fromBackup))
        {
            assertTrue(safety.maxTargetOn)
            assertEquals(190.5, safety.maxTargetFor("AA:BB:CC:00:00:01", DeviceModel.VolcanoHybrid))
            assertEquals(185.0, safety.maxTargetFor("AA:BB:CC:00:00:02", DeviceModel.Venty))
            assertEquals(210.0, safety.maxTargetFor("AA:BB:CC:00:00:09", DeviceModel.VolcanoHybrid), "no limit of its own")
            assertEquals(200.0, safety.maxTargetFor("AA:BB:CC:00:00:09", DeviceModel.Venty), "no limit of its own")
            assertTrue(safety.heatWarnOn)
            assertEquals(25, safety.heatWarnMin)
            assertTrue(safety.heatOffAfterWarn)
            assertEquals(3, safety.heatOffGraceMin)
        }
    }

    @Test
    fun workflows() = runTest {
        val (device, files) = deviceWith("data")
        // Changes nothing, but stores the document again; without the old file only what is written now is compared
        files.files.remove("workflows.json")
        device.workflows.syncBalloon(BalloonProfile("none", "none"))
        device.flush()
        assertKept("data/workflows.json", files.files.getValue("workflows.json"))
        assertReadCompletely("workflows.json", files)
        assertEach(Release100.workflows, device.workflows.workflows.value)
        assertEquals(Release100.deletedWorkflows, device.workflows.deleted.value)
        assertEquals(listOf("w-newer"), device.workflows.workflows.value.filter { it.hasUnknownStep }.map { it.id })
    }

    @Test
    fun historyWithCurves() = runTest {
        val (device, files) = deviceWith("data")
        // The session that 1.0.0 could not read is there now, which also stores the document again
        device.sessions.summaries.first { it.last().id == "s-unread" }
        device.flush()
        assertNotEquals(text("data/sessions.json"), files.files.getValue("sessions.json"), "not the old file compared with itself")
        assertKept("data/sessions.json", files.files.getValue("sessions.json"), except = setOf("unread[0]"))
        assertReadCompletely("sessions.json", files)
        assertEach(Release100.summaries + Release100.unreadCurve.summary(), device.sessions.summaries.value)
        assertEquals(Release100.deletedSessions, device.sessions.deleted.value)
        for (curve in listOf(Release100.volcanoCurve, Release100.ventyCurve, Release100.unreadCurve))
        {
            val read = assertNotNull(device.sessions.get(curve.id))
            assertKept("data/session-${curve.id}.json", VapoJson.encodeToString(Session.serializer(), read))
            assertEach(curve.events, read.events)
            assertEquals(curve, read)
        }
    }

    @Test
    fun usageAndNoticesAboutDamagedFiles() = runTest {
        val (device, files) = deviceWith("data")
        assertKept("data/usage.json", device.usage.export())
        assertReadCompletely("usage.json", files)
        assertEquals(Release100.usage, device.usage.stats.value)
        assertEquals(setOf(StoredData.Settings, StoredData.Workflows, StoredData.Usage), device.damaged.pending.value)
        assertEquals(setOf(StoredData.Workflows), device.damaged.partlyRead.value)
        assertEquals(setOf(StoredData.History), device.damaged.rebuilt.value)
    }

    @Test
    fun backupOfThePhone() {
        val read = backup(PHONE_BACKUP)
        assertEquals(1_895_140_800_000, read.createdAt)
        assertEquals("phone", read.source)
        assertEquals(1_894_039_200_002, read.syncSince)
        // The automatic backup belongs to the device, a backup never has it
        assertEquals(Release100.settings.copy(autoBackup = AutoBackupSettings()), read.settings)
        assertEach(Release100.workflows, read.workflows)
        assertEach(Release100.summaries, read.sessions)
        assertEach(listOf(Release100.ventyCurve, Release100.volcanoCurve), read.curves)
        assertEquals(Release100.deletedSessions, read.deletedSessions)
        assertEquals(Release100.deletedWorkflows, read.deletedWorkflows)
        assertEquals(Release100.usage, read.usage)
    }

    @Test
    fun backupOfThePc() {
        val read = backup("vapo-desktop-backup-2030-01-20.json")
        assertEquals("desktop", read.source)
        assertEquals(1_894_039_200_070, read.syncSince)
        assertEquals(listOf(BalloonProfile("b-pc", "PC", listOf(20_000), stopPercent = 95)), read.settings.balloons)
        assertEquals(SafetySettings(), read.settings.safety)
        assertEquals(listOf(Release100.workflows[1]), read.workflows)
        assertEquals(emptyList(), read.sessions)
        assertEquals(null, read.usage)
    }

    @Test
    fun sharedWorkflows() {
        for ((name, sent) in listOf("shared.vapo.json" to Release100.workflows.take(2), "shared-qr-code.txt" to listOf(Release100.fullWorkflow)))
        {
            val read = assertIs<ImportOffer.Workflows>(readImport(TextInMemory(text(name))), name)
            assertEquals(null, read.message, name)
            // Every import gets an id of its own
            val again = read.workflows.mapIndexed { i, workflow -> workflow.copy(id = sent[i].id) }
            assertKept(name, if (name.endsWith(".txt")) WorkflowExchange.toCompact(again) else WorkflowExchange.toFile(again))
            assertEach(sent.map { Workflow(id = it.id, name = it.name, model = it.model, steps = it.steps, heaterOffAtEnd = it.heaterOffAtEnd) }, again)
        }
    }

    /**
     * 1.0.0 was ended while it restored a backup, and the update comes before the next start: the history of the backup is
     * brought in, and what the user changed in the parts that were done already stays.
     */
    @Test
    fun aRestoreCutOffGoesOn() = runTest {
        val (device, files) = deviceWith("restore")
        device.work.restoring.first { !it }
        assertEquals(BackupWorkState.Idle, device.work.state.value)
        assertEach(Release100.summaries, device.sessions.summaries.value)
        assertEquals(Release100.volcanoCurve, device.sessions.get("s-volcano"))
        assertEquals(8, device.settings.settings.value.pumpBurstSec, "changed after the settings had been restored")
        assertEquals(1, device.workflows.get("w-lock")?.runCount, "started after the workflows had been restored")
        assertEquals(Release100.workflows.map { it.id }, device.workflows.workflows.value.map { it.id })
        assertEquals(emptyList(), files.files.keys.filter { it.startsWith("restore") })
    }

    /** With nothing noted as done, all of it comes from the note about the restore. */
    @Test
    fun aRestoreCutOffAtItsBeginStartsAgain() = runTest {
        val (device, _) = deviceWith("restore", "restore-progress.json" to "{}")
        device.work.restoring.first { !it }
        assertEquals(BackupWorkState.Idle, device.work.state.value)
        // These settings always stay those of the device, see Backup.restoredOver
        val expected = Release100.settings.copy(
            safety = SafetySettings(), autoBackup = AutoBackupSettings(), widgetDevices = emptyMap(), widgetHidden = emptyMap(),
            tutorial = TutorialSettings(offerPending = true),
        )
        assertEquals(expected, device.settings.settings.value)
        assertEach(Release100.workflows, device.workflows.workflows.value)
        assertEach(Release100.summaries, device.sessions.summaries.value)
        assertEquals(Release100.usage, device.usage.stats.value)
    }

    @Test
    fun aRestoreThatFailedAtThreeStartsIsGivenUp() = runTest {
        val third = deviceWith("restore", "restore-progress.json" to text("restore-given-up/restore-progress.json")).first
        assertEquals(BackupWorkState.GaveUp, third.work.state.value)
        val told = deviceWith("data", "restore-gave-up.json" to text("restore-given-up/restore-gave-up.json")).first
        assertEquals(BackupWorkState.GaveUp, told.work.state.value)
    }

    /** The files hold only some of the names. All of these can stand in the files of a user; more may come, none may go. */
    @Test
    fun everyNameOf100IsStillKnown() {
        names<ThemeMode>("System Light Dark")
        names<AppLanguage>("System German English")
        names<TempUnitSetting>("Celsius Fahrenheit Device")
        names<ScreenOnMode>("Off Connected Active")
        names<HistoryStat>("Duration Heating Pump Average Max MaxTarget Workflows")
        names<CompareColors>("Distinct Single Grouped")
        names<CompareGroup>("Day Week Month")
        names<BadgeIcon>(
            "Auto Desktop Portable Letters Hemp Peace Flame Leaf Cloud Balloon Drop Star Moon Sun Heart Bolt Mountain Snowflake Music Diamond Clover",
        )
        names<SkipReason>("TooNew Unreadable TooLarge WrongClock")
        names<WorkflowSort>("Custom Name Device Duration Recent Usage")
        names<WorkflowListView>("Cards Compact Grouped")
        names<WidgetStyle>("App MaterialYou Custom")
        names<WidgetListMode>("List Grid Compact")
        names<WidgetSpacing>("Compact Normal Airy")
        names<ControlTab>("Balloon Hose Workflows")
        names<MaintenanceUnit>("HeatingHours Days Sessions")
        names<DeviceModel>("VolcanoHybrid Venty Unknown")
        names<HeatMode>("Off Normal Boost SuperBoost")
        names<WorkflowLock>("None Delete Full")
        names<StoredData>("History Settings Workflows Usage")
        names<BackupTask>("Create Merge Replace")
        names<RunFailureCode>(
            "Disconnected HeatTimeout UnknownStep AboveLimit SafetyOff HeaterStaysOff TooManySteps HoseIdle HeaterOffInWait HeaterSwitchedOff",
        )
        names<EventKind>(
            "RunStart RunFinished RunCancelled RunFailed StepStart TargetSent TargetConfirmed TargetMismatch TargetRetry TargetGaveUp " +
                "TargetOverridden TargetStillSet TargetReverted Pause Resume TapContinue TickGap ManualTarget ManualHeater ManualPump " +
                "DeviceTarget DeviceHeater DevicePump BleWrite Connected Disconnected Error",
        )
    }

    private inline fun <reified E : Enum<E>> names(stored: String) {
        val serializer: KSerializer<E> = serializer()
        for (name in stored.split(" "))
        {
            // Strictly: the tolerant reading would replace a name that is gone by another value
            val value = runCatching { VapoJson.decodeFromString(serializer, "\"$name\"") }.getOrNull()
            assertEquals(name, value?.name, "${E::class.simpleName} $name")
        }
    }

    private fun backup(name: String): Backup {
        val read = assertNotNull(Backup.parse(text(name)), name)
        assertKept(name, read.encode())
        assertFalse(read.incomplete, "$name was read only in part")
        return read
    }

    /** The file [name] was not set aside as damaged or as from another version. */
    private fun assertReadCompletely(name: String, files: InMemoryTextStore) =
        assertFalse("$name.damaged" in files.files, "$name could not be read completely")

    private fun encoded(settings: AppSettings) = VapoJson.encodeToString(AppSettings.serializer(), settings)

    /** Like comparing the lists, but says which entry is different. */
    private fun <T> assertEach(expected: List<T>, actual: List<T>) {
        expected.zip(actual).forEach { (a, b) -> assertEquals(a, b) }
        assertEquals(expected.size, actual.size)
    }

    /**
     * Everything in the file [name] is also in [written], the same data stored again by the current code: what is missing there
     * was dropped in silence when it was read, or has another name now. What is only in [written] is new, and fine.
     *
     * @param except places that are meant to be different, each one for a reason given there
     */
    private fun assertKept(name: String, written: String, except: Set<String> = emptySet()) {
        val lost = mutableListOf<String>()
        fun compare(path: String, old: JsonElement, new: JsonElement?) {
            when {
                path in except -> Unit
                new == null -> lost += "$path is gone (was $old)"
                old is JsonObject && new is JsonObject -> old.forEach { (key, value) -> compare(if (path.isEmpty()) key else "$path.$key", value, new[key]) }
                old is JsonArray && new is JsonArray -> old.forEachIndexed { i, value -> compare("$path[$i]", value, new.getOrNull(i)) }
                old is JsonPrimitive && new is JsonPrimitive && old.isString == new.isString &&
                    (old.content == new.content || !old.isString && old.doubleOrNull != null && old.doubleOrNull == new.doubleOrNull) -> Unit
                else -> lost += "$path was $old, is $new"
            }
        }
        compare("", VapoJson.parseToJsonElement(text(name)), VapoJson.parseToJsonElement(written))
        assertEquals("", lost.joinToString("\n"), "values of $name of the app 1.0.0 that got lost")
    }

    private companion object {
        const val PHONE_BACKUP = "vapo-backup-2030-01-20.json"

        /** The first 16 digits of the SHA-256 of each file. */
        val CHECKSUMS = mapOf(
            "data/damaged-files.json" to "c3426e39234e09b0",
            "data/partly-read-files.json" to "cd95a4fe4cf5968e",
            "data/rebuilt-files.json" to "6a9b3edab1af19a5",
            "data/session-s-unread.json" to "34469537715817e0",
            "data/session-s-venty.json" to "f13d808735a3065e",
            "data/session-s-volcano.json" to "090b33ccbd3e99a3",
            "data/sessions.json" to "46590c2c64830310",
            "data/settings.json" to "674506e256cc7b7f",
            "data/usage.json" to "04e7332c30c49ea6",
            "data/workflows.json" to "3732c3b54efe28df",
            "restore-given-up/restore-gave-up.json" to "44136fa355b3678a",
            "restore-given-up/restore-progress.json" to "52631a63c7dcc9cd",
            "restore/restore-progress.json" to "c188723ea80a955e",
            "restore/restore.json" to "fccb522aa4aeb69d",
            "restore/session-s-venty.json" to "f13d808735a3065e",
            "restore/session-s-volcano.json" to "090b33ccbd3e99a3",
            "restore/sessions.json" to "9a44c4e77b67e3dc",
            "restore/settings.json" to "18680361085864c2",
            "restore/usage.json" to "04e7332c30c49ea6",
            "restore/workflows.json" to "bfdf61f5757cd93a",
            "shared-qr-code.txt" to "e9d130560c657808",
            "shared.vapo.json" to "1751234742ab884e",
            "vapo-backup-2030-01-20.json" to "7fedb94b6976fc95",
            "vapo-desktop-backup-2030-01-20.json" to "dc6761a85cf2805a",
        )
    }
}
