package sunny.app.sb.vapo.desktop

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.AppNotices
import sunny.app.sb.vapo.app.Backup
import sunny.app.sb.vapo.app.BackupSource
import sunny.app.sb.vapo.app.BackupWork
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.HistorySync
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.app.timedWork
import sunny.app.sb.vapo.app.rememberDevices
import sunny.app.sb.vapo.desktop.ble.BleHelperProcess
import sunny.app.sb.vapo.desktop.ble.BleHelperSupervisor
import sunny.app.sb.vapo.desktop.ble.NoBluetooth
import sunny.app.sb.vapo.desktop.ble.WindowsBlePlatform
import sunny.app.sb.vapo.desktop.windows.WindowsSystem
import sunny.app.sb.vapo.desktop.windows.isWindows
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.history.SessionRecorder
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.i18n.APP_NAME
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.settings.ControlTab
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.settings.deviceLabel
import sunny.app.sb.vapo.settings.manualPumpLimitMs
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.sim.knownOrDemo
import sunny.app.sb.vapo.storage.DamagedFiles
import sunny.app.sb.vapo.storage.FileTextStore
import sunny.app.sb.vapo.storage.StorageProblems
import sunny.app.sb.vapo.usage.UsageTracker
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.WorkflowRepository
import sunny.app.sb.vapo.workflow.trackWorkflowRuns

/**
 * All app-wide objects of the desktop app, wired like `VapoApplication` on Android but without the
 * Android-only parts (foreground service, widgets, quick tile, launcher shortcuts, voice input).
 * Notifications and the reminder tone come from [alerts] (tray toast, javax.sound), the automatic
 * backup writes into a plain folder ([autoBackup], inbox/vapo-app#116).
 *
 * Bluetooth goes through the .NET helper `VapoBleHelper.exe` ([WindowsBlePlatform], inbox/vapo-app#114).
 * Without the helper (not built yet, or no adapter) only the simulated demo devices answer, as in
 * part 1 (#113).
 *
 * @param dataDir folder for settings, workflows and history (JSON files, same format as on Android).
 * @param appVersion shown in the About dialog and stored with the usage statistics.
 * @param showWith shows the notifications instead of the tray icon (tests).
 */
class DesktopApp(dataDir: File, val appVersion: String, showWith: DesktopNotifier? = null) {
    private val dispatcher = AppDispatcher()

    /** App-wide scope on the Swing event thread (lives as long as the window), see [AppDispatcher]. */
    val scope = CoroutineScope(SupervisorJob() + dispatcher)

    /** Completed once settings, workflows and the history are loaded, or could not be read ([storageProblems]). */
    val ready = CompletableDeferred<Unit>()

    private val store = FileTextStore(dataDir)

    /** Damaged files set aside at start, told once in the app (inbox/vapo-app#100). */
    val damagedFiles = DamagedFiles(store)

    /** Failures to read or save the files, told once in the app (inbox/vapo-app#138). */
    val storageProblems = StorageProblems { what, cause -> systemLog.failure("Storage", what, cause) }

    val settings = SettingsRepository(store, scope, damagedFiles, storageProblems)

    // Example workflows are created on first start in the language active at that moment
    // (settings are loaded before the workflows, see start()).
    val workflows = WorkflowRepository(
        store, scope,
        defaults = { DefaultWorkflows.all(stringsFor(settings.settings.value.language)) },
        damaged = damagedFiles,
        problems = storageProblems,
        onPc = true,
    )

    /** Stored sessions (temperature course + key figures). */
    val sessions = SessionRepository(
        store, scope, keepCurves = { settings.curveLimit }, damaged = damagedFiles, problems = storageProblems, onPc = true,
        coding = Dispatchers.Default,
    )

    private val helperLog = HelperLog()

