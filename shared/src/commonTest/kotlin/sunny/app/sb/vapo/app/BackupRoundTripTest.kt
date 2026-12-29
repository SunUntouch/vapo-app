package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.descriptors.elementNames
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.withoutBalloon
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.storage.StoredData
import sunny.app.sb.vapo.storage.Tombstone
import sunny.app.sb.vapo.testing.TestDevice
import sunny.app.sb.vapo.workflow.Workflow

/**
 * Moving to a new installation (inbox/vapo-app#139): every kind of stored data goes into a backup file and comes back on
 * a fresh device. A field added to the app later makes [theTestDataSetsEveryField] fail until it is in [FullData], and then
 * [replaceBringsEverythingToANewInstallation] checks whether it is carried over.
 */
class BackupRoundTripTest {

    /** The settings that stay those of the device; each one is a decision, see [Backup.restoredOver]. */
    private val keptByTheDevice = mapOf(
        "safety" to "a backup never changes the safety limits (user decision 17.12.2026)",
        "autoBackup" to "the folder permission belongs to the device, the sync goes with it",
        "widgetDevices" to "widget ids of one phone",
        "widgetHidden" to "widget ids of one phone",
        "tutorial" to "state of the guided tour",
    )

    /** Values the target device has of its own in those fields. */
    private val here = AppSettings(
        safety = SafetySettings(heatWarnOn = true, heatWarnMin = 45),
        autoBackup = AutoBackupSettings(folderUri = "content://new/tree/y", keep = 3),
        widgetDevices = mapOf("99" to "own"),
        widgetHidden = mapOf("99" to setOf("own")),
        deletedBalloons = listOf(Tombstone("own", 5)),
    )

    /** What else a backup file holds besides the data that [replaceBringsEverythingToANewInstallation] compares. */
    private val notRestored = mapOf(
        "format" to "marks the file",
        "version" to "marks the file",
        "createdAt" to "shown in the restore dialog",
        "source" to "tells phone and PC apart for the sync",
        "syncSince" to "for the sync",
        "deletedSessions" to "for the sync, see [whatWasDeletedBeforeTheMoveStaysDeleted]",
        "deletedWorkflows" to "for the sync, see [whatWasDeletedBeforeTheMoveStaysDeleted]",
    )

    /** A backup made by the app from a device that holds [FullData]; [Backup.create] has to know every field for that. */
    private suspend fun TestScope.fullBackup(): Backup {
        val device = TestDevice(InMemoryTextStore(), backgroundScope).start()
        device.workflows.replaceAll(FullData.workflows + Workflow("w-gone", "Gone"))
        device.workflows.delete("w-gone")
        device.sessions.replaceAll(FullData.summaries + FullData.summaries.last().copy(id = "s-gone"), FullData.curves)
        device.sessions.delete("s-gone")
        return Backup.create(
            TestDevice.NOW, FullData.settings, device.workflows.workflows.value, device.sessions, device.workflows.deleted.value,
            BackupSource.Desktop, FullData.usage,
        )
    }

    /**
     * Fails for a field added to anything that is stored: set it in [FullData] to something else than its default, then
     * [replaceBringsEverythingToANewInstallation] tells whether it is carried over.
     */
    @Test
    fun theTestDataSetsEveryField() = runTest {
        // The settings of the automatic backup are taken out by Backup.create
        val backup = fullBackup().copy(settings = FullData.settings)
        assertEquals(setOf("Backup.version"), FullData.unset(backup), "fields without a value of their own in FullData")
    }

    /** A new field of the file is either compared below or named in [notRestored]. */
    @Test
    fun everyFieldOfABackupIsAccountedFor() {
        val compared = setOf("settings", "workflows", "sessions", "curves", "usage")
        assertEquals(compared + notRestored.keys, Backup.serializer().descriptor.elementNames.toSet())
        // Each kind of stored file has its own entry; a new one has to go into the backup as well, or be named here as left out
        assertEquals("History, Settings, Workflows, Usage", StoredData.entries.joinToString())
    }

