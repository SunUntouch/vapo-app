package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.ble.BleLog
import sunny.app.sb.vapo.history.SessionRecorder
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.formatDateTime
import sunny.app.sb.vapo.settings.HistorySettings
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.util.runCatchingCancellable

/** The three sub pages of the history tab. */
enum class HistorySection { Sessions, Stats, Protocol }

/**
 * Where the user is inside the history tab: a [section] and possibly a page on top of it (one
 * session, a comparison, the raw Bluetooth data). Held by the app, which asks it for the back
 * gesture and the usage statistics.
 */
class HistoryNav(
    section: HistorySection = HistorySection.Sessions,
    sessionId: String? = null,
    compareIds: List<String>? = null,
    bleLog: Boolean = false,
) {
    var section by mutableStateOf(section)

    /** The stored (or running) session shown on its own page. */
    var sessionId by mutableStateOf(sessionId)

    /** The sessions of the open comparison, null = none. */
    var compareIds by mutableStateOf(compareIds)

    /** The raw Bluetooth data is shown (reached from the protocol). */
    var bleLog by mutableStateOf(bleLog)

    /** There is something to go back to inside the tab. */
    val canGoBack: Boolean get() = bleLog || compareIds != null || sessionId != null || section != HistorySection.Sessions

    /** One step back: closes the page on top, else returns to the session list. */
    fun back() {
        when {
            bleLog -> bleLog = false
            compareIds != null -> compareIds = null
            sessionId != null -> sessionId = null
            else -> section = HistorySection.Sessions
        }
    }

    /** Closes the pages on top and keeps the section (switching tabs). */
    fun closePages() {
        bleLog = false
        compareIds = null
        sessionId = null
    }

    /** Shows the session list (the history card of the control page). */
    fun openSessions() {
        closePages()
        section = HistorySection.Sessions
    }

    /** Stable key of the shown page for the usage statistics. */
    val screenKey: String
        get() = when {
            bleLog -> "screen.history.ble"
            compareIds != null -> "screen.history.compare"
            sessionId != null -> "screen.history.session"
            section == HistorySection.Stats -> "screen.history.stats"
            section == HistorySection.Protocol -> "screen.history.log"
            else -> "screen.history"
        }

    companion object {
        val Saver = listSaver<HistoryNav, String>(
            save = { listOf(it.section.name, it.sessionId.orEmpty(), it.compareIds?.joinToString("\n").orEmpty(), it.bleLog.toString()) },
            restore = { (section, session, compare, ble) ->
                HistoryNav(
                    HistorySection.valueOf(section),
                    session.ifEmpty { null },
                    compare.ifEmpty { null }?.split('\n'),
                    ble.toBoolean(),
                )
            },
        )
    }
}

/** The switch between the sub pages, below the top bar of each of them. */
@Composable
fun HistorySwitcher(nav: HistoryNav) {
    val s = strings
    ChoiceGroup(
        listOf(
            HistorySection.Sessions to s.sectionSessions,
            HistorySection.Stats to s.statistics,
            HistorySection.Protocol to s.sectionProtocol,
        ),
        nav.section,
        { nav.section = it },
        Modifier.fillMaxWidth(),
        checkMark = false,
    )
}

/**
 * The history tab: the session list, the statistics and the protocol, with the pages opened from
 * them on top.
 *
 * @param backHandler platform back handling for the modes of a page (search, choosing sessions);
 *   composed later than the app's own handler, so it wins while enabled
 */
@Composable
fun HistoryTab(
    nav: HistoryNav,
    recorder: SessionRecorder?,
    repo: SessionRepository,
    bleLog: BleLog,
    opts: HistorySettings,
    onUpdate: ((HistorySettings) -> HistorySettings) -> Unit,
    backHandler: @Composable (enabled: Boolean, onBack: () -> Unit) -> Unit,
) {
    // Keeps filters and scroll position of a sub page while a session or comparison covers it
    val pages = rememberSaveableStateHolder()
    val s = strings
    val session = nav.sessionId
    val comparing = nav.compareIds
    val snackbar = remember { SnackbarHostState() }
    val deleting = rememberCoroutineScope()
    /** The session to delete without a way back, because its curve cannot be read; the user is asked first. */
    var askDelete by rememberSaveable { mutableStateOf<String?>(null) }
    val delete: (String) -> Unit = { id ->
        nav.sessionId = null
        deleting.launch { runCatchingCancellable { repo.deleteUndoable(id) }.onFailure { askDelete = id } }
    }
    Box(Modifier.fillMaxSize()) {
        when {
            nav.bleLog -> LogScreen(bleLog, onBack = { nav.bleLog = false })
            comparing != null -> CompareScreen(comparing, repo, opts, onUpdate, onBack = { nav.compareIds = null })
            session != null -> SessionDetailScreen(session, repo, recorder, opts, onUpdate, onDelete = { delete(session) }, onBack = { nav.sessionId = null })
            else -> pages.SaveableStateProvider(nav.section.name) {
                val switcher: @Composable () -> Unit = { HistorySwitcher(nav) }
                when (nav.section) {
                    HistorySection.Sessions -> SessionsPage(
                        recorder, repo, opts, onUpdate,
                        onOpenSession = { nav.sessionId = it },
                        onCompare = { nav.compareIds = it },
                        switcher = switcher,
                        backHandler = backHandler,
                    )
                    HistorySection.Stats -> StatsScreen(repo, switcher)
                    HistorySection.Protocol -> ProtocolPage(recorder, repo, opts, onUpdate, onOpenRaw = { nav.bleLog = true }, switcher = switcher)
                }
            }
        }
        SnackbarHost(snackbar, Modifier.behindTour().align(Alignment.BottomCenter))
    }
    UndoDeletion(
        repo.undoable, snackbar,
        deletedAt = { it.offeredSince },
        message = { s.sessionDeleted(formatDateTime(it.summary.startedAt, if (s === De) "de" else "en")) },
        restore = repo::restore,
        forget = repo::forget,
    )
    askDelete?.let { id ->
        AppDialog(
            onDismissRequest = { askDelete = null },
            title = { Text(s.deleteSessionTitle) },
            text = { Text(s.deleteSessionNoUndo) },
            confirmButton = { TextButton(onClick = { repo.delete(id); askDelete = null }) { Text(s.delete, color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { askDelete = null }) { Text(s.cancel) } },
        )
    }
}
