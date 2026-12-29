package sunny.app.sb.vapo.service

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import sunny.app.sb.vapo.MainActivity
import sunny.app.sb.vapo.R
import sunny.app.sb.vapo.VapoApplication
import sunny.app.sb.vapo.app.OutsideStarts
import sunny.app.sb.vapo.app.AppNotice
import sunny.app.sb.vapo.app.ControlMainAction
import sunny.app.sb.vapo.app.ControlStatus
import sunny.app.sb.vapo.app.HeatProgress
import sunny.app.sb.vapo.app.LockedAction
import sunny.app.sb.vapo.app.needsUnlock
import sunny.app.sb.vapo.app.stepTarget
import sunny.app.sb.vapo.app.toggleHeater
import sunny.app.sb.vapo.app.togglePump
import sunny.app.sb.vapo.device.OffEvent
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.i18n.APP_NAME
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.logFailure
import sunny.app.sb.vapo.settings.BadgeIcon
import sunny.app.sb.vapo.sim.knownOrDemo
import sunny.app.sb.vapo.systemLog
import sunny.app.sb.vapo.ui.theme.buildStatusColors
import sunny.app.sb.vapo.ui.theme.parseHexColor
import sunny.app.sb.vapo.awaitReady
import sunny.app.sb.vapo.whenReady
import sunny.app.sb.vapo.widget.VapoWidgets
import androidx.compose.ui.graphics.toArgb

private const val ID_RANGE = 100_000

/** How long an action from a locked phone waits for the unlock that just happened, and how often it looks. */
private const val UNLOCK_WAIT_MS = 800L
private const val UNLOCK_POLL_MS = 50L

/**
 * The ongoing control notification of [VapoService] and the "temperature reached" notification.
 *
 * Buttons: −, + and a main button (heater on/off, or "stop workflow" while a workflow runs). They work
 * from the lock screen too. On HyperOS the notification also carries [HyperOsFocus] extras, which
 * turn it into an island in the status bar that counts the heating time.
 */
internal object ControlNotification {
    const val ID = 4201

    /**
     * Id of the control notification for one connection. HyperOS remembers per notification when
     * the user swiped its island away and hides it from then on; a new id per service start lets the
     * island come back with the next connection (within a connection it stays closed, as wanted).
     */
    fun nextId(): Int = ID_BASE + ((System.currentTimeMillis() / 1_000) % ID_RANGE).toInt()

    private const val ID_BASE = 100_000
    private const val READY_ID = 4202
    /**
     * Base id of the maintenance notifications (one per device and task, 5000..5999): `mod`, not `%`,
     * so a negative hash cannot reach 4201..4208 and replace e.g. the safety warning.
     */
    private const val MAINTENANCE_ID = 5000
    const val EVENT_WORKFLOW_END_ID = 4203
    const val EVENT_HINT_ID = 4204
    const val EVENT_CONNECTION_LOST_ID = 4205
    const val EVENT_REMINDER_ID = 4206
    /** Warning of the safety limits and the switch-off after it (#11): one id, the second replaces the first. */
    const val SAFETY_ID = 4207

    /** A widget tap that started nothing, see [ControlActionReceiver]. */
    const val EVENT_START_ID = 4209

    /** How long an event notification stays. */
    private const val EVENT_LIFE_MS = 300_000L

    /** "Pump may still be running" and "off now" (#134); for the heater this is [SAFETY_ID]. */
    private const val PUMP_OFF_ID = 4208
    private const val CHANNEL_EVENTS = "events"
    private const val GROUP_EVENTS = "sunny.app.sb.vapo.events"
    private const val CHANNEL_CONTROL = "control"
    private const val CHANNEL_READY = "ready"
    private const val GROUP_CONTROL = "sunny.app.sb.vapo.control"
    private const val GROUP_READY = "sunny.app.sb.vapo.ready"

    /** Length of the heating bar: its position is a percentage. */
    private const val PROGRESS_MAX = 100

