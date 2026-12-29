package sunny.app.sb.vapo.testing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.Backup
import sunny.app.sb.vapo.app.BackupSource
import sunny.app.sb.vapo.app.BackupWork
import sunny.app.sb.vapo.app.BackupWorkState
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.storage.DamagedFiles
import sunny.app.sb.vapo.storage.StorageProblems
import sunny.app.sb.vapo.storage.TextStore
import sunny.app.sb.vapo.usage.UsageTracker
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.WorkflowRepository

/**
 * The stored data of one installation, wired like in the app, on the files of [store]. A second one on the same files is
 * the app after a restart. The clock stands still at [NOW].
 */
class TestDevice(store: TextStore, scope: CoroutineScope, own: BackupSource = BackupSource.Phone) {
    val problems = StorageProblems()
    val damaged = DamagedFiles(store)
    val settings = SettingsRepository(store, scope, problems = problems)
    val workflows = WorkflowRepository(store, scope, defaults = { DefaultWorkflows.all(En) }, clock = { NOW }, problems = problems)
    val sessions = SessionRepository(store, scope, keepCurves = { settings.curveLimit }, clock = { NOW }, damaged = damaged, problems = problems)
    val usage = UsageTracker(store, scope, clock = { NOW }, problems = problems)
    val messages = mutableListOf<AppMessage>()
    val work = BackupWork(own, store, scope, settings, workflows, sessions, usage, problems, report = { messages += it }, clock = { NOW })

    /** Loads everything like the start of the app. */
    suspend fun start(): TestDevice {
        damaged.load()
        settings.load()
        usage.load()
        workflows.load()
        sessions.load()
        work.resume()
        return this
    }

    /** Waits until the running task has ended or has something to tell, and returns that. */
    suspend fun result(): BackupWorkState = work.state.first { it !is BackupWorkState.Running }

    /** Everything that belongs in a backup, as the app has it now. */
    suspend fun content(): Backup =
        Backup.create(NOW, settings.settings.value, workflows.workflows.value, sessions, workflows.deleted.value, usage = usage.stats.value)

    /** Waits until all changes are written. */
    suspend fun flush() {
        settings.flush()
        workflows.flush()
        sessions.flush()
        usage.flush()
    }

    companion object {
        const val NOW = 1_796_551_200_000L
    }
}