    /** The BLE helper, null when its executable was not found (see [findBleHelper]) or Windows cannot start it. */
    private val helper: BleHelperSupervisor? = findBleHelper()?.let { exe ->
        try {
            BleHelperSupervisor(scope, startProcess = { events -> BleHelperProcess.start(exe, scope, events, helperLog::add) }, helperLog::add)
        } catch (e: IOException) {
            helperLog.add("BLE helper could not start: ${e.message}")
            null
        }
    }

    /** Whether real Bluetooth is available (the helper runs, or is about to run again). */
    val hasBluetooth: Boolean get() = helper?.usable?.value == true

    /**
     * Real Bluetooth plus the demo devices: as on Android they follow the setting and the guided tour.
     * Without the helper they are always on, because they are the only devices there are.
     */
    private val platform: DemoBlePlatform = DemoBlePlatform(helper?.let { WindowsBlePlatform(it, scope) } ?: NoBluetooth, scope) {
        !hasBluetooth || settings.settings.value.demoDevices || controller.tutorialActive.value
    }

    val controller: VapoController = VapoController(
        platform,
        scope,
        keepAliveEnabled = { settings.settings.value.keepAlive },
        recordStopOnHeaterOff = { settings.settings.value.recordStopOnHeaterOff },
        manualPumpLimitMs = { settings.settings.value.manualPumpLimitMs },
        // The hose mode only acts while its tab is chosen on the control page
        hoseSettings = { settings.settings.value.let { it.hose.copy(enabled = it.controlTab == ControlTab.Hose) } },
        recordLongPauseAsTapSec = { settings.settings.value.let { if (it.recordLongPauseAsTap) it.recordLongPauseSec else null } },
        runLogEnabled = { settings.settings.value.history.runLog },
        safetySettings = { settings.settings.value.safety },
    )

    /** Usage statistics (inbox/vapo-app#3), only while the setting is on and not during the guided tour. */
    val usage = UsageTracker(
        store, scope,
        enabled = { settings.settings.value.usageLog && !controller.tutorialActive.value },
        appVersion = appVersion,
        damaged = damagedFiles,
        problems = storageProblems,
    )

    /** Records the session of the connected device, with its own name. */
    val sessionRecorder = SessionRecorder(controller, sessions, scope, label = { device ->
        settings.settings.value.deviceLabel(device.address, device.model, stringsFor(settings.settings.value.language))
    })

    /** Toasts through the Windows tray icon (nothing without a system tray). */
    val notifier = TrayNotifier(APP_NAME)

    /** Notifications and the reminder while a workflow waits, the runtime part of `VapoService` on Android. */
    val alerts = DesktopAlerts(showWith ?: notifier, SineTone, settings = { settings.settings.value })

    /** What the settings page "Notifications" switches on (inbox/vapo-app#148). */
    private val notices = AppNotices(controller, settings.settings, sessions.summaries, settings::update, System::currentTimeMillis)

    /** Creates and restores full backups (inbox/vapo-app#139). */
    val backupWork = BackupWork(BackupSource.Desktop, store, scope, settings, workflows, sessions, usage, storageProblems, report = controller::report)

    /** The automatic backup into a folder on the PC. */
    val autoBackup = DesktopAutoBackup(
        scope, ready, settings,
        createBackup = { now, current ->
            Backup.create(now, current, workflows.workflows.value, sessions, workflows.deleted.value, BackupSource.Desktop, usage.stats.value)
        },
        report = controller::report,
        sync = HistorySync(
            BackupSource.Desktop, settings, workflows, sessions,
            runningId = { sessionRecorder.live.value?.id },
            copySuffix = { " (${stringsFor(settings.settings.value.language).deviceKind(it)})" },
            report = controller::report,
            io = Dispatchers.IO,
            clock = System::currentTimeMillis,
        ),
        tourActive = { controller.tutorialActive.value },
        dataComplete = { storageProblems.complete },
        restoring = backupWork.restoring,
        runningId = { sessionRecorder.live.value?.id },
    )

