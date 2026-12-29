package sunny.app.sb.vapo.desktop

import java.awt.Image
import java.awt.SystemTray
import java.awt.TrayIcon
import javax.imageio.ImageIO
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.app.AppNotice
import sunny.app.sb.vapo.app.SafetyEvent
import sunny.app.sb.vapo.device.OffEvent
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.WAIT_REMINDER_RANGE_SEC

private const val TAG = "Alerts"

/** A system notification on the PC (Windows: a toast from the tray icon). */
interface DesktopNotifier {
    /** Shows [title] with [text]; [warning] marks it as a warning (safety limits). */
    fun show(title: String, text: String, warning: Boolean)
}

/** A short sound (the reminder while a workflow waits for "continue"). */
fun interface DesktopTone {
    fun play()
}

/**
 * The desktop counterpart of the runtime part of `VapoService` on Android (inbox/vapo-app#116):
 * a notification when the safety limits warn or switch the heater off, when the device does not confirm a
 * switch-off (inbox/vapo-app#137), the optional short notifications ([AppNotice], inbox/vapo-app#148), and the
 * reminder tone while a workflow step waits for "continue". The texts are the same shared strings as on Android.
 *
 * @param settings the current settings (language, reminder switch and interval).
 */
class DesktopAlerts(
    private val notifier: DesktopNotifier,
    private val tone: DesktopTone,
    private val settings: () -> AppSettings,
) {
    /** The user is looking at the window: what the window shows itself then needs no notification. */
    @Volatile
    var windowInFront = false

    /** The app is closing and switches off and disconnects itself: that is no news. */
    @Volatile
    var closing = false

    /** Follows all sources until cancelled. */
    suspend fun follow(safetyEvents: Flow<SafetyEvent>, offEvents: Flow<OffEvent>, waitingForTap: Flow<Boolean>): Unit = coroutineScope {
        launch { followSafety(safetyEvents) }
        launch { followSwitchOffs(offEvents) }
        launch { followReminder(waitingForTap) }
    }

    /** A notification for every warning and switch-off. "Cleared" has nothing visible to remove on the PC. */
    suspend fun followSafety(events: Flow<SafetyEvent>) {
        events.collect { event ->
            when (event) {
                is SafetyEvent.Warn -> showSafetyWarning(event.minutes, event.offInMin)
                is SafetyEvent.HeaterOff -> showHeaterOff(event.workflow)
                SafetyEvent.Cleared -> Unit
            }
        }
    }

    /** A notification when pump or heater may still be on, and when they are off after all. */
    suspend fun followSwitchOffs(events: Flow<OffEvent>) {
        events.collect { event ->
            val s = stringsFor(settings().language)
            when (event) {
                is OffEvent.Unconfirmed -> notifier.show(s.switchOffOpenTitle(event.part), s.switchOffOpenText, warning = true)
                is OffEvent.OffLate -> notifier.show(s.switchedOffLate(event.part), s.switchedOffLateText, warning = false)
                // A shown toast cannot be taken back; it is not wrong either, the part is on
                is OffEvent.TakenOver -> Unit
            }
        }
    }

    /**
     * The optional notifications. Windows shows one toast after the other for several seconds each, so an event
     * gets only one: a lost connection also tells that it ended the workflow.
     */
    suspend fun followNotices(notices: Flow<AppNotice>) {
        notices.collect { notice ->
            if (!closing && !shownElsewhere(notice))
                notifier.show(notice.title, textOf(notice), warning = notice is AppNotice.ConnectionLost)
        }
    }

    private fun shownElsewhere(notice: AppNotice): Boolean = when (notice) {
        // The window shows the text of a "notice" step, and nobody needs to be told of the own "stop"
        is AppNotice.Hint -> windowInFront
        is AppNotice.RunEnded -> notice.toldAsConnectionLost || (notice.cancelled && windowInFront)
        else -> false
    }

    private fun textOf(notice: AppNotice): String {
        val workflow = (notice as? AppNotice.ConnectionLost)?.workflow ?: return notice.text
        return notice.text + " " + stringsFor(settings().language).workflowEndedToo(workflow)
    }

    /**
     * The reminder while a "wait for tap" step waits: right away, then every interval, until
     * "continue" (collectLatest cancels the loop as soon as the state changes), as on Android.
     */
    suspend fun followReminder(waitingForTap: Flow<Boolean>) {
        waitingForTap.distinctUntilChanged().collectLatest { waiting ->
            while (waiting) {
                val s = settings()
                if (s.waitReminder)
                    tone.play()
                delay(s.waitReminderIntervalSec.coerceIn(WAIT_REMINDER_RANGE_SEC) * MS_PER_SEC)
            }
        }
    }

    /** The warning as it appears after the warning time without operation (also the settings preview). */
    fun showSafetyWarning(minutes: Int, offInMin: Int?) {
        val s = stringsFor(settings().language)
        notifier.show(s.safetyWarnTitle(minutes), offInMin?.let { s.safetyWarnTextOff(it) } ?: s.safetyWarnText, warning = true)
    }

    /** Settings preview: the warning with the current safety settings, as on Android. */
    fun previewSafetyWarning() {
        val safety = settings().safety
        showSafetyWarning(safety.heatWarnMin, safety.heatOffGraceMin.takeIf { safety.heatOffAfterWarn })
    }

    private fun showHeaterOff(workflow: String?) {
        val s = stringsFor(settings().language)
        notifier.show(s.safetyHeaterOffTitle, s.safetyHeaterOffText(workflow), warning = true)
    }

    private companion object {
        const val MS_PER_SEC = 1_000L
    }
}

