package sunny.app.sb.vapo.service

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.VapoApplication
import sunny.app.sb.vapo.app.buildControlStatus
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.i18n.APP_NAME
import sunny.app.sb.vapo.app.AppNotice
import sunny.app.sb.vapo.app.SafetyEvent
import sunny.app.sb.vapo.app.timedWork
import sunny.app.sb.vapo.app.ServiceDecision
import sunny.app.sb.vapo.app.ServiceLifetime
import sunny.app.sb.vapo.app.ControlStatus
import sunny.app.sb.vapo.app.HeatProgress
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.deviceLabel
import sunny.app.sb.vapo.sim.knownOrDemo
import sunny.app.sb.vapo.app.HeatProgressTracker
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.systemLog
import sunny.app.sb.vapo.workflow.RecorderState
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.logFailure
import sunny.app.sb.vapo.settings.WAIT_REMINDER_RANGE_SEC

/**
 * Foreground service while a device is connected or being reconnected.
 *
 * Why: without it Android may stop the app process in the background or with the display off, and
 * with it the BLE connection, running workflows and the keep-alive. The service itself holds no
 * logic; everything stays in the app-wide controller. It only keeps the process alive and shows the
 * control notification ([ControlNotification]), which follows the device state.
 *
 * Lifecycle: started by `MainActivity` when a device connects (from the foreground, as Android
 * requires), or by the quick settings tile and widget taps, which Android allows to start it from
 * the background. It stops itself when the user disconnects (no active device). While the controller
 * reconnects after a lost connection it stays up, with the wake lock held, so the retry loop and the
 * safety watch (#11) keep running with the screen off, but at most [ServiceLifetime.RECONNECT_GRACE_MS]
 * without a connection (inbox/vapo-app#86, see [ServiceLifetime]).
 */
class VapoService : Service() {
    private val scope = MainScope()
    private var job: Job? = null

    /** Heating time of the current session, for the counting island on HyperOS. */
    private var heatingSince: Long? = null

    /** Where heating started, for the optional heating bar in the notification (#40). */
    private val heatProgress = HeatProgressTracker()
    private var heatingFrozen = 0L

    private var eventsJob: Job? = null

    /** Id of this connection's control notification (see ControlNotification.nextId). */
    private val notificationId = ControlNotification.nextId()
    private var wakeJob: Job? = null
    private var safetyJob: Job? = null

    /** True while the service waits for a reconnect within the grace time (see [followLifetime]). */
    private val reconnecting = MutableStateFlow(false)

