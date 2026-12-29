package sunny.app.sb.vapo

import androidx.core.net.toUri
import sunny.app.sb.vapo.settings.keepsOn
import sunny.app.sb.vapo.settings.screenOnMode
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.speech.RecognizerIntent
import java.util.Locale
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.app.AppMessage
import sunny.app.sb.vapo.app.AutoBackup
import sunny.app.sb.vapo.app.BackupSource
import sunny.app.sb.vapo.app.runVoice
import sunny.app.sb.vapo.i18n.AppLanguage
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import android.view.WindowManager
import sunny.app.sb.vapo.ble.ConnectionState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.settings.ThemeSettings
import sunny.app.sb.vapo.service.VapoService
import sunny.app.sb.vapo.ui.HistorySyncActions
import sunny.app.sb.vapo.ui.VapoApp
import sunny.app.sb.vapo.ui.VapoTheme

/**
 * The only activity. It only takes care of the Android prerequisites, namely the Bluetooth
 * permission and Bluetooth being switched on, and then shows the shared UI [VapoApp].
 * When returning to the app (ON_RESUME) both are checked again, e.g. after something was changed
 * in the system settings.
 */
class MainActivity : ComponentActivity() {

    /** Share, save, open and scan workflows (registers its launchers now, before onCreate). */
    private val workflowTransfer = AndroidWorkflowTransfer(this)

