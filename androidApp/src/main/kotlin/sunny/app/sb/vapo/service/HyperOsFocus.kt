package sunny.app.sb.vapo.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Icon
import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import org.json.JSONArray
import org.json.JSONObject
import sunny.app.sb.vapo.R
import sunny.app.sb.vapo.settings.BadgeIcon
import sunny.app.sb.vapo.systemLog

/** One notification button: symbol, label and what a tap does. */
class ControlButton(
    @param:DrawableRes val icon: Int,
    val label: String,
    val onClick: PendingIntent,
    /** Heats or pumps: Android asks to unlock the phone before it runs (inbox/vapo-app#87). */
    val needsUnlock: Boolean = false,
)

/**
 * Extras of a HyperOS **focus notification**: HyperOS shows it on its island in the status bar and,
 * pulled down, with large buttons. Only HyperOS reads these extras; other systems ignore them.
 *
 * The format is not documented by Xiaomi. It was taken over from the analysis in the author's own
 * project smart-sunrise-v2 (`alarm/HyperOsFocus.kt`, copied from the system clock on HyperOS 3; same
 * author, so no licence question), reduced to the stopwatch scene: the island counts the heating
 * time up, the state text shows the temperature.
 *
 * HyperOS draws it only for a notification that is no Android 16 "live update"; the two exclude
 * each other, so the control notification never requests promotion.
 */
internal object HyperOsFocus {
    private const val TAG = "HyperOsFocus"
    private const val PIC = "miui.focus.pic_vapo"
    private const val COUNT_UP = 1
    private const val COUNT_UP_PAUSED = 2
    private const val IMAGE_BEFORE_TEXT = 1
    private const val PIC_OF_SYSTEM = 2
    private const val ISLAND_SECONDS = 12 * 60 * 60
    private const val RGB = 0xFFFFFF
    private const val ICON_PIXELS = 96
    private const val PLAIN_COLOR = 0xFFFFFFFF.toInt()

    /** Grey and see-through, so the button circle shows on light and dark notifications. */
    private const val CIRCLE_COLOR = 0x4D808080

    /** How much of a button its symbol fills. */
    private const val SYMBOL_SHARE = 0.55f

    /** Cached result of [isAvailable]; the answer does not change while the app runs. */
    @Volatile private var available: Boolean? = null

    /** Asks HyperOS whether it shows focus notifications of this app (false or an error elsewhere). */
    fun isAvailable(context: Context): Boolean = available ?: try {
        context.contentResolver.call(
            "content://miui.statusbar.notification.public".toUri(),
            "canShowFocus",
            null,
            Bundle().apply { putString("package", context.packageName) },
        )?.getBoolean("canShowFocus") ?: false
    } catch (e: RuntimeException) {
        systemLog.failure(TAG, "No focus notifications here", e)
        false
    }.also { available = it }