    /** Keeps the CPU awake while something runs on time (see [followTimedWork]). */
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as VapoApplication
        // Android requires startForeground() within a few seconds of startForegroundService()
        try {
            ServiceCompat.startForeground(this, notificationId, render(app), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: RuntimeException) {
            systemLog.failure(TAG, "Could not start in the foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (job == null) job = scope.launch { follow(app) }
        if (eventsJob == null) eventsJob = scope.launch {
            launch { followWaitReminder(app) }
            app.notices.follow().collect(::show)
        }
        if (wakeJob == null) wakeJob = scope.launch { followTimedWork(app) }
        if (safetyJob == null) safetyJob = scope.launch {
            launch { followSwitchOffs(app) }
            followSafety(app)
        }
        // Not sticky: after the process died there is no connection to show anyway
        return START_NOT_STICKY
    }

    /** Follows the active device: its notification and how long the service stays (see [followLifetime]). */
    private suspend fun follow(app: VapoApplication) {
        app.controller.activeDevice.collectLatest { device ->
            if (device == null) {
                reconnecting.value = false
                stop()
                return@collectLatest
            }
            coroutineScope {
                launch { followLifetime(app, device) }
                followNotification(app, device)
            }
        }
    }

    /**
     * Stops the service once [device] has been without a connection for the grace time of
     * [ServiceLifetime], and marks the time before as [reconnecting] for the wake lock. Measured with
     * [SystemClock.elapsedRealtime], which keeps counting while the CPU sleeps.
     */
    private suspend fun followLifetime(app: VapoApplication, device: Vaporizer) {
        val lifetime = ServiceLifetime()
        // collectLatest: every change of the connection cancels the wait and decides anew
        device.connectionState.collectLatest { conn ->
            while (true) {
                val active = app.controller.activeDevice.value === device
                when (val decision = lifetime.update(active, conn, SystemClock.elapsedRealtime())) {
                    ServiceDecision.Keep -> {
                        reconnecting.value = false
                        return@collectLatest
                    }
                    ServiceDecision.Stop -> {
                        systemLog.note(TAG, "No connection within the grace time: stopping")
                        reconnecting.value = false
                        stop()
                        return@collectLatest
                    }
                    is ServiceDecision.Reconnecting -> {
                        reconnecting.value = true
                        delay((decision.stopAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(1L))
                    }
                }
            }
        }
    }

    /** What one update of the control notification needs. */
    private data class NotificationInput(
        val status: ControlStatus,
        val settings: AppSettings,
        val progress: HeatProgress?,
        val connected: Boolean,
    )

    /**
     * Updates the notification on every relevant change, at most every [MIN_UPDATE_GAP_MS]. Without a
     * connection the last known device state is old: heating time and heating bar are then not fed,
     * and the status shows the connection and the next retry instead.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun followNotification(app: VapoApplication, device: Vaporizer) {
        val c = app.controller
        combine(
            device.connectionState.combine(c.retryInSec) { conn, retry -> conn to retry },
            device.state,
            c.workflowRunner.state,
            c.recorder.state,
            app.settings.settings,
        ) { (conn, retry), state, run, rec, settings ->
            val s = stringsFor(settings.language)
            val unit = TempUnit.resolve(settings.tempUnit, state.fahrenheit)
            val connected = conn == ConnectionState.Connected
            val progress = if (connected) {
                trackHeating(state.heaterOn)
                // Fed always, so the start is known when the bar is switched on while heating
                heatProgress.update(state.heaterOn, state.currentTemp, state.targetTemp, state.setpointReached)
            } else null
            val label = settings.deviceLabel(device.address, device.model, s)
            NotificationInput(buildControlStatus(device.model, conn, state, run, rec, s, unit, label, retry), settings, progress, connected)
        }
            .combine(app.unlockHint) { input, hint ->
                if (hint) input.copy(status = input.status.withUnlockHint(stringsFor(input.settings.language))) else input
            }
            .distinctUntilChanged()
            .conflate()
            .collect { input ->
                val settings = input.settings
                val s = stringsFor(settings.language)
                ControlNotification.createChannels(this, s)
                val glyph = BadgeBitmaps.glyphOf(settings.knownOrDemo(device.address), device.model)
                val bar = input.progress.takeIf { settings.heatProgressNotification }
                // No running heating time from an old state while the connection is gone
                val heating = input.connected && heatingSince != null
                val millis = if (input.connected) heatingMillis() else 0L
                val n = ControlNotification.build(this, input.status, s, settings.theme.primary, millis, heating, glyph, bar)
                logFailure("Control notification") { getSystemService(NotificationManager::class.java).notify(notificationId, n) }
                delay(MIN_UPDATE_GAP_MS)
            }
    }

    /** Warning and switch-off of the safety limits (#11) as a notification; "cleared" removes it. */
    private suspend fun followSafety(app: VapoApplication) {
        app.controller.safety.events.collect { event ->
            val s = stringsFor(app.settings.settings.value.language)
            when (event) {
                is SafetyEvent.Warn -> ControlNotification.showSafetyWarning(this, s, event.minutes, event.offInMin)
                is SafetyEvent.HeaterOff -> ControlNotification.showSafetyHeaterOff(this, s, event.workflow)
                SafetyEvent.Cleared -> ControlNotification.cancelEvent(this, ControlNotification.SAFETY_ID)
            }
        }
    }

    /** A pump or heater the device does not confirm as off (#134): nobody may be looking at the app then. */
    private suspend fun followSwitchOffs(app: VapoApplication) {
        app.controller.owedOff.events.collect { event ->
            ControlNotification.showSwitchOff(this, stringsFor(app.settings.settings.value.language), event)
        }
    }

    /** The optional short notifications (page "Notifications" of the settings), see [AppNotice]. */
    private fun show(notice: AppNotice) = when (notice) {
        is AppNotice.Ready -> ControlNotification.showReady(this, notice)
        is AppNotice.Maintenance -> ControlNotification.showMaintenance(this, notice)
        is AppNotice.RunEnded -> ControlNotification.showEvent(this, ControlNotification.EVENT_WORKFLOW_END_ID, notice.title, notice.text)
        is AppNotice.Hint -> ControlNotification.showEvent(this, ControlNotification.EVENT_HINT_ID, notice.title, notice.text)
        is AppNotice.ConnectionLost ->
            ControlNotification.showEvent(this, ControlNotification.EVENT_CONNECTION_LOST_ID, notice.title, notice.text)
    }

    /**
     * Reminder while a "wait for tap" step waits: right away, then every interval, until "continue"
     * (collectLatest cancels the loop as soon as the state changes).
     */
    private suspend fun followWaitReminder(app: VapoApplication) = app.controller.workflowRunner.state
        .map { (it as? RunState.Running)?.waitingForTap == true }
        .distinctUntilChanged()
        .collectLatest { waiting ->
            systemLog.note(TAG, "waiting for continue: $waiting")
            if (!waiting)
                ControlNotification.cancelEvent(this, ControlNotification.EVENT_REMINDER_ID)
            while (waiting) {
                val settings = app.settings.settings.value
                if (settings.waitReminder) {
                    ReminderTone.play(this)
                    if (settings.waitReminderWatch)
                        remindOnWatch(app)
                }
                delay(settings.waitReminderIntervalSec.coerceIn(WAIT_REMINDER_RANGE_SEC) * 1_000L)
            }
        }

    /**
     * The reminder as a short notification for the watch. Removed and posted anew each time: watch
     * apps pass on new notifications, not updates of an existing one.
     */
    private fun remindOnWatch(app: VapoApplication) {
        val s = stringsFor(app.settings.settings.value.language)
        val name = (app.controller.workflowRunner.state.value as? RunState.Running)?.workflow?.name ?: APP_NAME
        ControlNotification.cancelEvent(this, ControlNotification.EVENT_REMINDER_ID)
        ControlNotification.showEvent(this, ControlNotification.EVENT_REMINDER_ID, name, s.waitingForTap)
    }

    /** First notification, built synchronously from the current values. */
    private fun render(app: VapoApplication): android.app.Notification {
        val settings = app.settings.settings.value
        val s = stringsFor(settings.language)
        ControlNotification.createChannels(this, s)
        val device = app.controller.activeDevice.value
        val state = device?.state?.value ?: sunny.app.sb.vapo.device.VaporizerState()
        val unit = TempUnit.resolve(settings.tempUnit, state.fahrenheit)
        val conn = device?.connectionState?.value ?: ConnectionState.Connecting
        val connected = conn == ConnectionState.Connected
        if (connected)
            trackHeating(state.heaterOn)
        val status = buildControlStatus(
            device?.model ?: sunny.app.sb.vapo.device.DeviceModel.Unknown,
            conn,
            state,
            app.controller.workflowRunner.state.value,
            app.controller.recorder.state.value,
            s,
            unit,
            retryInSec = app.controller.retryInSec.value,
        )
        val glyph = device?.let { BadgeBitmaps.glyphOf(settings.knownOrDemo(it.address), it.model) }
        val millis = if (connected) heatingMillis() else 0L
        return ControlNotification.build(this, status, s, settings.theme.primary, millis, connected && heatingSince != null, glyph)
    }

    private fun trackHeating(heaterOn: Boolean) {
        val since = heatingSince
        if (heaterOn && since == null) {
            heatingSince = System.currentTimeMillis()
            heatingFrozen = 0L
        } else if (!heaterOn && since != null) {
            heatingFrozen = System.currentTimeMillis() - since
            heatingSince = null
        }
    }

    private fun heatingMillis(): Long = heatingSince?.let { System.currentTimeMillis() - it } ?: heatingFrozen

    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * Holds a partial wake lock while something runs on time: the [timedWork] of the controller, a recording, and the reconnect
     * within the grace time (inbox/vapo-app#86: the
     * retry pauses and the grace time itself must run with the screen off). With the screen off, Android may put the CPU to sleep between two BLE events
     * (the foreground service alone does not prevent that); a pump step would then only end when the
     * phone wakes up again, and a balloon could burst. Released as soon as nothing runs; the time
     * limit is a safety net against a forgotten lock.
     */
    private suspend fun followTimedWork(app: VapoApplication) {
        val c = app.controller
        combine(c.timedWork(), c.recorder.state, reconnecting) { work, rec, waiting ->
            work + setOfNotNull("recording".takeIf { rec is RecorderState.Recording }, "reconnect".takeIf { waiting })
        }.distinctUntilChanged().collect { work ->
            // Taken again whenever something new begins: its time limit must not run out in the middle of a pump step
            if (work.isEmpty())
                releaseWakeLock()
            else
                acquireWakeLock()
        }
    }

    private fun acquireWakeLock() {
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VapoControl:timedWork")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        lock.acquire(WAKE_LOCK_LIMIT_MS)
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
    }

    override fun onDestroy() {
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "VapoService"
        private const val MIN_UPDATE_GAP_MS = 1_000L

        /** Upper limit of one wake lock (longer than any sensible session). */
        private const val WAKE_LOCK_LIMIT_MS = 3 * 60 * 60 * 1_000L

        /**
         * Starts the service; must be called while the app is in the foreground (or from a tile or
         * widget tap). Returns false if Android refused the start (e.g.
         * `ForegroundServiceStartNotAllowedException` from the background), so the caller can fall back.
         */
        fun start(context: Context): Boolean =
            try {
                ContextCompat.startForegroundService(context, Intent(context, VapoService::class.java))
                true
            } catch (e: RuntimeException) {
                systemLog.failure(TAG, "Could not start the service", e)
                false
            }
    }
}