    const val ACTION_MINUS = "sunny.app.sb.vapo.action.MINUS"
    const val ACTION_PLUS = "sunny.app.sb.vapo.action.PLUS"
    const val ACTION_HEATER = "sunny.app.sb.vapo.action.HEATER"
    const val ACTION_STOP_WORKFLOW = "sunny.app.sb.vapo.action.STOP_WORKFLOW"
    const val ACTION_PUMP = "sunny.app.sb.vapo.action.PUMP"
    const val ACTION_DISCONNECT = "sunny.app.sb.vapo.action.DISCONNECT"
    /** "Continue" for a workflow that waits for a tap or is paused. */
    const val ACTION_CONTINUE_WORKFLOW = "sunny.app.sb.vapo.action.CONTINUE_WORKFLOW"
    const val ACTION_START_WORKFLOW = "sunny.app.sb.vapo.action.START_WORKFLOW"
    const val EXTRA_WORKFLOW = "workflow"
    /** Widget favorite without a connection: connect the last device, then start the workflow. */
    const val ACTION_CONNECT_AND_START = "sunny.app.sb.vapo.action.CONNECT_AND_START"
    /** Widget: connect the device [EXTRA_ADDRESS], or reconnect it when it is the active one. */
    const val ACTION_CONNECT_DEVICE = "sunny.app.sb.vapo.action.CONNECT_DEVICE"
    /** Safety warning: switch the heater off (not a toggle, unlike [ACTION_HEATER]). */
    const val ACTION_HEATER_OFF = "sunny.app.sb.vapo.action.HEATER_OFF"
    /**
     * Control notification "Heater off": always off, never a toggle, so a stale notification cannot
     * switch the heater on (inbox/vapo-app#87). Counted apart from the safety warning's [ACTION_HEATER_OFF].
     */
    const val ACTION_HEATER_SWITCH_OFF = "sunny.app.sb.vapo.action.HEATER_SWITCH_OFF"
    /** Safety warning: keep heating, the time without operation starts anew. */
    const val ACTION_SAFETY_CONTINUE = "sunny.app.sb.vapo.action.SAFETY_CONTINUE"
    const val EXTRA_ADDRESS = "address"

    /**
     * Widget: what [ACTION_HEATER] or [ACTION_PUMP] shall do. A tap meant as "off" on a widget that still shows "on" must never
     * switch something on again.
     */
    const val EXTRA_ON = "on"

    /** Where a control action came from, for the usage statistics: [SOURCE_WIDGET], otherwise the notification. */
    const val EXTRA_SOURCE = "source"
    const val SOURCE_WIDGET = "widget"