    /**
     * @param state Text below the time, e.g. "185 °C · ready ✓".
     * @param elapsedMillis Heating time so far; stands still while [isRunning] is false.
     * @param accent Color of the symbol and the highlighted button.
     * @param actions Buttons; the first one is drawn in the accent color.
     * @param glyph Badge symbol of the device for the picture; null = the app's flame.
     */
    fun extras(
        context: Context,
        title: String,
        state: String,
        elapsedMillis: Long,
        isRunning: Boolean,
        now: Long,
        accent: Int,
        actions: List<ControlButton>,
        glyph: BadgeIcon? = null,
    ): Bundle {
        val color = hex(accent)
        // HyperOS counts up from the moment the clock would have started, had it never paused
        val timer = JSONObject()
            .put("timerType", if (isRunning) COUNT_UP else COUNT_UP_PAUSED)
            .put("timerWhen", now - elapsedMillis)
            .put("timerSystemCurrent", now)
        val keys = actions.indices.map { "miui.focus.action_${it + 1}" }
        val actionList = keys.map { JSONObject().put("action", it) }

        fun picture(name: String) = JSONObject().put("type", PIC_OF_SYSTEM).put("pic", name).put("autoplay", isRunning)
        val island = JSONObject()
            .put("islandProperty", 1)
            .put("islandOrder", true)
            .put(
                "bigIslandArea",
                JSONObject()
                    .put("imageTextInfoLeft", JSONObject().put("type", IMAGE_BEFORE_TEXT).put("picInfo", picture("stopwatch_big")))
                    .put("sameWidthDigitInfo", JSONObject().put("timerInfo", timer)),
            )
            .put("smallIslandArea", JSONObject().put("picInfo", picture("stopwatch")))
            .put("islandTimeout", ISLAND_SECONDS)
        val second = JSONObject()
            .put("protocol", 1)
            .put("updatable", true)
            .put("enableFloat", false)
            .put("aodTitle", state)
            .put(
                "highlightInfo",
                JSONObject()
                    .put("timerInfo", timer)
                    .put("subContent", state)
                    .put("colorSubContent", color)
                    .put("colorSubContentDark", color)
                    .put("picFunction", PIC),
            )
            .put("actions", JSONArray(actionList))
            .put("param_island", island)
            .put(
                "animTextInfo",
                JSONObject()
                    .put("timerInfo", timer)
                    .put("content", state)
                    .put("colorContent", "#99000000")
                    .put("colorContentDark", "#80FFFFFF")
                    .put("animIconInfo", JSONObject().put("type", PIC_OF_SYSTEM).put("src", "stopwatch_big").put("autoplay", isRunning)),
            )
            .put("islandFirstFloat", true)
            .put("business", "stopwatch")
        val param = JSONObject()
            .put("protocol", 1)
            .put("scene", "stopWatch")
            .put("ticker", title)
            .put("content", state)
            .put("updatable", true)
            .put("param_v2", second)
        timer.keys().forEach { param.put(it, timer.get(it)) }

        val actionBundle = Bundle()
        actions.zip(keys).forEachIndexed { i, (action, key) ->
            val symbol = symbol(context, action.icon, if (i == 0) accent else PLAIN_COLOR, SYMBOL_SHARE, hasCircle = true)
            actionBundle.putParcelable(key, Notification.Action.Builder(symbol, action.label, action.onClick)
                .setAuthenticationRequired(action.needsUnlock).build())
        }
        return Bundle().apply {
            putString("miui.focus.param", param.toString())
            // The device's symbol in the accent color (C5), the flame only for an unknown device type
            val picture = glyph?.let { Icon.createWithBitmap(BadgeBitmaps.bitmap(it, accent, ICON_PIXELS)) }
                ?: symbol(context, R.drawable.ic_stat_vapo, accent, 1f)
            putBundle("miui.focus.pics", Bundle().apply { putParcelable(PIC, picture) })
            putBundle("miui.focus.actions", actionBundle)
            putBoolean("miui.showAction", true)
        }
    }

    private fun hex(color: Int) = String.format("#%06X", color and RGB)

    /** Draws [icon] in [color] onto a bitmap, optionally on a faint circle (HyperOS draws no button background). */
    private fun symbol(context: Context, @DrawableRes icon: Int, color: Int, share: Float, hasCircle: Boolean = false): Icon {
        val bitmap = createBitmap(ICON_PIXELS, ICON_PIXELS)
        val canvas = Canvas(bitmap)
        if (hasCircle) {
            val half = ICON_PIXELS / 2f
            canvas.drawCircle(half, half, half, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = CIRCLE_COLOR })
        }
        val inset = (ICON_PIXELS * (1 - share) / 2).toInt()
        ContextCompat.getDrawable(context, icon)?.mutate()?.apply {
            setTint(color)
            setBounds(inset, inset, ICON_PIXELS - inset, ICON_PIXELS - inset)
            draw(canvas)
        }
        return Icon.createWithBitmap(bitmap)
    }
}
