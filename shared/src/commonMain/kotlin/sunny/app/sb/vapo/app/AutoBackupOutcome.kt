package sunny.app.sb.vapo.app

import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.settings.SettingsRepository

/**
 * Notes what a run of the automatic backup did in the settings (shown on the backup page) and tells the user where it
 * matters; the same on the phone and the PC.
 */
class AutoBackupOutcome(private val settings: SettingsRepository, private val report: (AppMessage) -> Unit) {
    /** The file in the folder was already named to the user in this run of the app ([AutoBackupResult.LeftAlone]). */
    private var toldLeftAlone: String? = null

    private val strings: Strings get() = stringsFor(settings.settings.value.language)

    /** [result] of the run that began at [now]; [force] = "back up now", which is always answered. */
    fun note(result: AutoBackupResult, now: Long, force: Boolean) {
        val failedBefore = settings.settings.value.autoBackup.lastError != null
        when (result) {
            is AutoBackupResult.Written -> {
                change { it.copy(lastAt = now, lastHash = result.hash, lastSize = result.size, lastError = null) }
                if (result.kept != null)
                    report(AppMessage.AutoBackupKept(result.kept))
                else if (force)
                    report(AppMessage.AutoBackupWritten(result.fileName))
            }
            is AutoBackupResult.Failed ->
                failed(if (result.outOfMemory) strings.notEnoughMemory(BackupTask.Create) else result.detail, force || !failedBefore)
            is AutoBackupResult.Refused ->
                failed(strings.autoBackupRefused(result.fileName), force || !failedBefore)
            is AutoBackupResult.LeftAlone -> {
                if (failedBefore)
                    change { it.copy(lastError = null) }
                if (toldLeftAlone != result.fileName)
                    report(AppMessage.AutoBackupLeftAlone(result.fileName))
                toldLeftAlone = result.fileName
            }
            // The folder answers again and holds the newest state
            AutoBackupResult.Unchanged -> if (failedBefore) change { it.copy(lastError = null) }
        }
    }

    /** [tell] = once per failure streak, and always for "back up now". */
    private fun failed(detail: String, tell: Boolean) {
        change { it.copy(lastError = detail) }
        if (tell)
            report(AppMessage.AutoBackupFailed(detail))
    }

    /** Bookkeeping, not a choice of the user. */
    private fun change(block: (AutoBackupSettings) -> AutoBackupSettings) =
        settings.updateUncounted { it.copy(autoBackup = block(it.autoBackup)) }
}