    /** Creates (or renames, after a language change) both channels. Cheap, safe to call often. */
    fun createChannels(context: Context, s: Strings) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            // Default importance so it shows on the lock screen; silent, it changes all the time
            NotificationChannel(CHANNEL_CONTROL, s.channelControl, NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_READY, s.channelReady, NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                @Suppress("MagicNumber") // vibration pattern in ms
                vibrationPattern = longArrayOf(0, 250, 150, 250)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_EVENTS, s.channelEvents, NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
            },
        )
    }

    /** Removes an event notification (e.g. the reminder once "continue" was tapped). */
    fun cancelEvent(context: Context, id: Int) {
        runCatching { context.getSystemService(NotificationManager::class.java).cancel(id) }
    }

    /**
     * Short, plain event notification (workflow end, notice, connection lost). Deliberately not
     * ongoing: watch apps such as Mi Fitness (Poco Watch) only pass on non-ongoing notifications.
     */
    fun showEvent(context: Context, id: Int, title: String, text: String, lifeMs: Long = EVENT_LIFE_MS) {
        val n = NotificationCompat.Builder(context, CHANNEL_EVENTS)
            .setSmallIcon(R.drawable.ic_stat_vapo)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setTimeoutAfter(lifeMs)
            .setGroup(GROUP_EVENTS)
            .setContentIntent(openApp(context))
            .build()
        logFailure("Notification") { context.getSystemService(NotificationManager::class.java).notify(id, n) }
    }

    /**
     * @param heatingMillis Heating time of the current session (shown counting on the HyperOS island).
     * @param heating Whether the heating time is running right now.
     * @param glyph Badge symbol of the device (C5): the status bar icon and the HyperOS picture show
     *   it in one color instead of the app's flame; null = the flame.
     * @param progress Heating as a progress bar (Android 16+, optional setting); null = the plain text.
     */
    fun build(
        context: Context,
        status: ControlStatus,
        s: Strings,
        accentHex: String,
        heatingMillis: Long,
        heating: Boolean,
        glyph: BadgeIcon? = null,
        progress: HeatProgress? = null,
    ): Notification {
        val accent = parseHexColor(accentHex).toArgb()
        val buttons = buildList {
            if (status.canAdjust) {
                add(button(context, R.drawable.ic_minus, s.actionMinus, ACTION_MINUS, LockedAction.NotificationMinus))
                add(button(context, R.drawable.ic_plus, s.actionPlus, ACTION_PLUS, LockedAction.NotificationPlus))
            }
            add(
                when (status.mainAction) {
                    ControlMainAction.StopWorkflow -> button(context, R.drawable.ic_stop, s.actionStopWorkflow, ACTION_STOP_WORKFLOW, LockedAction.NotificationStop)
                    ControlMainAction.ContinueWorkflow -> button(context, R.drawable.ic_w_play, s.continueLabel, ACTION_CONTINUE_WORKFLOW, LockedAction.NotificationContinue)
                    ControlMainAction.HeaterOff -> button(context, R.drawable.ic_power, s.actionHeaterOff, ACTION_HEATER_SWITCH_OFF, LockedAction.NotificationHeaterOff)
                    ControlMainAction.Disconnect -> button(context, R.drawable.ic_link_off, s.disconnect, ACTION_DISCONNECT, LockedAction.NotificationDisconnect)
                },
            )
        }
        val now = System.currentTimeMillis()
        val builder = NotificationCompat.Builder(context, CHANNEL_CONTROL)
        // The device's symbol, white like every status bar icon (Android tints it)
        if (glyph != null)
            builder.setSmallIcon(IconCompat.createWithBitmap(BadgeBitmaps.bitmap(glyph)))
        else
            builder.setSmallIcon(R.drawable.ic_stat_vapo)
        builder
            .setColor(accent)
            .setContentTitle(status.title)
            .setContentText(status.text)
            .setStyle(
                if (progress != null && Build.VERSION.SDK_INT >= 36) progressStyle(context, accentHex, progress, glyph)
                else NotificationCompat.BigTextStyle().bigText(status.text),
            )
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setSilent(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
            .setShowWhen(heating)
            .setUsesChronometer(heating)
            .setWhen(now - heatingMillis)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            // Own group: otherwise Android bundles it with the "ready" notification and hides the buttons
            .setGroup(GROUP_CONTROL)
        buttons.forEach {
            builder.addAction(
                NotificationCompat.Action.Builder(it.icon, it.label, it.onClick).setAuthenticationRequired(it.needsUnlock).build(),
            )
        }
        if (HyperOsFocus.isAvailable(context)) {
            // Main button first (accent color), then −/+
            val focusButtons = listOf(buttons.last()) + buttons.dropLast(1)
            builder.addExtras(
                HyperOsFocus.extras(context, status.title, status.shortState, heatingMillis, heating, now, accent, focusButtons, glyph),
            )
        }
        return builder.build()
    }

    /**
     * The heating bar (Android 16+ ProgressStyle): one segment in the heat color from the start
     * temperature to the target, a point in the ready color at the end, the device's symbol riding
     * on the bar. Once ready the whole bar turns to the ready color. No promotion is requested: on
     * HyperOS the focus notification (island) already shows the heating.
     */
    private fun progressStyle(context: Context, accentHex: String, p: HeatProgress, glyph: BadgeIcon?): NotificationCompat.ProgressStyle {
        val dark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val colors = buildStatusColors(parseHexColor(accentHex), dark)
        val heat = colors.heat.color.toArgb()
        val ready = colors.ready.color.toArgb()
        val style = NotificationCompat.ProgressStyle()
            .setProgressSegments(listOf(NotificationCompat.ProgressStyle.Segment(PROGRESS_MAX).setColor(if (p.ready) ready else heat)))
            .setProgressPoints(listOf(NotificationCompat.ProgressStyle.Point(PROGRESS_MAX).setColor(ready)))
            .setStyledByProgress(true)
            .setProgressIndeterminate(p.indeterminate)
            .setProgress(p.percent)
        if (glyph != null)
            style.setProgressTrackerIcon(IconCompat.createWithBitmap(BadgeBitmaps.bitmap(glyph, if (p.ready) ready else heat)))
        return style
    }

    /** One notification when a maintenance task becomes due (optional, see AppSettings.maintenanceReminders); [passed] is the localized "… since last time". */
    fun showMaintenance(context: Context, due: AppNotice.Maintenance) {
        val n = NotificationCompat.Builder(context, CHANNEL_EVENTS)
            .setSmallIcon(R.drawable.ic_stat_vapo)
            .setContentTitle(due.title)
            .setContentText(due.text)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        logFailure("Notification") { context.getSystemService(NotificationManager::class.java).notify(MAINTENANCE_ID + due.id.mod(1000), n) }
    }

    /**
     * Warning of the safety limits (#11): the heater has run [minutes] without operation. Buttons
     * "Heater off" and "Keep heating"; [offInMin] = it goes off by itself after that many minutes.
     * Not ongoing (watch apps pass it on) and without a timeout: it stays until someone reacts.
     */
    fun showSafetyWarning(context: Context, s: Strings, minutes: Int, offInMin: Int?) {
        val text = offInMin?.let { s.safetyWarnTextOff(it) } ?: s.safetyWarnText
        val n = NotificationCompat.Builder(context, CHANNEL_EVENTS)
            .setSmallIcon(R.drawable.ic_stat_vapo)
            .setContentTitle(s.safetyWarnTitle(minutes))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setGroup(GROUP_EVENTS)
            .setContentIntent(openApp(context))
            .addAction(lockAwareAction(R.drawable.ic_power, s.safetyHeaterOffAction, broadcast(context, ACTION_HEATER_OFF), LockedAction.SafetyHeaterOff))
            .addAction(lockAwareAction(R.drawable.ic_w_heat, s.safetyKeepHeating, broadcast(context, ACTION_SAFETY_CONTINUE), LockedAction.SafetyKeepHeating))
            .build()
        logFailure("Notification") { context.getSystemService(NotificationManager::class.java).notify(SAFETY_ID, n) }
    }

    /** The safety limits switched the heater off (#11); replaces the warning. */
    fun showSafetyHeaterOff(context: Context, s: Strings, workflow: String?) =
        showEvent(context, SAFETY_ID, s.safetyHeaterOffTitle, s.safetyHeaterOffText(workflow))

    /**
     * The device does not confirm that the pump or heater is off, or it is off after all (#134). The
     * second replaces the first, and switching on again on purpose removes it; for the heater both share the id of the safety limits, whose
     * switch-off is the most likely reason.
     */
    fun showSwitchOff(context: Context, s: Strings, event: OffEvent) {
        val id = if (event.part == SwitchPart.Pump) PUMP_OFF_ID else SAFETY_ID
        when (event) {
            is OffEvent.Unconfirmed -> showEvent(context, id, s.switchOffOpenTitle(event.part), s.switchOffOpenText)
            is OffEvent.OffLate -> showEvent(context, id, s.switchedOffLate(event.part), s.switchedOffLateText)
            is OffEvent.TakenOver -> cancelEvent(context, id)
        }
    }

    /** Short, vibrating notification when the target is reached (optional, see AppSettings.readyNotification). */
    fun showReady(context: Context, ready: AppNotice.Ready) {
        val n = NotificationCompat.Builder(context, CHANNEL_READY)
            .setSmallIcon(R.drawable.ic_stat_vapo)
            .setContentTitle(ready.title)
            .setContentText(ready.text)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)
            .setGroup(GROUP_READY)
            .setContentIntent(openApp(context))
            .build()
        logFailure("Notification") { context.getSystemService(NotificationManager::class.java).notify(READY_ID, n) }
    }

    /** What a tap on a notification or on the plain area of a widget does. */
    fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun button(context: Context, icon: Int, label: String, action: String, locked: LockedAction) = ControlButton(
        icon = icon,
        label = label,
        onClick = broadcast(context, action),
        needsUnlock = needsUnlock(locked),
    )

    /** A notification action that asks to unlock the phone first when [locked] heats or pumps (inbox/vapo-app#87). */
    private fun lockAwareAction(icon: Int, label: String, onClick: PendingIntent, locked: LockedAction) =
        NotificationCompat.Action.Builder(icon, label, onClick).setAuthenticationRequired(needsUnlock(locked)).build()

    /** [action] for [ControlActionReceiver] as a pending intent (one per action). */
    private fun broadcast(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        action.hashCode(),
        Intent(context, ControlActionReceiver::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/**
 * Handles the buttons of the control notification by forwarding them to the app's controller.
 * The controller runs the BLE command in its own scope; the notification follows the device state.
 */
class ControlActionReceiver : BroadcastReceiver() {
    /**
     * The system asks for the unlock itself (`setAuthenticationRequired`), but the HyperOS island and
     * lock screen ignore that and send the action from a locked phone. So what heats or pumps is
     * checked here again (inbox/vapo-app#87).
     */
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as VapoApplication
        val locked = lockedAction(intent.action)
        if (locked == null || !needsUnlock(locked) || !isDeviceLocked(context)) {
            whenReady(app) { execute(context, intent) }
            return
        }
        // After a proper unlock prompt the action can arrive just before the phone counts as
        // unlocked: wait a moment for that, otherwise drop the tap and say why
        val pending = goAsync()
        MainScope().launch {
            try {
                val unlocked = withTimeoutOrNull(UNLOCK_WAIT_MS) {
                    while (isDeviceLocked(context)) delay(UNLOCK_POLL_MS)
                    true
                }
                if (unlocked == true) {
                    if (awaitReady(app))
                        execute(context, intent)
                } else {
                    systemLog.note("ControlActionReceiver", "Phone is locked: $locked ignored")
                    app.showUnlockHint()
                }
            } finally {
                pending.finish()
            }
        }
    }

    /** The lock rule for [action]; null = a widget action or one without a rule. */
    private fun lockedAction(action: String?): LockedAction? = when (action) {
        ControlNotification.ACTION_PLUS -> LockedAction.NotificationPlus
        ControlNotification.ACTION_CONTINUE_WORKFLOW -> LockedAction.NotificationContinue
        ControlNotification.ACTION_SAFETY_CONTINUE -> LockedAction.SafetyKeepHeating
        else -> null
    }

    private fun isDeviceLocked(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java).isDeviceLocked

    /** The state a widget button asks for; null = a widget drawn by an older version, its button toggles. */
    private fun wanted(intent: Intent): Boolean? =
        if (intent.hasExtra(ControlNotification.EXTRA_ON)) intent.getBooleanExtra(ControlNotification.EXTRA_ON, false) else null

    /** Executes the action of [intent]. */
    private fun execute(context: Context, intent: Intent) {
        val app = context.applicationContext as VapoApplication
        val settings = app.settings.settings.value
        val device = app.controller.activeDevice.value
        val unit = TempUnit.resolve(settings.tempUnit, device?.state?.value?.fahrenheit)
        countUsage(app, intent)
        // A widget may still show the device that was active before: its buttons are for that one only
        val shownFor = intent.getStringExtra(ControlNotification.EXTRA_ADDRESS)
        if (intent.action in CONTROLS && shownFor != null && shownFor != device?.address) {
            systemLog.note("ControlActionReceiver", "Widget tap for another device: ignored")
            VapoWidgets.updateAll(context)
            return
        }
        when (intent.action) {
            ControlNotification.ACTION_DISCONNECT -> app.controller.disconnect()
            ControlNotification.ACTION_MINUS -> app.controller.stepTarget(-1, unit)
            ControlNotification.ACTION_PLUS -> app.controller.stepTarget(+1, unit)
            ControlNotification.ACTION_HEATER -> wanted(intent)?.let(app.controller::setHeaterOn) ?: app.controller.toggleHeater()
            ControlNotification.ACTION_HEATER_SWITCH_OFF -> app.controller.setHeaterOn(false)
            ControlNotification.ACTION_HEATER_OFF -> {
                app.controller.safety.heaterOffFromWarning()
                ControlNotification.cancelEvent(context, ControlNotification.SAFETY_ID)
            }
            ControlNotification.ACTION_SAFETY_CONTINUE -> {
                app.controller.safety.keepHeating()
                ControlNotification.cancelEvent(context, ControlNotification.SAFETY_ID)
            }
            ControlNotification.ACTION_STOP_WORKFLOW -> app.controller.workflowRunner.cancel()
            ControlNotification.ACTION_PUMP -> wanted(intent)?.let(app.controller::setPumpManual) ?: app.controller.togglePump()
            ControlNotification.ACTION_CONTINUE_WORKFLOW -> app.controller.workflowRunner.continueTap()
            ControlNotification.ACTION_CONNECT_DEVICE -> {
                val address = intent.getStringExtra(ControlNotification.EXTRA_ADDRESS)
                // A widget can be bound to a demo device too (they are not in knownDevices)
                val known = settings.knownOrDemo(address)
                if (known != null) {
                    if (app.controller.activeDevice.value?.address == known.address)
                        app.controller.reconnect()
                    else
                        app.controller.connect(sunny.app.sb.vapo.app.FoundDevice(known.address, known.name, 0, known.model))
                    // A widget tap allows starting the foreground service from the background; there is
                    // no allowed fallback here (an activity start from a receiver is blocked as well)
                    if (!VapoService.start(context))
                        systemLog.note("ControlActionReceiver", "Widget tap: the service was not started", warning = true)
                }
            }
            ControlNotification.ACTION_START_WORKFLOW, ControlNotification.ACTION_CONNECT_AND_START -> start(context, app, intent)
        }
        // Keep the language of the channels in sync, in case it changed while the app was closed
        ControlNotification.createChannels(context, stringsFor(settings.language))
    }

    /**
     * Starts a favorite of a widget on the device the widget shows. When that is not possible, nothing is connected or
     * heated; a receiver may not open the app, so a notification offers it.
     */
    private fun start(context: Context, app: VapoApplication, intent: Intent) {
        val id = intent.getStringExtra(ControlNotification.EXTRA_WORKFLOW).orEmpty()
        if (!app.outsideStarts.start(id, madeFor = intent.getStringExtra(ControlNotification.EXTRA_ADDRESS))) {
            val s = stringsFor(app.settings.settings.value.language)
            ControlNotification.createChannels(context, s)
            // Not longer than the question it leads to; the system also removes it while the phone sleeps
            ControlNotification.showEvent(
                context, ControlNotification.EVENT_START_ID, app.workflows.get(id)?.name ?: APP_NAME, s.startNeedsApp, OutsideStarts.QUESTION_LIFE_MS,
            )
            return
        }
        // A widget tap allows starting the foreground service from the background; there is
        // no allowed fallback here (an activity start from a receiver is blocked as well)
        if (!VapoService.start(context))
            systemLog.note("ControlActionReceiver", "Widget tap: the service was not started", warning = true)
    }

    /** Counts the action for the usage statistics, e.g. "target.notification" or "workflow.start.widget". */
    private fun countUsage(app: VapoApplication, intent: Intent) {
        val source = intent.getStringExtra(ControlNotification.EXTRA_SOURCE) ?: "notification"
        val what = when (intent.action) {
            ControlNotification.ACTION_DISCONNECT -> "connection.disconnect"
            ControlNotification.ACTION_MINUS, ControlNotification.ACTION_PLUS -> "target"
            ControlNotification.ACTION_HEATER -> "heater"
            ControlNotification.ACTION_HEATER_SWITCH_OFF -> "heater.off"
            ControlNotification.ACTION_HEATER_OFF -> "safety.heaterOff"
            ControlNotification.ACTION_SAFETY_CONTINUE -> "safety.continue"
            ControlNotification.ACTION_STOP_WORKFLOW -> "workflow.stop"
            ControlNotification.ACTION_PUMP -> "pump"
            ControlNotification.ACTION_CONTINUE_WORKFLOW -> "workflow.continue"
            ControlNotification.ACTION_CONNECT_DEVICE -> "connection.connect"
            ControlNotification.ACTION_CONNECT_AND_START, ControlNotification.ACTION_START_WORKFLOW -> "workflow.start"
            else -> return
        }
        app.usage.action("$what.$source")
    }

    private companion object {
        /** Buttons that change the active device; in a widget they carry the device they were drawn for. */
        val CONTROLS = setOf(
            ControlNotification.ACTION_MINUS,
            ControlNotification.ACTION_PLUS,
            ControlNotification.ACTION_HEATER,
            ControlNotification.ACTION_PUMP,
        )
    }
}
