package sunny.app.sb.vapo

import android.app.Application
import java.io.File
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.widget.VapoWidgets
import sunny.app.sb.vapo.app.ShortcutTarget
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.rememberDevices
import sunny.app.sb.vapo.app.reportShortcutUsage
import sunny.app.sb.vapo.backup.deletePreparedFiles
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.settings.manualPumpLimitMs
import sunny.app.sb.vapo.ble.AndroidBlePlatform
import sunny.app.sb.vapo.ble.format
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.settings.deviceLabel
import sunny.app.sb.vapo.workflow.trackWorkflowRuns
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.storage.FileTextStore
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.WorkflowRepository

/** How long the control notification shows the hint to unlock the phone. */
private const val UNLOCK_HINT_MS = 4_000L

/**
 * Holds all app-wide objects. They live as long as the app process and therefore survive screen
 * rotations and activity restarts (running connections and workflows are kept).
 * Deliberately without a DI framework as long as the number of objects stays small.
 */
class VapoApplication : Application() {
    /** App-wide scope (lives as long as the process). */
    val appScope = MainScope()

    /**
     * Completed once settings, workflows and the history are loaded (a cold start by a shortcut
     * waits for it, and so does every automatic backup). Also when a file could not be read: then
     * [storageProblems] says so and that data is missing.
     */
    val ready = kotlinx.coroutines.CompletableDeferred<Unit>()

    /**
     * A voice command was requested by the launcher shortcut ([ShortcutActivity]); the UI starts
     * listening once it is ready and clears it. Process state instead of an intent extra, because
     * every app could set an extra on the exported [MainActivity] (inbox/vapo-app#84).
     */
    val voiceRequested = kotlinx.coroutines.flow.MutableStateFlow(false)

    /**
     * True for a few seconds after a heating button was refused because the phone is locked; the
     * control notification then says so (inbox/vapo-app#87).
     */
    val unlockHint: kotlinx.coroutines.flow.StateFlow<Boolean> get() = _unlockHint
    private val _unlockHint = kotlinx.coroutines.flow.MutableStateFlow(false)
    private var unlockHintJob: kotlinx.coroutines.Job? = null

    /** Shows [unlockHint]; another refused tap starts its time anew. */
    fun showUnlockHint() {
        unlockHintJob?.cancel()
        unlockHintJob = appScope.launch {
            _unlockHint.value = true
            kotlinx.coroutines.delay(UNLOCK_HINT_MS)
            _unlockHint.value = false
        }
    }

    val blePlatform by lazy { AndroidBlePlatform(this) }

    /** Real Bluetooth plus (switchable) the simulated demo devices; the guided tour lists them as well (#18). */
    private val platformWithDemo by lazy {
        DemoBlePlatform(blePlatform, appScope) { settings.settings.value.demoDevices || controller.tutorialActive.value }
    }
    // Typed explicitly: the demo platform above reads it back (tour), which inference cannot untangle
    val controller: VapoController by lazy {
        VapoController(
            platformWithDemo,
            appScope,
            keepAliveEnabled = { settings.settings.value.keepAlive },
            recordStopOnHeaterOff = { settings.settings.value.recordStopOnHeaterOff },
            manualPumpLimitMs = { settings.settings.value.manualPumpLimitMs },
            // The hose mode only acts while its tab is chosen on the control page
            hoseSettings = { settings.settings.value.let { it.hose.copy(enabled = it.controlTab == sunny.app.sb.vapo.settings.ControlTab.Hose) } },
            recordLongPauseAsTapSec = { settings.settings.value.let { if (it.recordLongPauseAsTap) it.recordLongPauseSec else null } },
            runLogEnabled = { settings.settings.value.history.runLog },
            safetySettings = { settings.settings.value.safety },
        ).also { c ->
            // A debug build mirrors the BLE log into logcat: `adb logcat -s VapoBle` shows the traffic on the PC.
            // Tested as a constant, so the release build does not even contain it (inbox/vapo-app#143).
            if (BuildConfig.DEBUG)
                c.bleLog.mirror = { entry -> systemLog.detail("VapoBle") { entry.format() } }
        }
    }

    /** Workflows and settings as JSON under /data/data/sunny.app.sb.vapo/files/data. */
    private val store by lazy { FileTextStore(File(filesDir, "data")) }

    /** Damaged files set aside at start, told once in the app (inbox/vapo-app#100). */
    val damagedFiles by lazy { sunny.app.sb.vapo.storage.DamagedFiles(store) }

    /** Failures to read or save the files, told once in the app (inbox/vapo-app#138). */
    val storageProblems = sunny.app.sb.vapo.storage.StorageProblems { what, cause -> systemLog.failure("VapoStorage", what, cause) }

    // Example workflows are created on first start in the language active at that moment
    // (settings are loaded before the workflows, see onCreate).
    val workflows by lazy {
        WorkflowRepository(
            store, appScope,
            defaults = { DefaultWorkflows.all(stringsFor(settings.settings.value.language)) },
            damaged = damagedFiles,
            problems = storageProblems,
        )
    }
    val settings by lazy { SettingsRepository(store, appScope, damagedFiles, storageProblems) }