    /**
     * What the speech recognition heard goes straight to the controller, never to a callback of the page that asked:
     * when the phone is turned meanwhile, the answer comes to a new activity (inbox/vapo-app#145).
     */
    private val speechLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (heard == null || result.resultCode != RESULT_OK)
            return@registerForActivityResult
        val app = application as VapoApplication
        app.appScope.launch {
            // The whole app may be new as well: a command can name a workflow
            app.ready.await()
            app.controller.runVoice(heard, app.workflows.workflows.value, app.settings.settings.value)
        }
    }

    /** Starts the system speech recognition in the app language. */
    private fun listen() {
        val app = application as VapoApplication
        val language = when (app.settings.settings.value.language) {
            AppLanguage.German -> "de-DE"
            AppLanguage.English -> "en-US"
            AppLanguage.System -> Locale.getDefault().toLanguageTag()
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        try {
            speechLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            app.controller.report(AppMessage.VoiceUnavailable)
        }
    }

    /** Asks the launcher to place one of the widgets (the launcher shows its own confirmation). */
    private fun pinWidget(favorites: Boolean, address: String?) {
        val manager = getSystemService(android.appwidget.AppWidgetManager::class.java)
        val provider = if (favorites) sunny.app.sb.vapo.widget.FavoritesWidgetProvider::class.java
        else sunny.app.sb.vapo.widget.ControlWidgetProvider::class.java
        if (!manager.isRequestPinAppWidgetSupported)
            return
        // The launcher reports the new widget id to this receiver, which binds it to the device
        val callback = android.app.PendingIntent.getBroadcast(
            this,
            (address ?: "active").hashCode() + if (favorites) 1 else 0,
            Intent(this, sunny.app.sb.vapo.widget.WidgetPinReceiver::class.java)
                .putExtra(sunny.app.sb.vapo.widget.WidgetPinReceiver.EXTRA_ADDRESS, address),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE,
        )
        manager.requestPinAppWidget(android.content.ComponentName(this, provider), null, callback)
    }

    /**
     * Settings preview of the safety limits (#11): the warning notification with the current
     * settings, as it would appear after the warning time without operation.
     */
    private fun trySafetyWarning() {
        val settings = (application as VapoApplication).settings.settings.value
        val safety = settings.safety
        val s = stringsFor(settings.language)
        sunny.app.sb.vapo.service.ControlNotification.createChannels(this, s)
        val grace = safety.heatOffGraceMin.takeIf { safety.heatOffAfterWarn }
        sunny.app.sb.vapo.service.ControlNotification.showSafetyWarning(this, s, safety.heatWarnMin, grace)
    }

    /**
     * Asks the system to add the quick settings tile (Android 13+): the system shows its own
     * "add tile?" dialog, so the user does not have to search the tile in the editor.
     */
    @androidx.annotation.RequiresApi(33)
    private fun addQuickTile() {
        val manager = getSystemService(android.app.StatusBarManager::class.java) ?: return
        manager.requestAddTileService(
            android.content.ComponentName(this, sunny.app.sb.vapo.tile.HeaterTileService::class.java),
            getString(R.string.tile_heater_name),
            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_w_heat),
            mainExecutor,
        ) { result ->
            // Already added: say so, as the system shows nothing in that case
            if (result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED)
                (application as VapoApplication).controller.report(sunny.app.sb.vapo.app.AppMessage.TileAlreadyAdded)
        }
    }

    /**
     * A shared or opened workflow file goes to the import dialog. Launcher shortcut actions are not
     * executed here: this activity is exported, so every app could send them (inbox/vapo-app#84);
     * [ShortcutActivity] executes them. An intent replayed from the recent apps (the system
     * delivers the original one again after the activity was finished) is not handled twice.
     */
    private fun handleIntent(intent: Intent?) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0)
            return
        workflowTransfer.handle(intent)
    }

    /** Screen time of the usage statistics runs only while the app is visible. */
    override fun onStart() {
        super.onStart()
        (application as VapoApplication).usage.foreground()
        // The user may have switched 12/24 h in the system settings meanwhile (inbox/vapo-app#50)
        sunny.app.sb.vapo.i18n.TimeFormat.use24Hour = android.text.format.DateFormat.is24HourFormat(this)
        // The PC may have written a new backup meanwhile (inbox/vapo-app#123)
        (application as VapoApplication).autoBackup.foreground()
        (application as VapoApplication).outsideStarts.dropOldQuestion()
    }

    override fun onStop() {
        (application as VapoApplication).usage.background()
        // Leaving the app is the moment the day's changes are complete for now
        (application as VapoApplication).autoBackup.trigger("background")
        super.onStop()
    }

    /** Folder picker of the automatic backup (#4): keeps the access and stores the folder. */
    private val backupFolderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        tree ?: return@registerForActivityResult
        val app = application as VapoApplication
        runCatching { sunny.app.sb.vapo.backup.AutoBackupRunner.takePermission(this, tree) }
            .onFailure { app.controller.report(sunny.app.sb.vapo.app.AppMessage.AutoBackupFailed(it.message ?: "permission")) }
            .onSuccess {
                val name = sunny.app.sb.vapo.backup.AutoBackupRunner.folderName(this, tree)
                val previous = app.settings.settings.value.autoBackup.folderUri
                app.settings.update { old -> old.copy(autoBackup = old.autoBackup.withFolder(tree.toString(), name, System.currentTimeMillis())) }
                if (previous != null && previous != tree.toString())
                    sunny.app.sb.vapo.backup.AutoBackupRunner.releasePermission(this, previous)
            }
    }

    /** Opens the folder picker, at the folder chosen before if there is one. */
    private fun chooseBackupFolder() {
        val previous = (application as VapoApplication).settings.settings.value.autoBackup.folderUri
        // The picker starts in the old folder only with a document URI, not with the stored tree URI
        val start = AutoBackup.pickerStart(previous) { tree ->
            val uri = tree.toUri()
            DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))?.toString()
        }
        backupFolderLauncher.launch(start?.toUri())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private val permissions = arrayOf(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as VapoApplication
        // Only a fresh start carries the file; a recreation (rotation) must not repeat it
        if (savedInstanceState == null) {
            // No "save as" dialog can answer to a new activity, one that never answered must not block the next
            app.pendingSave = null
            handleIntent(intent)
        }

        setContent {
            var granted by remember { mutableStateOf(hasPermissions()) }
            // Follows the adapter broadcasts: the gate lifts as soon as Bluetooth reports "on", also when
            // that happens a moment after the system dialog returned (issue #10)
            val btEnabled by app.blePlatform.bluetoothOn.collectAsState()

            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                granted = hasPermissions()
                app.blePlatform.refreshBluetoothState()
            }

            val permissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) { granted = hasPermissions() }

            val enableBtLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) { app.blePlatform.refreshBluetoothState() }

            // Keeps the open page and unsaved edits while a gate below replaces the app for a moment
            val appState = rememberSaveableStateHolder()

            KeepScreenOnWhileConnected(app)
            StartServiceWhileConnected(app)
            val settings by app.settings.settings.collectAsState()
            SystemBarIcons(settings.theme)
            val s = stringsFor(settings.language)
            val workflowList by app.workflows.workflows.collectAsState()
            val voiceRequested by app.voiceRequested.collectAsState()
            LaunchedEffect(settings.launcherShortcuts, settings.voiceControl, settings.language, settings.knownDevices, workflowList) {
                LauncherShortcuts.update(this@MainActivity, settings, workflowList)
            }

            when {
                !granted -> Gate(settings.theme, s.permissionText, s.grantPermission) {
                    permissionLauncher.launch(permissions)
                }

                !btEnabled -> Gate(settings.theme, s.bluetoothOff, s.enableBluetooth) {
                    enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                }

                // Insets (status bar/navigation bar) are handled by the Scaffold in VapoApp itself
                else -> {
                    AskForNotificationsOnce()
                    appState.SaveableStateProvider("app") {
                        VapoApp(
                            outsideStarts = app.outsideStarts,
                        controller = app.controller,
                        workflows = app.workflows,
                        settingsRepo = app.settings,
                        dynamicColors = { dark ->
                            if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
                        },
                        backHandler = { enabled, onBack -> BackHandler(enabled, onBack) },
                        appVersion = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(),
                        installSource = installSource(),
                        voiceInput = ::listen,
                        voiceRequested = voiceRequested,
                        pinWidget = ::pinWidget,
                        workflowTransfer = workflowTransfer,
                        backupWork = app.backupWork,
                        tryReminder = { sunny.app.sb.vapo.service.ReminderTone.play(this) },
                        trySafetyWarning = ::trySafetyWarning,
                        chooseBackupFolder = ::chooseBackupFolder,
                        backupNow = { (application as VapoApplication).autoBackup.backupNow() },
                        historySync = remember { HistorySyncActions(BackupSource.Desktop) { (application as VapoApplication).autoBackup.syncNow() } },
                        addQuickTile = if (Build.VERSION.SDK_INT >= 33) ::addQuickTile else null,
                        heatProgressNotification = Build.VERSION.SDK_INT >= 36,
                        sessionRecorder = app.sessionRecorder,
                        sessions = app.sessions,
                        widgetColors = { st -> sunny.app.sb.vapo.widget.VapoWidgets.colors(this, st) },
                        placedWidgets = { sunny.app.sb.vapo.widget.VapoWidgets.placed(this) },
                        usage = app.usage,
                        damagedFiles = app.damagedFiles,
                        storageProblems = app.storageProblems,
                        devTools = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
                        onVoiceRequestHandle = { app.voiceRequested.value = false },
                        )
                    }
                }
            }
        }
    }

    /**
     * Keeps the display on by the screen mode (⚙ → Controls, or the sun on the control page): while
     * a device is connected, or only while its heater or pump is on or a workflow runs.
     */
    @Composable
    private fun KeepScreenOnWhileConnected(app: VapoApplication) {
        val settings by app.settings.settings.collectAsState()
        val device by app.controller.activeDevice.collectAsState()
        val conn = device?.connectionState?.collectAsState()?.value
        val deviceState = device?.state?.collectAsState()?.value
        val heaterOn = deviceState?.heaterOn == true
        val pumpOn = deviceState?.pumpOn == true
        val running = app.controller.workflowRunner.state.collectAsState().value is sunny.app.sb.vapo.workflow.RunState.Running
        val connected = conn == ConnectionState.Connected
        val keepOn = settings.screenOnMode.keepsOn(connected, heaterOn, pumpOn, running)
        LaunchedEffect(keepOn) {
            if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    /**
     * Starts the background service as soon as a device is connected. Done from the activity because
     * Android only allows starting a foreground service while the app is in the foreground; the
     * service stops itself when the user disconnects or the device stays unreachable for the
     * reconnect grace time (see VapoService).
     */
    @Composable
    private fun StartServiceWhileConnected(app: VapoApplication) {
        val device by app.controller.activeDevice.collectAsState()
        val conn = device?.connectionState?.collectAsState()?.value
        LaunchedEffect(conn) {
            if (conn == ConnectionState.Connected) VapoService.start(this@MainActivity)
        }
    }

    /**
     * Android 13+: asks once per app start for the notification permission. Not required: without it
     * the app works, only the control notification is not shown.
     */
    @Composable
    private fun AskForNotificationsOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        var asked by rememberSaveable { mutableStateOf(false) }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        LaunchedEffect(Unit) {
            val granted = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted && !asked) {
                asked = true
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun hasPermissions() = permissions.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }
}

/** Notice page with one action (request permission / switch Bluetooth on), in the user's theme. */
@Composable
@Suppress("MagicNumber") // dp values of the layout
private fun Gate(theme: ThemeSettings, text: String, button: String, onClick: () -> Unit) {
    VapoTheme(theme) {
        // The color goes behind the system bars, the text does not
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(sunny.app.sb.vapo.i18n.APP_NAME, style = MaterialTheme.typography.headlineLarge)
                Text(text)
                Button(onClick = onClick) { Text(button) }
            }
        }
    }
}
