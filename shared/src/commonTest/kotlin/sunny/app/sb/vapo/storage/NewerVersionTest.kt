package sunny.app.sb.vapo.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.Backup
import sunny.app.sb.vapo.app.ImportOffer
import sunny.app.sb.vapo.app.SafetySettings
import sunny.app.sb.vapo.app.readImport
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.EventKind
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.HistoryStat
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.settings.ThemeMode
import sunny.app.sb.vapo.workflow.WorkflowExchange
import sunny.app.sb.vapo.workflow.WorkflowLock
import sunny.app.sb.vapo.workflow.WorkflowRepository
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * Files of a newer app version (inbox/vapo-app#140): the readers of 1.0 decide what happens to the files of 1.1. One value
 * this version does not know must not lose the rest, no workflow may run without a step nobody told the user about, and
 * the safety limits never get weaker unnoticed.
 */
class NewerVersionTest {

    private val safety11 = """{"maxTargetOn":true,"maxTargetC":{"AA":190.0},"heatWarnOn":true,"heatWarnMin":20,"heatOffAfterWarn":true,"heatOffGraceMin":3}"""

    /** Settings as a version 1.1 could write them: new fields, new enum values, a device type that does not exist yet. */
    private fun settings11(safety: String = safety11) = """
        {"theme":{"mode":"Sepia","pureBlack":true,"newLook":{"a":1}},"language":"French","tempUnit":"Kelvin","pumpBurstSec":7,
         "designVersion":3,"newOption":true,
         "history":{"runLog":true,"stats":["Duration","Pump","Efficiency"],"compareColors":"Rainbow"},
         "knownDevices":[{"address":"AA","name":"S&B VOLCANO H","model":"VolcanoHybrid","badgeIcon":"Rocket"},
                         {"address":"BB","name":"S&B CRAFTY","model":"Crafty","customName":"Travel"}],
         "balloons":[{"id":"b1","name":"Small","measurementsMs":[30000],"material":"steel"}],
         "safety":$safety}
    """

    private val workflows11 = """
        [{"id":"w1","name":"Known","model":"VolcanoHybrid","steps":[{"type":"target","celsius":180.0,"note":""},{"type":"pump","seconds":20}],"color":"red"},
         {"id":"w2","name":"New type","steps":[{"type":"pump","seconds":20},{"type":"fanStop","after":5}],"lock":"Everything"},
         {"id":"w3","name":"New mode","model":"Crafty","steps":[{"type":"heatMode","mode":"HyperBoost"}]},
         {"id":"w4","name":"New field","steps":[{"type":"wait","seconds":60,"heaterOffAfter":true}]}]
    """

    private val stats = """"stats":{"durationSec":60,"heatingSec":60,"pumpSec":0,"pumpPhases":0,"energy":5}"""

    private val curve11 = """
        {"id":"s1","address":"AA","label":"V","model":"VolcanoHybrid","startedAt":1000,"endedAt":61000,
         "samples":[{"t":0,"current":170.0,"target":180.0,"heater":true,"power":80}],
         "markers":[{"t":0,"workflow":"New type","stepIndex":1,"step":{"type":"fanStop","after":5}}],
         "events":[{"t":0,"kind":"Connected"},{"t":1,"kind":"FanStopped"},{"t":2,"kind":"StepStart","step":{"type":"fanStop","after":5}}]}
    """

    private fun backup11(safety: String = safety11) = """
        {"format":"${Backup.FORMAT}","version":1,"createdAt":5,"settings":${settings11(safety)},"workflows":$workflows11,
         "sessions":[{"id":"s1","address":"AA","label":"V","model":"VolcanoHybrid","startedAt":1000,"endedAt":61000,$stats,"note":"n"},
                     {"id":"s2","address":"BB","label":"C","model":"Crafty","startedAt":2000,"endedAt":62000,$stats}],
         "curves":[$curve11],"playlists":[1,2]}
    """

    @Test
    fun aBackupOf11IsReadExceptForWhatIsUnknown() {
        val backup = assertIs<ImportOffer.Restore>(readImport(TextInMemory(backup11()))).backup
        assertTrue(backup.incomplete, "the restore dialog has to say that something is left out")

        val s = backup.settings
        assertEquals(listOf(ThemeMode.System, true, AppLanguage.System, 7), listOf(s.theme.mode, s.theme.pureBlack, s.language, s.pumpBurstSec))
        assertTrue(s.history.runLog)
        assertEquals(setOf(HistoryStat.Duration, HistoryStat.Pump), s.history.stats)
        assertEquals(listOf(DeviceModel.VolcanoHybrid, DeviceModel.Unknown), s.knownDevices.map { it.model })
        assertEquals("Travel", s.knownDevices[1].customName)
        assertEquals(30_000, s.balloons.single().fillMs)

        assertEquals(listOf("w1", "w2", "w3", "w4"), backup.workflows.map { it.id })
        assertEquals(WorkflowLock.Full, backup.workflows[1].lock, "an unknown lock protects as much as possible")
        assertEquals(DeviceModel.Unknown, backup.workflows[2].model, "not null, which would mean: for every device")

        assertEquals(listOf("s1", "s2"), backup.sessions.map { it.id })
        val curve = backup.curves.single()
        assertEquals(listOf(EventKind.Connected, EventKind.StepStart), curve.events.map { it.kind })
        assertIs<WorkflowStep.Unknown>(curve.markers.single().step)
        assertEquals(1, curve.samples.size)
    }

    @Test
    fun aBackupWithNothingButNewFieldsIsComplete() {
        val text = Backup(createdAt = 5).encode().replaceFirst("\"settings\":{", "\"settings\":{\"newOption\":true,")
        assertFalse(assertNotNull(Backup.parse(text)).incomplete)
    }

    @Test
    fun aStepThatIsNotUnderstoodStaysInItsWorkflow() {
        val backup = assertNotNull(Backup.parse(backup11()))
        val (known, type, mode, field) = backup.workflows
        assertEquals(listOf(WorkflowStep.SetTarget(180.0), WorkflowStep.Pump(20)), known.steps, "an unused new field does no harm")
        assertFalse(known.hasUnknownStep)
        assertEquals(WorkflowStep.Pump(20), type.steps[0])
        for (w in listOf(type, mode, field))
            assertTrue(w.hasUnknownStep, w.name)
        // Written back as it was, so nothing is lost for the newer app
        val before = VapoJson.parseToJsonElement(workflows11).jsonArray[3].jsonObject.getValue("steps")
        val after = VapoJson.parseToJsonElement(backup.encode()).jsonObject.getValue("workflows").jsonArray[3].jsonObject.getValue("steps")
        assertEquals(before, after)
        // And it stays unknown when this version reads its own file again
        assertEquals(backup.workflows, assertNotNull(Backup.parse(backup.encode())).workflows)
    }

    @Test
    fun whatCannotBeReadIsNotCalledNothingFound() {
        fun message(text: String) = assertIs<ImportOffer.Refused>(readImport(TextInMemory(text)), text.take(80)).message
        val backup = Backup(createdAt = 5).encode()
        assertEquals(AppMessage.FileNewerOrDamaged, message(backup.dropLast(5)))
        assertEquals(AppMessage.FileNewerOrDamaged, message(backup + "}"))
        assertEquals(AppMessage.FileNewerOrDamaged, message(backup.replace("\"workflows\":[]", "\"workflows\":{\"all\":[]}")))
        // The format does not have to stand first when the JSON is valid
        assertEquals(AppMessage.FileNewerOrDamaged, message("""{"workflows":7,"format":"${Backup.FORMAT}"}"""))
        assertEquals(AppMessage.BackupTooNew, message("""{"format":"${Backup.FORMAT}","version":2,"workflows":7}"""))

        val shared = WorkflowExchange.toCompact(assertNotNull(WorkflowExchange.parse(workflows11)))
        assertEquals(AppMessage.FileNewerOrDamaged, message(shared.dropLast(1)))
        assertEquals(AppMessage.WorkflowsTooNew, message("""{"format":"vapo-workflows","version":2,"workflows":[]}"""))
        assertEquals(AppMessage.WorkflowsTooNew, message("""{"format":"vapo-workflows","version":2,"groups":[]}"""))

        for (other in listOf("", "hello", "[]", "{}", """{"format":"gpx","version":9}""", "PK\u0003\u0004"))
            assertEquals(AppMessage.ImportNothing, message(other), other)
    }

    @Test
    fun aQrCodeNamesItsFormatAndVersion() {
        val offer = assertIs<ImportOffer.Workflows>(readImport(TextInMemory("""{"workflows":[{"name":"A","steps":[{"type":"wait","seconds":5}]}]}""")))
        val text = WorkflowExchange.toCompact(offer.workflows)
        val fields = VapoJson.parseToJsonElement(text).jsonObject
        assertEquals(JsonPrimitive(WorkflowExchange.FORMAT), fields["format"])
        assertEquals(JsonPrimitive(1), fields["version"])
        assertFalse(" " in text)
    }

    // ------------------------------------------------------------------------- local files after a downgrade

    private class Loaded(val store: InMemoryTextStore, val damaged: DamagedFiles, val settings: AppSettings)

    private suspend fun load(text: String, scope: kotlinx.coroutines.CoroutineScope): Loaded {
        val store = InMemoryTextStore(mapOf(SettingsRepository.FILE to text))
        val damaged = DamagedFiles(store)
        val repo = SettingsRepository(store, scope, damaged).apply { load() }
        return Loaded(store, damaged, repo.settings.value)
    }

    private val limits = SafetySettings(true, mapOf("AA" to 190.0), true, 20, true, 3)

    @Test
    fun localSettingsOf11KeepWhatIsKnownAndTheUserIsTold() = runTest {
        val text = settings11()
        val loaded = load(text, backgroundScope)
        assertEquals(limits, loaded.settings.safety)
        assertEquals(7, loaded.settings.pumpBurstSec)
        assertEquals(text, loaded.store.files["settings.json.damaged"], "the original is kept")
        assertEquals(setOf(StoredData.Settings), loaded.damaged.partlyRead.value)
        assertTrue(loaded.damaged.pending.value.isEmpty(), "nothing was reset")

        // The next start still knows it, once it was seen it is over
        val next = DamagedFiles(loaded.store).apply { load() }
        assertEquals(setOf(StoredData.Settings), next.partlyRead.value)
        next.dismiss()
        assertTrue(DamagedFiles(loaded.store).apply { load() }.partlyRead.value.isEmpty())
    }

    /** SAFETY: whatever a newer app does to the limits, they are never weaker here without the message that asks to check them. */
    @Test
    fun safetyLimitsThatAreNotUnderstoodAreAlwaysReported() = runTest {
        val good = """{"designVersion":2,"safety":%s}"""
        assertTrue(load(good.replace("%s", safety11), backgroundScope).damaged.partlyRead.value.isEmpty())
        val changed = mapOf(
            "a new limit" to safety11.dropLast(1) + ""","coolDownOn":true}""",
            "a renamed limit" to safety11.replace("maxTargetOn", "targetLimitOn"),
            "a missing limit" to safety11.replace("\"heatWarnOn\":true,", ""),
            "null" to safety11.replace("\"maxTargetOn\":true", "\"maxTargetOn\":null"),
            "another type" to safety11.replace("\"maxTargetOn\":true", "\"maxTargetOn\":\"strict\""),
            "no object" to "\"strict\"",
        )
        for ((what, safety) in changed) {
            val loaded = load(good.replace("%s", safety), backgroundScope)
            assertEquals(setOf(StoredData.Settings), loaded.damaged.partlyRead.value, what)
            if (what != "no object") {
                assertEquals(limits.maxTargetC, loaded.settings.safety.maxTargetC, "$what: the known limits stay")
                assertTrue(loaded.settings.safety.heatOffAfterWarn, what)
            }
        }
        assertEquals(setOf(StoredData.Settings), load("""{"designVersion":2}""", backgroundScope).damaged.partlyRead.value)
        // From before the limits existed (0.53): nothing to tell
        assertTrue(load("""{"pumpBurstSec":4}""", backgroundScope).damaged.partlyRead.value.isEmpty())
    }

    @Test
    fun localWorkflowsAndHistoryOfANewerFormatStayUsable() = runTest {
        val workflows = """{"version":2,"workflows":$workflows11,"groups":[]}"""
        val index = """{"version":2,"sessions":[{"id":"s1","address":"AA","label":"V","model":"Crafty","startedAt":1000,"endedAt":61000,$stats},{"id":7}]}"""
        val store = InMemoryTextStore(mapOf(WorkflowRepository.FILE to workflows, SessionRepository.INDEX to index, "session-s1.json" to curve11))
        val damaged = DamagedFiles(store)
        val repo = WorkflowRepository(store, backgroundScope, damaged = damaged).apply { load() }
        val sessions = SessionRepository(store, backgroundScope, damaged = damaged).apply { load() }
        assertEquals(4, repo.workflows.value.size)
        assertEquals(listOf("s1"), sessions.summaries.value.map { it.id })
        assertEquals(2, assertNotNull(sessions.get("s1")).events.size)
        assertEquals(setOf(StoredData.Workflows, StoredData.History), damaged.partlyRead.value)
        assertEquals(setOf(workflows, index), store.files.filterKeys { ".damaged" in it }.values.toSet())

        // What this version writes is its own format again, and is read without another message
        repo.setFavorite("w1", true)
        runCurrent()
        val written = store.files.getValue(WorkflowRepository.FILE)
        assertEquals(JsonPrimitive(1), VapoJson.parseToJsonElement(written).jsonObject["version"])
        damaged.dismiss()
        val again = WorkflowRepository(store, backgroundScope, damaged = damaged).apply { load() }
        assertEquals(repo.workflows.value, again.workflows.value)
        assertTrue(damaged.partlyRead.value.isEmpty())
        assertNull(store.files["workflows.json.damaged-2"])
    }

    @Test
    fun aStepThatIsNoObjectIsDamage() {
        assertNull(WorkflowExchange.parse("""{"name":"A","steps":["pump"]}"""))
    }
}
