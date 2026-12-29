package sunny.app.sb.vapo.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import sunny.app.sb.vapo.app.TutorialSettings
import sunny.app.sb.vapo.storage.DamagedFiles
import sunny.app.sb.vapo.storage.StorageProblems
import sunny.app.sb.vapo.storage.StoredData
import sunny.app.sb.vapo.storage.StoredDocument
import sunny.app.sb.vapo.storage.TextStore

/**
 * Loads and stores [AppSettings] as JSON ([FILE]). Changes are visible immediately and saved asynchronously.
 * A change made before [load] has finished is applied to the loaded settings, see [StoredDocument].
 */
class SettingsRepository(
    store: TextStore,
    scope: CoroutineScope,
    /** Keeps a damaged file before the defaults are written over it (inbox/vapo-app#100). */
    damaged: DamagedFiles = DamagedFiles(store),
    /** Told when reading or saving fails (inbox/vapo-app#138). */
    problems: StorageProblems = StorageProblems(),
) {
    private val document = StoredDocument(store, scope, StoredData.Settings, FILE, AppSettings(), SettingsSerializer, damaged, problems)

    val settings: StateFlow<AppSettings> = document.view { it }

    /**
     * How many sessions keep their curve. Unlimited while the user's choice is not known (not read yet, unreadable,
     * or lost with a damaged file): the default limit would delete the curves of a user who chose to keep more.
     */
    val curveLimit: Int get() = if (document.files.isOpen) settings.value.history.curveLimit else Int.MAX_VALUE

    /** Emits when the limit changes: a lowered one applies right away, not only with the next session. */
    val curveLimitChanges: Flow<Int> = settings.map { it.history.curveLimit }.distinctUntilChanged().drop(1)

    suspend fun load() {
        document.load(
            // A new installation starts with the current design, there is nothing to migrate; it is also
            // the only case that offers the guided tour (#18)
            fresh = { AppSettings(designVersion = DESIGN_VERSION, tutorial = TutorialSettings(offerPending = true)) },
            // A damaged file gives the defaults (safety limits off!): it is kept and the user is told
            reset = { AppSettings().withLostCurveLimit() },
            partlyRead = { it.withLostCurveLimit() },
            migrate = { it.migrateDesign() },
        )
    }

    /** Called with the old and the new settings after every counted [update] (usage statistics). */
    var onChanged: ((old: AppSettings, new: AppSettings) -> Unit)? = null

    /** Changes the settings. [block] builds on the settings it is given: before [load] has finished it runs twice. */
    fun update(block: (AppSettings) -> AppSettings) {
        val change = document.update(block)
        document.save()
        onChanged?.invoke(change.old, change.new)
    }

    /** Like [update], but not seen by [onChanged]: for changes the user did not choose one by one (restoring a backup). */
    fun updateUncounted(block: (AppSettings) -> AppSettings) {
        document.update(block)
        document.save()
    }

    /** Waits until every change is on the disk; false = that failed, it is tried again later. */
    suspend fun flush(): Boolean = document.files.flush()

    fun updateTheme(block: (ThemeSettings) -> ThemeSettings) = update { it.copy(theme = block(it.theme)) }

    companion object {
        const val FILE = "settings.json"
    }
}
