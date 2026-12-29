package sunny.app.sb.vapo.app

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.storage.VapoJson
import sunny.app.sb.vapo.storage.decodeOrNull
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.Workflow

/**
 * What a backup holds, only as far as needed to tell whether it has something another one has not
 * ([holdsMoreThan], inbox/vapo-app#139). Unlike [Backup.parse] it also reads files of a newer app version (after going
 * back to an older app they are worth keeping as well) and skips the curves, which make up most of the file.
 */
@Serializable
internal class BackupContents private constructor(
    @SerialName("format") private val kind: String = "",
    private val settings: Settings = Settings(),
    private val sessions: List<Entry> = emptyList(),
    /** Whole, because the examples have the same ids on every device; not decoded, as they may have unknown steps. */
    private val workflows: List<JsonObject> = emptyList(),
    private val deletedSessions: List<Entry> = emptyList(),
    private val deletedWorkflows: List<Entry> = emptyList(),
) {
    val isBackup: Boolean get() = kind == Backup.FORMAT

    /** Only the [id] matters, except for sessions, see [holdsMoreThan]. */
    @Serializable
    private class Entry(val id: String, val changedAt: Long = 0, val endedAt: Long = 0, val note: String = "", val rating: Int = 0) {
        /**
         * This version of a session has something that [there] was lost, not changed by the user: note or stars although nobody
         * ever touched them there, or a later end (sessions only grow).
         *
         * [changedAt] of this one says nothing: it is 0 for every note from before the history sync (inbox/vapo-app#128).
         */
        fun hasLostPartsOf(there: Entry): Boolean =
            endedAt > there.endedAt ||
                there.changedAt == 0L && (note.isNotEmpty() && there.note.isEmpty() || rating > 0 && there.rating == 0)
    }

    @Serializable
    private class Device(val address: String)

    /** What the guided tour made ([TutorialSettings]). */
    @Serializable
    private class Tour(val balloonIds: List<String> = emptyList(), val workflowId: String? = null)

    @Serializable
    private class Settings(
        val balloons: List<Entry> = emptyList(),
        val deletedBalloons: List<Entry> = emptyList(),
        val knownDevices: List<Device> = emptyList(),
        val maintenance: Map<String, List<Entry>> = emptyMap(),
        val tutorial: Tour = Tour(),
    ) {
        /**
         * Remembered devices and maintenance tasks have no deletion markers, so one that is gone may have been removed on
         * purpose. Damaged settings lose all of them: devices count as missing only when none is left, and the tasks of a
         * device that is still (or again) remembered only when none of them is left.
         */
        fun missesDeviceDataOf(other: Settings): Boolean {
            val devices = knownDevices.map { it.address }.toSet()
            val lost = other.knownDevices.filter { !DemoBlePlatform.isDemo(it.address) }
            return lost.isNotEmpty() && lost.none { it.address in devices } ||
                other.maintenance.filterKeys { it in devices }.any { (address, tasks) ->
                    val here = maintenance[address].orEmpty().map { it.id }.toSet()
                    tasks.isNotEmpty() && tasks.none { it.id in here } && !DemoBlePlatform.isDemo(address)
                }
        }
    }

    /**
     * Something of the user's own is in here, but not in [other], and was not deleted there by the user (which leaves a
     * marker). Practice items of the guided tour do not count: the tour removes them without a marker. Of a session that is in
     * both, what a rebuilt history cannot have counts as well ([Entry.hasLostPartsOf], inbox/vapo-app#142).
     */
    fun holdsMoreThan(other: BackupContents): Boolean {
        val there = other.sessions.associateBy { it.id }
        val deleted = other.deletedSessions.map { it.id }.toSet()
        val holdsMoreSessions = sessions.any { own ->
            there[own.id].let { if (it == null) own.id !in deleted else own.hasLostPartsOf(it) }
        }
        val knownBalloons = (other.settings.balloons + other.settings.deletedBalloons).map { it.id }.toSet() + settings.tutorial.balloonIds
        return holdsMoreSessions || settings.balloons.any { it.id !in knownBalloons } ||
            other.settings.missesDeviceDataOf(settings) || holdsMoreWorkflowsThan(other)
    }

    /** The untouched example of the same id does not stand in for the user's version. */
    private fun holdsMoreWorkflowsThan(other: BackupContents): Boolean {
        val there = other.workflows.associateBy(::idOf)
        val gone = other.deletedWorkflows.map { it.id }.toSet() + setOfNotNull(settings.tutorial.workflowId)
        return workflows.any { own ->
            val id = idOf(own)
            id != null && id !in gone && !isUntouchedExample(own) && there[id].let { it == null || isUntouchedExample(it) }
        }
    }

    private fun idOf(workflow: JsonObject): String? =
        runCatching { VapoJson.decodeFromJsonElement(Entry.serializer(), workflow).id }.getOrNull()

    private fun isUntouchedExample(stored: JsonObject): Boolean =
        runCatching { VapoJson.decodeFromJsonElement(Workflow.serializer(), stored) }.getOrNull()?.let(DefaultWorkflows::isUntouched) == true

    companion object {
        /** Reads [file]; null when it is no complete backup file. Errors of the file system reach the caller. */
        fun of(file: TextSource): BackupContents? = file.decodeOrNull(VapoJson, serializer())?.takeIf { it.isBackup }

        /** The sessions are taken over one by one: as a JSON tree the history of years would need a lot of memory (inbox/vapo-app#151). */
        fun of(backup: Backup): BackupContents {
            val rest = VapoJson.encodeToJsonElement(Backup.serializer(), backup.copy(sessions = emptyList(), curves = emptyList()))
            return VapoJson.decodeFromJsonElement(serializer(), rest).run {
                val entries = backup.sessions.map { Entry(it.id, it.changedAt, it.endedAt, it.note, it.rating) }
                BackupContents(kind, settings, entries, workflows, deletedSessions, deletedWorkflows)
            }
        }
    }
}
