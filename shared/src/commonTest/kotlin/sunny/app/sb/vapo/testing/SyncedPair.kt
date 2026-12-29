package sunny.app.sb.vapo.testing

import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.assertNotNull
import kotlinx.coroutines.CoroutineScope
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.AutoBackup
import sunny.app.sb.vapo.app.AutoBackupSettings
import sunny.app.sb.vapo.app.Backup
import sunny.app.sb.vapo.app.BackupFolder
import sunny.app.sb.vapo.app.BackupSource
import sunny.app.sb.vapo.app.HistorySync
import sunny.app.sb.vapo.app.withSync
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.history.SessionSummary
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.storage.JsonText
import sunny.app.sb.vapo.storage.TextInMemory
import sunny.app.sb.vapo.storage.TextSource
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRepository

/** A shared backup folder in memory. */
class MemoryBackupFolder : BackupFolder {
    val files = mutableMapOf<String, String>()
    override suspend fun list(): Map<String, Long?> = files.mapValues { it.value.encodeToByteArray().size.toLong() }
    override suspend fun open(name: String): TextSource? = files[name]?.let(::TextInMemory)
    override suspend fun write(name: String, text: JsonText<*>): Long = text.asString().also { files[name] = it }.encodeToByteArray().size.toLong()
    override suspend fun copy(name: String, copy: String) {
        files[copy] = files.getValue(name)
    }
    override suspend fun delete(name: String) {
        files.remove(name)
    }
}

/**
 * Phone and PC with a shared backup folder (inbox/vapo-app#141). [now] is the real time; the clock of each device can be wrong by
 * its own [Peer.clockError].
 */
class SyncedPair(private val scope: CoroutineScope) {
    var now = 1_766_404_800_000L
    val folder = MemoryBackupFolder()
    val phone = Peer(BackupSource.Phone)
    val pc = Peer(BackupSource.Desktop)
    val both = listOf(phone, pc)

    inner class Peer(val source: BackupSource) {
        val store = FaultyTextStore()

        /** How far the clock of this device is ahead (ms). */
        var clockError = 0L

        /** Stands for an app from before inbox/vapo-app#141: the fields it does not know are missing in its files. */
        var isOldApp = false

        val clock: () -> Long = { now + clockError }
        val settings = SettingsRepository(store, scope)
        val workflows = WorkflowRepository(store, scope, defaults = { emptyList() }, clock = clock, onPc = source == BackupSource.Desktop)
        val sessions = SessionRepository(store, scope, clock = clock, onPc = source == BackupSource.Desktop)
        val messages = mutableListOf<AppMessage>()
        private val sync = HistorySync(
            source, settings, workflows, sessions, runningId = { runningId },
            copySuffix = { if (it == BackupSource.Phone) " (phone)" else " (PC)" },
            report = { messages += it }, io = EmptyCoroutineContext, clock = clock,
        )

        /** The session being recorded. */
        var runningId: String? = null

        suspend fun start() {
            load()
            switchOn()
        }

        suspend fun load() {
            settings.load()
            workflows.load()
            sessions.load()
        }

        fun switchOn() = settings.update { it.withSync { sync -> sync.switched(true, clock()) } }

        suspend fun backup(): Backup {
            val made = Backup.create(clock(), settings.settings.value, workflows.workflows.value, sessions, workflows.deleted.value, source)
            return if (isOldApp) made.asOldApp() else made
        }

        suspend fun write() = AutoBackup.run(folder, backup(), AutoBackupSettings(), force = true, source = source)

        /** Looks into the folder, then writes the own backup, like the app does it. */
        suspend fun round(force: Boolean = true): Boolean {
            val changed = sync.run(folder, force)
            write()
            now += 1_000
            return changed
        }

        fun workflow(id: String): Workflow = assertNotNull(workflows.get(id))
        val names: List<String> get() = workflows.workflows.value.map { it.name }.sorted()
        fun edit(id: String, name: String) {
            workflows.save(workflow(id).copy(name = name))
            now += 1_000
        }

        fun session(id: String): SessionSummary = assertNotNull(sessions.summaries.value.firstOrNull { it.id == id })
        val sessionIds: Set<String> get() = sessions.summaries.value.map { it.id }.toSet()

        /** What both devices should have alike in the end. */
        val content get() = Pair(
            workflows.workflows.value.map { listOf(it.id, it.name, it.steps, it.favorite, it.lock) }.toSet(),
            sessions.summaries.value.map { listOf(it.id, it.note, it.rating, it.endedAt, it.hasCurve) }.toSet(),
        )
    }

    /** Loads both and does the first sync. */
    suspend fun start(): SyncedPair {
        both.forEach { it.start() }
        settle()
        return this
    }

    /** Both devices look and write until nothing changes any more; more than a few rounds would be a loop. */
    suspend fun settle() {
        phone.write()
        pc.write()
        repeat(MAX_ROUNDS) { _ ->
            val changed = both.map { it.round() }
            if (changed.none { it })
                return
        }
        error("the devices do not settle")
    }

    /** Both devices have the workflow "w" called [name]. */
    suspend fun withWorkflow(name: String = "Old"): SyncedPair {
        phone.workflows.save(Workflow(id = "w", name = name))
        now += 1_000
        settle()
        return this
    }

    /** Both devices have the session "s", which ended just now. */
    suspend fun withSession(): SyncedPair {
        phone.sessions.save(sessionOf("s", phone.clock() - 600_000, 600))
        now += 1_000
        settle()
        return this
    }

    companion object {
        private const val MAX_ROUNDS = 6
        const val MINUTE = 60_000L
        const val YEAR = 365 * 24 * 60 * MINUTE

        /** Clocks that are right, a little and very wrong, in both directions. */
        val clockErrors = listOf(0L, 3 * MINUTE, -3 * MINUTE, 4 * YEAR, -4 * YEAR)

        fun sessionOf(id: String, startedAt: Long, seconds: Int, address: String = "AA:BB") = Session(
            id = id, address = address, label = "Volcano", model = DeviceModel.VolcanoHybrid,
            startedAt = startedAt, endedAt = startedAt + seconds * 1_000L,
            samples = (0..seconds step 60).map { Sample(it, 180.0, 180.0, heater = true) },
        )

        private fun Backup.asOldApp() = copy(
            workflows = workflows.map { it.copy(contentAt = null, favoriteAt = null, lockAt = null, replaced = emptyList()) },
            sessions = sessions.map { it.copy(noteAt = null, ratingAt = null, replaced = emptyList(), curveUntil = null) },
            deletedWorkflows = deletedWorkflows.map { it.copy(known = emptyList()) },
            deletedSessions = deletedSessions.map { it.copy(known = emptyList(), until = 0) },
        )
    }
}
