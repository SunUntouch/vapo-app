package sunny.app.sb.vapo.manual

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import sunny.app.sb.vapo.app.BackupWork
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BleException
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.SessionRecorder
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.ControlTab
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.settings.ThemeMode
import sunny.app.sb.vapo.settings.deviceLabel
import sunny.app.sb.vapo.settings.manualPumpLimitMs
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.storage.StorageProblems
import sunny.app.sb.vapo.ui.CloseGuard
import sunny.app.sb.vapo.usage.UsageTracker
import sunny.app.sb.vapo.util.currentTimeMillis
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.WorkflowRepository

/**
 * The app's objects wired like in `VapoApplication`, but with in-memory storage, the demo devices
 * only, and every app coroutine on a virtual clock ([scheduler]): nothing runs until [advance] is
 * called, so the demo heater reaches the same temperature on every run.
 *
 * Wall-clock times (session dates, "last seen", log times) come from the fixed clock of the render
 * task (`vapo.fixedNow`), the virtual time is added on top so recorded sessions get a length.
 */
class ManualApp(val language: AppLanguage, private val themeMode: ThemeMode = ThemeMode.Dark) {
    val scheduler = TestCoroutineScheduler()
    val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
    val strings: Strings = stringsFor(language)

    /** Fixed "now" of the render task plus the virtual time that has passed. */
    val wallClock: () -> Long = { startedAt + scheduler.currentTime }
    private val startedAt = currentTimeMillis()

    val store = InMemoryTextStore()
    val settings = SettingsRepository(store, scope)
    val workflows = WorkflowRepository(store, scope, defaults = { DefaultWorkflows.all(strings) }, clock = wallClock)
    val sessions = SessionRepository(store, scope)

    /** No real Bluetooth: only the simulated devices answer. */
    private val noHardware = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
        }
        override fun connectionTo(address: String): BleConnection = error("no hardware on the render machine")
    }

    /** What the speech recognition "hears" when the microphone is tapped (voice control picture). */
    var heardVoice: String? = null

    /** While true, the demo devices do not answer (a device out of reach, for the "disconnected" picture). */
    var unreachable = false

    private val demo = DemoBlePlatform(noHardware, scope) { true }

    /** The connection the app opened last (for [dropConnection]). */
    private var lastConnection: BleConnection? = null

    /** Settings applied after the ones of [start] (the UI smoke test sets language-independent variants: °F). */
    var extraSettings: (AppSettings) -> AppSettings = { it }

    /** The demo devices, which can be made [unreachable]. */
    private val platform = object : BlePlatform by demo {
        override fun connectionTo(address: String): BleConnection {
            val simulated = demo.connectionTo(address)
            lastConnection = simulated
            return object : BleConnection by simulated {
                override suspend fun connect() {
                    if (unreachable)
                        throw BleException("out of reach")
                    simulated.connect()
                }
            }
        }
    }

    val controller: VapoController = VapoController(
        platform,
        scope,
        keepAliveEnabled = { settings.settings.value.keepAlive },
        recordStopOnHeaterOff = { settings.settings.value.recordStopOnHeaterOff },
        manualPumpLimitMs = { settings.settings.value.manualPumpLimitMs },
        hoseSettings = { settings.settings.value.let { it.hose.copy(enabled = it.controlTab == ControlTab.Hose) } },
        clock = { scheduler.currentTime },
        runLogEnabled = { settings.settings.value.history.runLog },
        safetySettings = { settings.settings.value.safety },
    )

    val sessionRecorder = SessionRecorder(controller, sessions, scope, label = { d ->
        settings.settings.value.deviceLabel(d.address, d.model, strings)
    }, clock = wallClock, elapsed = { scheduler.currentTime })

    val usage = UsageTracker(store, scope)

    /** Offers the page "Usage statistics" like on the phone; the pictures of the manual leave it out. */
    var usageShown by mutableStateOf(false)

    val backupWork = BackupWork(sunny.app.sb.vapo.app.BackupSource.Phone, store, scope, settings, workflows, sessions, usage, StorageProblems(), report = controller::report, clock = wallClock)

    /** What the desktop window asks before it closes. */
    val closeGuard = CloseGuard()

    /** Loads everything (examples, empty history) and applies the screenshot defaults. */
    fun start(configure: (AppSettings) -> AppSettings = { it }) {
        scope.launch {
            settings.load()
            settings.updateUncounted {
                extraSettings(configure(
                    it.copy(
                        language = language,
                        theme = it.theme.copy(mode = themeMode),
                        demoDevices = true,
                        // No offer of the guided tour (a fresh installation would get one)
                        tutorial = it.tutorial.copy(offerPending = false),
                        // Off by default; on so the run log and statistics pictures have content
                        history = it.history.copy(runLog = true),
                        usageLog = true,
                    )
                ))
            }
            usage.load()
            workflows.load()
            sessions.load()
            backupWork.resume()
            sessionRecorder.start()
        }
        scheduler.runCurrent()
    }

    /** Lets [ms] of virtual time pass for the app (demo devices, workflows, countdowns). */
    fun advance(ms: Long) {
        scheduler.advanceTimeBy(ms)
        scheduler.runCurrent()
    }

    /**
     * The connected device drops the connection on its own (out of reach) and stays [unreachable],
     * so the app's reconnect attempts fail.
     */
    fun dropConnection() {
        unreachable = true
        scope.launch { lastConnection?.disconnect() }
        scheduler.runCurrent()
    }

    fun close() = scope.cancel()

    companion object {
        val demoVolcano = FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid)
    }
}
