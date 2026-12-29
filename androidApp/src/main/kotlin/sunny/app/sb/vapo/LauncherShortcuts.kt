package sunny.app.sb.vapo

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.ShortcutTarget
import sunny.app.sb.vapo.app.pinnedShortcutsToRetarget
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.fits
import sunny.app.sb.vapo.workflow.shortcutOrder

/**
 * Dynamic shortcuts on the app icon (long press), optional via [AppSettings.launcherShortcuts]:
 * connect each remembered device (up to [MAX_DEVICES]), start up to [MAX_WORKFLOWS] workflows that
 * fit the last used device (favorites first, then the most recently used: [shortcutOrder], #53), and
 * a voice command when voice control is on.
 *
 * Each shortcut opens the non-exported [ShortcutActivity], which executes the action with [handle]
 * and then shows [MainActivity]. Other apps cannot start that activity; the exported [MainActivity]
 * ignores these actions (inbox/vapo-app#84). The launcher may start it: a shortcut may launch every
 * intent its publishing app may launch.
 */
object LauncherShortcuts {
    private const val ACTION_CONNECT = "sunny.app.sb.vapo.shortcut.CONNECT"
    private const val ACTION_START = "sunny.app.sb.vapo.shortcut.START_WORKFLOW"
    private const val ACTION_VOICE = "sunny.app.sb.vapo.shortcut.VOICE"
    private const val EXTRA_WORKFLOW = "workflow"
    private const val EXTRA_ADDRESS = "address"
    private const val EXTRA_WIDGET = "widget"
    private const val MAX_DEVICES = 3
    private const val MAX_WORKFLOWS = 2

    /** Connects the remembered device [address] and opens the app (quick settings tile). */
    fun connectIntent(context: Context, address: String): Intent = intentFor(context, ShortcutTarget.Connect(address))

    /** A tap on a favorite in a widget whose device is not clear: the app opens and asks (inbox/vapo-app#148). */
    fun startFromWidget(context: Context, workflowId: String): PendingIntent = PendingIntent.getActivity(
        context,
        (ACTION_START + workflowId).hashCode(),
        intentFor(context, ShortcutTarget.StartWorkflow(workflowId)).putExtra(EXTRA_WIDGET, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** The intent to the non-exported [ShortcutActivity] that executes [target]. */
    private fun intentFor(context: Context, target: ShortcutTarget): Intent {
        val intent = Intent(context, ShortcutActivity::class.java)
        return when (target) {
            ShortcutTarget.Voice -> intent.setAction(ACTION_VOICE)
            is ShortcutTarget.Connect -> intent.setAction(ACTION_CONNECT).putExtra(EXTRA_ADDRESS, target.address)
            is ShortcutTarget.StartWorkflow -> intent.setAction(ACTION_START).putExtra(EXTRA_WORKFLOW, target.workflowId)
        }
    }

    /**
     * Rebuilds the shortcut list from the current settings and workflows (or removes all), and points
     * pinned shortcuts that are not in the list to [ShortcutActivity] as well (older versions pointed
     * them to [MainActivity], which no longer executes them).
     */
    fun update(context: Context, settings: AppSettings, workflows: List<Workflow>) {
        val s = stringsFor(settings.language)
        val icon = IconCompat.createWithResource(context, R.mipmap.ic_launcher)
        val devices = settings.knownDevices.associateBy { it.address }
        val workflowsById = workflows.associateBy { it.id }

        /** The shortcut for [target], or null when its device or workflow is gone. */
        fun shortcut(target: ShortcutTarget): ShortcutInfoCompat? {
            val label = when (target) {
                ShortcutTarget.Voice -> s.voiceButton
                is ShortcutTarget.Connect -> devices[target.address]?.let { s.shortcutConnect(it.displayName(s)) }
                is ShortcutTarget.StartWorkflow -> workflowsById[target.workflowId]?.let { s.shortcutStart(it.name) }
            } ?: return null
            return ShortcutInfoCompat.Builder(context, target.id)
                .setShortLabel(label)
                .setIcon(icon)
                .setIntent(intentFor(context, target))
                .build()
        }

        val list = if (!settings.launcherShortcuts) emptyList() else buildList {
            val last = settings.knownDevices.firstOrNull()
            if (settings.voiceControl)
                add(ShortcutTarget.Voice)
            settings.knownDevices.take(MAX_DEVICES).forEach { d -> add(ShortcutTarget.Connect(d.address)) }
            if (last != null) {
                shortcutOrder(workflows)
                    .filter { it.fits(last.model) }
                    .take(MAX_WORKFLOWS)
                    .forEach { w -> add(ShortcutTarget.StartWorkflow(w.id)) }
            }
        }.mapNotNull(::shortcut)
        logFailure("Update of the app icon shortcuts") {
            if (list.isEmpty())
                ShortcutManagerCompat.removeAllDynamicShortcuts(context)
            else
                ShortcutManagerCompat.setDynamicShortcuts(context, list)
        }

        // Pinned shortcuts outside the list (also while the list is switched off): same ids, new target
        logFailure("Update of the pinned shortcuts") {
            val pinned = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED).map { it.id }
            val retarget = pinnedShortcutsToRetarget(
                pinnedIds = pinned,
                publishedIds = list.map { it.id }.toSet(),
                knownAddresses = devices.keys,
                workflowIds = workflowsById.keys,
                voiceControl = settings.voiceControl,
            ).mapNotNull(::shortcut)
            if (retarget.isNotEmpty())
                ShortcutManagerCompat.updateShortcuts(context, retarget)
        }
    }

    /**
     * Executes a shortcut action from [intent]; only [ShortcutActivity] calls it. Returns true when a
     * voice command was requested (the app then starts listening once the UI is ready). The connect/start actions wait until the
     * stored settings and workflows are loaded, because a shortcut can cold-start the app.
     */
    fun handle(intent: Intent?, app: VapoApplication): Boolean {
        val action = intent?.action ?: return false
        if (action !in setOf(ACTION_VOICE, ACTION_CONNECT, ACTION_START))
            return false
        val address = intent.getStringExtra(EXTRA_ADDRESS)
        val workflowId = intent.getStringExtra(EXTRA_WORKFLOW).orEmpty()
        app.appScope.launch {
            app.ready.await()
            app.usage.action(
                when (action) {
                    ACTION_VOICE -> "voice.shortcut"
                    ACTION_CONNECT -> "connection.connect.shortcut"
                    else -> if (intent.getBooleanExtra(EXTRA_WIDGET, false)) "workflow.start.widget" else "workflow.start.shortcut"
                },
            )
            val known = app.settings.settings.value.knownDevices.map { FoundDevice(it.address, it.name, 0, it.model) }
            val last = known.firstOrNull()
            when (action) {
                // Voice: connect the last device if none is active, so the command has a target
                ACTION_VOICE -> if (app.controller.activeDevice.value == null && last != null)
                    app.controller.connect(last)
                ACTION_CONNECT -> known.firstOrNull { it.address == address }?.let { app.controller.connect(it) }
                // On a device that fits, or the app that opens now asks
                ACTION_START -> app.outsideStarts.start(workflowId, madeFor = null)
            }
        }
        return action == ACTION_VOICE
    }
}