/**
 * Notifications through an icon in the Windows notification area: `TrayIcon.displayMessage` shows
 * as a toast. The icon is only added with the first message and removed in [close]. Without a
 * system tray (headless, some Linux desktops) nothing is shown and nothing fails.
 *
 * @param tooltip name shown on the tray icon.
 * @param onClick called when the toast or the icon is clicked (brings the window to the front).
 */
class TrayNotifier(private val tooltip: String, var onClick: (() -> Unit)? = null) : DesktopNotifier {
    private var icon: TrayIcon? = null

    /** Shows nothing any more; while Windows logs off, a message would block the thread that switches the heater off. */
    @Volatile
    var muted = false

    @Synchronized
    override fun show(title: String, text: String, warning: Boolean) {
        if (muted)
            return
        val tray = trayIcon() ?: return
        systemLog.detail(TAG) { "Tray message: $title" }
        tray.displayMessage(title, text, if (warning) TrayIcon.MessageType.WARNING else TrayIcon.MessageType.INFO)
    }

    @Suppress("TooGenericExceptionCaught") // AWT throws several unchecked kinds without a tray; none may crash the app
    private fun trayIcon(): TrayIcon? {
        icon?.let { return it }
        return try {
            if (!SystemTray.isSupported()) {
                systemLog.note(TAG, "Tray icon not available: no system tray")
                return null
            }
            val image = loadIcon()
            if (image == null) {
                systemLog.note(TAG, "Tray icon not available: icon.png not found")
                return null
            }
            TrayIcon(image, tooltip).apply {
                isImageAutoSize = true
                addActionListener { onClick?.invoke() }
                SystemTray.getSystemTray().add(this)
            }.also { icon = it }
        } catch (e: Exception) {
            systemLog.failure(TAG, "Tray icon not available", e)
            null
        }
    }

    /** Removes the tray icon (on close), so no orphaned icon stays in the notification area. */
    @Synchronized
    fun close() {
        icon?.let { runCatching { SystemTray.getSystemTray().remove(it) } }
        icon = null
    }

    /** From this class's own loader: the context loader of the calling thread may not see the resources. */
    private fun loadIcon(): Image? =
        TrayNotifier::class.java.classLoader.getResourceAsStream("icon.png")?.use { ImageIO.read(it) }
}

/**
 * The reminder sound, made on the fly with `javax.sound` (no audio file): a double beep of 350 ms
 * in all, like the `TONE_PROP_BEEP2` on Android. Plays on its own short-lived thread; no audio
 * device (or a busy one) is logged and otherwise ignored.
 */
object SineTone : DesktopTone {
    private const val RATE = 44_100f
    private const val FREQ_HZ = 880.0
    private const val BEEP_MS = 150
    private const val GAP_MS = 50
    private const val FADE_MS = 5
    private const val VOLUME = 0.8

    override fun play() {
        Thread({ playBlocking() }, "vapo-reminder-tone").apply { isDaemon = true }.start()
    }

    private fun playBlocking() {
        val format = AudioFormat(RATE, Short.SIZE_BITS, 1, true, false)
        try {
            AudioSystem.getSourceDataLine(format).use { line ->
                line.open(format)
                line.start()
                val samples = pcm()
                line.write(samples, 0, samples.size)
                line.drain()
            }
        } catch (e: LineUnavailableException) {
            systemLog.failure(TAG, "Reminder tone not available", e)
        } catch (e: IllegalArgumentException) {
            // No line for this format (no audio device at all)
            systemLog.failure(TAG, "Reminder tone not available", e)
        } catch (e: SecurityException) {
            systemLog.failure(TAG, "Reminder tone not allowed", e)
        }
    }

    /** Beep, gap, beep as 16-bit little-endian mono samples, with a short fade against clicks. */
    internal fun pcm(): ByteArray {
        val perMs = RATE / 1_000
        val beep = (BEEP_MS * perMs).toInt()
        val gap = (GAP_MS * perMs).toInt()
        val fade = (FADE_MS * perMs).toInt()
        val total = beep * 2 + gap
        val out = ByteArray(total * 2)
        for (i in 0 until total) {
            val pos = if (i < beep) i else i - beep - gap
            if (pos !in 0 until beep)
                continue
            val envelope = min(1.0, min(pos, beep - 1 - pos).toDouble() / fade)
            val value = (sin(2 * PI * FREQ_HZ * pos / RATE) * envelope * VOLUME * Short.MAX_VALUE).toInt()
            out[i * 2] = (value and 0xff).toByte()
            out[i * 2 + 1] = (value shr Byte.SIZE_BITS and 0xff).toByte()
        }
        return out
    }
}