    /**
     * Loads everything in the same order as on Android, then starts the background work. A file that cannot be
     * read stops nothing here: its repository then never writes it and tells [storageProblems].
     */
    fun start() {
        scope.launch { helperLog.showIn(controller.bleLog) }
        scope.launch {
            controller.activeDevice.filterNotNull().collect { device ->
                if (!hasBluetooth && !DemoBlePlatform.isDemo(device.address))
                    controller.report(AppMessage.BluetoothUnavailable)
            }
        }
        helper?.let { h -> scope.launch { h.usable.first { !it }; controller.report(AppMessage.BluetoothUnavailable) } }
        scope.launch {
            damagedFiles.load()
            settings.load()
            usage.load()
            settings.onChanged = usage::settingsChanged
            workflows.load()
            sessions.load()
            backupWork.resume()
            sessionRecorder.start()
            ready.complete(Unit)
            launch { controller.rememberDevices(settings) }
            autoBackup.start(sessionRecorder.finished)
            launch {
                alerts.follow(
                    controller.safety.events,
                    controller.owedOff.events,
                    controller.workflowRunner.state.map { (it as? RunState.Running)?.waitingForTap == true },
                )
            }
            launch { alerts.followNotices(notices.follow()) }
            if (isWindows)
                launch { followKeepAwake(controller.timedWork(), WindowsSystem::setAwake) }
            trackWorkflowRuns(controller.workflowRunner, workflows, skip = { controller.tutorialActive.value })
            // A lowered curve limit applies right away, not only with the next session
            launch {
                settings.curveLimitChanges.collect { sessions.trimCurves() }
            }
        }
    }

    /** What to do before the window closes, see [AppCloser]. */
    val closeWork: CloseWork = object : CloseWork {
        /** The device that was active before [switchOff] disconnected it, null = none was. */
        private var lastDevice: FoundDevice? = null

        override val heaterStaysOn: Boolean get() = controller.heaterStaysOn
        override val notConfirmed: Set<SwitchPart> get() = controller.owedOff.open.value.map { it.part }.toSet()

        override suspend fun switchOff(heaterOff: Boolean) {
            alerts.closing = true
            lastDevice = controller.activeDevice.value?.let { FoundDevice(it.address, it.name, rssi = 0, it.model) }
            if (!controller.shutdown(heaterOff))
                systemLog.note("Closing", "Switching off and disconnecting was not done in time", warning = true)
        }

        override fun comeBack() {
            alerts.closing = false
            // The device that still has to go off; it can have been disconnected before the window was closed
            val owed = controller.owedOff.open.value.firstOrNull()?.address
            val device = lastDevice?.takeIf { owed == null || it.address == owed }
                ?: settings.settings.value.knownOrDemo(owed)?.let { FoundDevice(it.address, it.name, rssi = 0, it.model) }
            device?.let(controller::connect)
        }

        override suspend fun save() {
            sessionRecorder.close()
            usage.background()
            // All of them, also when one cannot be written
            listOf(settings.flush(), workflows.flush(), sessions.flush(), usage.flush())
        }

        override suspend fun backUp() = autoBackup.runOnClose()

        override fun withoutWindow() {
            notifier.muted = true
            dispatcher.leaveEventThread()
        }

        override suspend fun release() = withContext(Dispatchers.IO) { close() }
    }

    /** Ends the BLE helper (it disconnects every device first) and removes the tray icon. Blocks for up to 2 s. */
    fun close() {
        notifier.close()
        helper?.close()
    }
}

/**
 * Where `VapoBleHelper.exe` is: `-Dvapo.bleHelper=<path>`, else beside the installed app (Compose puts
 * app resources into the folder named by `compose.application.resources.dir`). Null when not found.
 */
private fun findBleHelper(): File? {
    val candidates = listOfNotNull(
        System.getProperty("vapo.bleHelper"),
        System.getProperty("compose.application.resources.dir")?.let { File(it, "VapoBleHelper.exe").path },
    )
    return candidates.map(::File).firstOrNull { it.isFile }

}