    @Test
    fun replaceBringsEverythingToANewInstallation() = runTest {
        val old = TestDevice(InMemoryTextStore(), backgroundScope).start()
        old.settings.updateUncounted { FullData.settings }
        old.workflows.replaceAll(FullData.workflows)
        old.sessions.replaceAll(FullData.summaries, FullData.curves)
        old.usage.restore(FullData.usage)
        old.work.create()
        assertEquals(BackupWorkState.Idle, old.result())
        val file = assertNotNull(old.work.export.value).text.asString()

        val files = InMemoryTextStore()
        val fresh = TestDevice(files, backgroundScope).start()
        fresh.settings.updateUncounted {
            it.copy(
                safety = here.safety, autoBackup = here.autoBackup, widgetDevices = here.widgetDevices,
                widgetHidden = here.widgetHidden, deletedBalloons = here.deletedBalloons,
            )
        }
        val own = fresh.settings.settings.value
        fresh.work.replace(assertNotNull(Backup.parse(file)))
        fresh.result()

        // Not what the app shows, but what it finds after a restart
        val restarted = TestDevice(InMemoryTextStore(files.files.toMap()), backgroundScope).start()
        // The markers of the balloons deleted on either installation count
        val withBothMarkers = FullData.settings.copy(deletedBalloons = here.deletedBalloons + FullData.settings.deletedBalloons)
        val expected = FullData.json(AppSettings.serializer(), withBothMarkers)
        val kept = FullData.json(AppSettings.serializer(), own)
        val actual = FullData.json(AppSettings.serializer(), restarted.settings.settings.value)
        for ((name, value) in actual)
            assertEquals(if (name in keptByTheDevice) kept[name] else expected[name], value, "setting \"$name\"")
        assertTrue(expected.keys.containsAll(keptByTheDevice.keys))

        assertEquals(FullData.workflows, restarted.workflows.workflows.value)
        assertEquals(FullData.summaries, restarted.sessions.summaries.value)
        for (curve in FullData.curves)
            assertEquals(curve, restarted.sessions.get(curve.id))
        assertEquals(FullData.usage, restarted.usage.stats.value)
        assertEquals(emptySet(), files.files.keys.filter { it.startsWith("restore") }.toSet(), "nothing of the restore itself stays")
    }

    /**
     * The other device still has what was deleted before the move, because it has not seen the deletion yet (a deleted balloon
     * even stays there). Without the markers of the backup the first sync would bring all of it back.
     */
    @Test
    fun whatWasDeletedBeforeTheMoveStaysDeleted() = runTest {
        val old = TestDevice(InMemoryTextStore(), backgroundScope).start()
        old.settings.updateUncounted { it.copy(balloons = FullData.settings.balloons) }
        old.workflows.replaceAll(FullData.workflows)
        old.sessions.replaceAll(FullData.summaries, FullData.curves)
        val other = old.content()
        old.settings.updateUncounted { it.withoutBalloon(FullData.settings.balloons.single().id, TestDevice.NOW) }
        for (workflow in FullData.workflows)
            old.workflows.delete(workflow.id)
        for (session in FullData.summaries)
            old.sessions.delete(session.id)
        old.work.create()
        assertEquals(BackupWorkState.Idle, old.result())
        val file = assertNotNull(old.work.export.value).text.asString()

        val fresh = TestDevice(InMemoryTextStore(), backgroundScope).start()
        fresh.work.replace(assertNotNull(Backup.parse(file)))
        assertIs<BackupWorkState.Restored>(fresh.result())
        other.syncInto(fresh.settings, fresh.workflows, fresh.sessions)
        assertEquals(emptyList(), fresh.settings.settings.value.balloons)
        assertEquals(old.workflows.workflows.value, fresh.workflows.workflows.value)
        assertEquals(emptyList(), fresh.sessions.summaries.value)
    }

    /** A backup saved by hand into the shared folder must not pass for one of the other device: name and content say who wrote it. */
    @Test
    fun aBackupSavedByHandSaysWhichDeviceItIsFrom() = runTest {
        for (own in BackupSource.entries)
        {
            val device = TestDevice(InMemoryTextStore(), backgroundScope, own).start()
            device.work.create()
            device.result()
            val export = assertNotNull(device.work.export.value)
            assertEquals(own.key, assertNotNull(Backup.parse(export.text.asString())).source)
            assertEquals(Backup.fileName(TestDevice.NOW, own), export.fileName)
        }
    }

    /** What "Merge" leaves out is said in the dialog; what it takes must be complete. */
    @Test
    fun mergeBringsHistoryWorkflowsAndBalloonsOnly() = runTest {
        val backup = Backup.create(1, FullData.settings, FullData.workflows, null, usage = FullData.usage)
            .copy(sessions = FullData.summaries, curves = FullData.curves)
        val device = TestDevice(InMemoryTextStore(), backgroundScope).start()
        val before = device.settings.settings.value
        device.work.merge(backup)
        assertEquals(BackupWorkState.Idle, device.result())

        assertEquals(before.copy(balloons = FullData.settings.balloons), device.settings.settings.value)
        assertEquals(FullData.summaries, device.sessions.summaries.value)
        assertTrue(device.workflows.workflows.value.containsAll(FullData.workflows), "also the edited example")
        assertEquals(3, device.workflows.workflows.value.size)
        assertTrue(device.usage.stats.value.isEmpty, "counts of two devices are not mixed")
        assertEquals(listOf<AppMessage>(AppMessage.BackupMerged(3, 2, 1)), device.messages)
    }

    @Test
    fun backupsWithoutUsageStatisticsStayReadableAndTheOtherWayRound() = runTest {
        val with = Backup(createdAt = 1, usage = FullData.usage).encode()
        val without = with.replace(Regex(",\"usage\":.*$"), "}")
        val old = assertNotNull(Backup.parse(without))
        assertEquals(null, old.usage)
        // An old app ignores what it does not know, see BackupTest.unknownFieldsAreIgnored
        val device = TestDevice(InMemoryTextStore(), backgroundScope).start()
        device.usage.restore(FullData.usage)
        device.work.replace(old)
        device.result()
        assertEquals(FullData.usage, device.usage.stats.value, "an old backup does not delete the counts")
    }
}