    /**
     * Usage statistics (screens, actions, changed settings) for later UI work, inbox/vapo-app#3.
     * Counts only while the setting is on; leaves the app only when the user copies it or in a backup.
     */
    val usage by lazy {
        sunny.app.sb.vapo.usage.UsageTracker(
            store, appScope,
            // A guided tour on the demo device is no real use (#18)
            enabled = { settings.settings.value.usageLog && !controller.tutorialActive.value },
            appVersion = runCatching { packageManager.getPackageInfo(packageName, 0).versionName.orEmpty() }.getOrDefault(""),
            damaged = damagedFiles,
            problems = storageProblems,
        )
    }

    /** Stored sessions (temperature course + key figures). */
    val sessions by lazy {
        sunny.app.sb.vapo.history.SessionRepository(
            store, appScope, keepCurves = { settings.curveLimit }, damaged = damagedFiles, problems = storageProblems,
            coding = kotlinx.coroutines.Dispatchers.Default,
        ).also { repo ->
            // A lowered curve limit applies right away, not only with the next session
            appScope.launch {
                settings.curveLimitChanges.collect { repo.trimCurves() }
            }
        }
    }

    /** Creates and restores full backups, also while no activity is there (inbox/vapo-app#139). */
    val backupWork by lazy {
        sunny.app.sb.vapo.app.BackupWork(sunny.app.sb.vapo.app.BackupSource.Phone, store, appScope, settings, workflows, sessions, usage, storageProblems, report = controller::report)
    }

    /** The file the open "save as" dialog is for; here because the activity may be created anew behind the dialog. */
    var pendingSave: PendingSave? = null

    /** Daily backup into a chosen folder (inbox/vapo-app#4), off by default. */
    val autoBackup by lazy { sunny.app.sb.vapo.backup.AutoBackupRunner(this) }

    /** Workflow starts from widgets and app icon shortcuts, on a device that fits (inbox/vapo-app#148). */
    val outsideStarts by lazy {
        sunny.app.sb.vapo.app.OutsideStarts(
            controller, appScope, { settings.settings.value }, workflows::get,
            // "Not started, go on in the app" leads to the question: without it there is nothing to go on with
            onQuestionClosed = { sunny.app.sb.vapo.service.ControlNotification.run { cancelEvent(this@VapoApplication, EVENT_START_ID) } },
        )
    }

    /** The short notifications of the settings page "Notifications"; the service shows them. */
    val notices by lazy {
        sunny.app.sb.vapo.app.AppNotices(controller, settings.settings, sessions.summaries, settings::update, System::currentTimeMillis)
    }

    /** Records the session of the connected device, with its own name. */
    val sessionRecorder by lazy {
        sunny.app.sb.vapo.history.SessionRecorder(controller, sessions, appScope, label = { d ->
            settings.settings.value.deviceLabel(d.address, d.model, stringsFor(settings.settings.value.language))
        })
    }

    /**
     * Redraws the home screen widgets whenever something they show changes: device, connection,
     * temperatures, running workflow, workflows or settings. At most about once per second.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun keepWidgetsCurrent() {
        val deviceFlow = controller.activeDevice.flatMapLatest { d ->
            if (d == null) flowOf(null) else combine(d.connectionState, d.state) { c, st -> c to st }
        }
        combine(settings.settings, workflows.workflows, controller.workflowRunner.state, deviceFlow) { _, _, _, _ -> Unit }
            .conflate()
            .collect {
                VapoWidgets.updateAll(this)
                delay(1_000)
            }
    }

    /**
     * Tells the launcher which shortcut actions are used (inbox/vapo-app#89), so it can rank them:
     * a newly active device and a started workflow, whether started by a shortcut or in the app
     * ([sunny.app.sb.vapo.app.reportShortcutUsage]). Only while the shortcuts are switched on and
     * not during the guided tour; the voice shortcut is reported by [ShortcutActivity].
     */
    private fun reportShortcutUsage() {
        appScope.reportShortcutUsage(
            activeAddress = controller.activeDevice.map { it?.address },
            runningWorkflowId = controller.workflowRunner.state.map { (it as? RunState.Running)?.workflow?.id },
        ) { target -> reportShortcutUsed(target) }
    }

    /** Reports the use of shortcut [target] while the launcher shortcuts are on (failures ignored). */
    fun reportShortcutUsed(target: ShortcutTarget) {
        if (!settings.settings.value.launcherShortcuts || controller.tutorialActive.value)
            return
        runCatching { androidx.core.content.pm.ShortcutManagerCompat.reportShortcutUsed(this, target.id) }
    }

    override fun onCreate() {
        super.onCreate()
        deletePreparedFiles(this)
        // Clock times follow the phone's 12/24 h setting (also for the service's notifications)
        sunny.app.sb.vapo.i18n.TimeFormat.use24Hour = android.text.format.DateFormat.is24HourFormat(this)
        appScope.launch {
            damagedFiles.load()
            settings.load()
            usage.load()
            settings.onChanged = usage::settingsChanged
            workflows.load()
            sessions.load()
            backupWork.resume()
            sessionRecorder.start()
            ready.complete(Unit)
            appScope.launch { controller.rememberDevices(settings) }
            appScope.trackWorkflowRuns(controller.workflowRunner, workflows, skip = { controller.tutorialActive.value })
            appScope.launch { keepWidgetsCurrent() }
            reportShortcutUsage()
            autoBackup.start()
        }
    }
}
