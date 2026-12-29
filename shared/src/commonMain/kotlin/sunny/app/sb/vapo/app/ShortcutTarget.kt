package sunny.app.sb.vapo.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * What a launcher shortcut does, with the shortcut id it is published under. The ids are stable:
 * shortcuts pinned to the home screen keep them, so they must not change between versions.
 */
sealed interface ShortcutTarget {
    /** Shortcut id at the launcher. */
    val id: String

    /** Listen for a voice command (connects the last device first if none is active). */
    data object Voice : ShortcutTarget {
        override val id: String = VOICE_ID
    }

    /** Connect the remembered device [address]. */
    data class Connect(val address: String) : ShortcutTarget {
        override val id: String get() = CONNECT_PREFIX + address
    }

    /** Connect the last used device and start workflow [workflowId]. */
    data class StartWorkflow(val workflowId: String) : ShortcutTarget {
        override val id: String get() = WORKFLOW_PREFIX + workflowId
    }

    companion object {
        private const val VOICE_ID = "voice"
        private const val CONNECT_PREFIX = "connect_"
        private const val WORKFLOW_PREFIX = "wf_"

        /** The target a shortcut [id] stands for, or null for an id this app never published. */
        fun parse(id: String): ShortcutTarget? = when {
            id == VOICE_ID -> Voice
            id.startsWith(CONNECT_PREFIX) && id.length > CONNECT_PREFIX.length -> Connect(id.removePrefix(CONNECT_PREFIX))
            id.startsWith(WORKFLOW_PREFIX) && id.length > WORKFLOW_PREFIX.length -> StartWorkflow(id.removePrefix(WORKFLOW_PREFIX))
            else -> null
        }
    }
}

/**
 * Pinned shortcuts that the current dynamic list does not publish again ([publishedIds]) but that
 * still have a target: the device is still remembered ([knownAddresses]), the workflow still exists
 * ([workflowIds]), voice control is on ([voiceControl]). They are updated so that they point to the
 * current shortcut handler; the rest stay as they are (a shortcut from an older version then only
 * opens the app, inbox/vapo-app#84).
 */
fun pinnedShortcutsToRetarget(
    pinnedIds: Collection<String>,
    publishedIds: Set<String>,
    knownAddresses: Set<String>,
    workflowIds: Set<String>,
    voiceControl: Boolean,
): List<ShortcutTarget> = pinnedIds
    .filter { it !in publishedIds }
    .mapNotNull { ShortcutTarget.parse(it) }
    .filter { target ->
        when (target) {
            ShortcutTarget.Voice -> voiceControl
            is ShortcutTarget.Connect -> target.address in knownAddresses
            is ShortcutTarget.StartWorkflow -> target.workflowId in workflowIds
        }
    }
    .distinct()

/**
 * Reports the use of a shortcut action to the launcher (inbox/vapo-app#89), from one place for the
 * shortcut and for the same action in the app, so nothing is reported twice:
 * - another device becomes active ([activeAddress]) -> [ShortcutTarget.Connect]; the automatic
 *   reconnect of the active device keeps the address and reports nothing,
 * - a workflow starts ([runningWorkflowId] changes to a new id) -> [ShortcutTarget.StartWorkflow].
 * The voice shortcut is reported where it is executed. [report] decides whether to pass it on.
 */
fun CoroutineScope.reportShortcutUsage(
    activeAddress: Flow<String?>,
    runningWorkflowId: Flow<String?>,
    report: (ShortcutTarget) -> Unit,
): Job = launch {
    launch { reportChanges(activeAddress) { report(ShortcutTarget.Connect(it)) } }
    launch { reportChanges(runningWorkflowId) { report(ShortcutTarget.StartWorkflow(it)) } }
}

/** Calls [onNew] for every non-null value that differs from the one before (null included). */
private suspend fun reportChanges(values: Flow<String?>, onNew: (String) -> Unit) {
    var previous: String? = null
    values.collect { value ->
        if (value != null && value != previous)
            onNew(value)
        previous = value
    }
}
