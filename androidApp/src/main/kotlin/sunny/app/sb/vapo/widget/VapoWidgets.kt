package sunny.app.sb.vapo.widget

import sunny.app.sb.vapo.ui.metrics
import sunny.app.sb.vapo.ui.button
import sunny.app.sb.vapo.ui.WidgetMetrics
import sunny.app.sb.vapo.ui.WidgetFunction
import sunny.app.sb.vapo.ui.ControlLayout
import sunny.app.sb.vapo.ui.ControlWidgetParts
import sunny.app.sb.vapo.ui.ControlWidgetSizing
import sunny.app.sb.vapo.ui.SizedLayout
import sunny.app.sb.vapo.ui.WidgetSize
import sunny.app.sb.vapo.ui.ROW_NAME_SEPARATOR
import sunny.app.sb.vapo.ui.rowName
import sunny.app.sb.vapo.ui.dimmedOn
import sunny.app.sb.vapo.ui.fitOrCut
import sunny.app.sb.vapo.ui.fitText
import sunny.app.sb.vapo.ui.parseRgbOr
import sunny.app.sb.vapo.ui.rowTemperature
import sunny.app.sb.vapo.ui.rowText
import sunny.app.sb.vapo.ui.smallTemperature
import sunny.app.sb.vapo.ui.smallTextRoom
import sunny.app.sb.vapo.ui.temperatureTexts
import sunny.app.sb.vapo.ui.unboundRow
import sunny.app.sb.vapo.ui.unboundText
import sunny.app.sb.vapo.ui.visibleOn
import kotlin.math.roundToInt
import android.util.TypedValue
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.RemoteViews
import sunny.app.sb.vapo.R
import sunny.app.sb.vapo.LauncherShortcuts
import sunny.app.sb.vapo.VapoApplication
import sunny.app.sb.vapo.app.StartTarget
import sunny.app.sb.vapo.app.describe
import sunny.app.sb.vapo.app.startTarget
import sunny.app.sb.vapo.app.widgetLink
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.device.Capability
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.i18n.APP_NAME
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.logFailure
import sunny.app.sb.vapo.service.ControlActionReceiver
import sunny.app.sb.vapo.service.ControlNotification
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.settings.deviceLabel
import sunny.app.sb.vapo.settings.WidgetListMode
import sunny.app.sb.vapo.settings.WidgetStyle
import sunny.app.sb.vapo.sim.knownOrDemo
import sunny.app.sb.vapo.ui.FavoritesEmpty
import sunny.app.sb.vapo.ui.WidgetColors
import sunny.app.sb.vapo.ui.favoritesEmptyReason
import sunny.app.sb.vapo.ui.isCompatibleWith
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.fits
import sunny.app.sb.vapo.whenReady

/** What both widgets do on the calls of the launcher; each waits until the stored data is loaded ([whenReady]). */
open class VapoWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = redraw(context)

    // A new size changes how many favorites fit
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = redraw(context)

    override fun onDeleted(context: Context, ids: IntArray) =
        whenReady(context.applicationContext as VapoApplication) { VapoWidgets.forget(context, ids) }

    private fun redraw(context: Context) =
        whenReady(context.applicationContext as VapoApplication) { VapoWidgets.updateAll(context) }
}

/** Control widget (resizable): temperatures, target ±, heater, pump and the favorites below. */
class ControlWidgetProvider : VapoWidgetProvider()

/** Favorites widget: the starred workflows, as many as fit. */
class FavoritesWidgetProvider : VapoWidgetProvider()

/**
 * Builds both home screen widgets from the app state (controller, settings, workflows).
 *
 * - **Control widget:** starts unbound with one "choose device" button (dialog over the home screen,
 *   [WidgetDeviceActivity]); choosing binds it to that device ([AppSettings.widgetDevices]) and
 *   connects. A bound widget shows a lock (tap = unbind) and a status dot (grey not connected, amber
 *   connecting, green connected, red failed while the app retries) and offers "connect" /
 *   "reconnect" right in the widget, which also takes over from another active device.
 * - **Favorites widget:** follows the active device or one remembered device (chosen when placed).
 * - **Buttons** go to the same receiver as the notification buttons, so they work without opening
 *   the app; without a connection a favorite connects its device and starts once connected.
 * - **Sizes:** one view per size the launcher may show the widget at ([sizesOf]) plus fixed stages at
 *   the minimum height of every layout ([ControlWidgetSizing], inbox/vapo-app#90): the host picks
 *   the largest that fits the real view, also when a launcher reports more room than it gives. From
 *   one line (temperatures and heater) over small (title, temperatures, heater) to large (all
 *   controls, optionally with favorites); narrow widgets shorten the temperatures ("182 → 185 °C").
 * - **Favorites:** rows that share the room below the controls (a wrong size guess of a launcher
 *   only makes them a bit smaller or larger, never cuts an entry in half); the rest is summed up
 *   in a "+N more" line that opens the app. Optional in the control widget
 *   ([AppSettings.widgetShowFavorites]); without them the controls fill the widget.
 * - **Look:** [AppSettings.widgetStyle], [AppSettings.widgetOpacity] (background only),
 *   [AppSettings.widgetListMode] (list, grid, compact), [AppSettings.widgetSpacing] (padding, gaps,
 *   button heights) and optionally colors by function ([AppSettings.widgetColorByFunction]).
 */
object VapoWidgets {
    private const val ACTION_PREFIX = "sunny.app.sb.vapo.widget."

    /** Height of the "+N more" line in dp (as in the layouts). */
    private const val MORE_LINE = 22

    /** Line height in dp of the title (13 sp) at font scale 1. */
    private const val TITLE_LINE = 18

    /**
     * Text size of words on the temperature line instead of the 26 sp temperatures: the "no device chosen"
     * hint of an unbound large widget and the state of a bound, not connected one.
     */
    private const val HINT_TEXT_SP = 15f

    /** Size of the temperatures in `widget_control_large.xml` and `widget_control_fill.xml` (`temps`). */
    private const val TEMPS_LARGE_SP = 26f

    /** Size of the title in the large layouts and in `widget_control_small.xml`. */
    private const val TITLE_LARGE_SP = 13f
    private const val TITLE_SMALL_SP = 12f

    /** The gold star in front of the title of the favorites widget (as in the layout). */
    private const val STAR = 0xFFF5B400.toInt()

    /**
     * Redraws every placed widget of both kinds; cheap enough to call on every state change. Nothing happens before
     * the stored data is loaded: the look and devices would be the defaults, and [VapoApplication] draws right after it.
     */
    fun updateAll(context: Context) {
        val app = context.applicationContext as VapoApplication
        if (!app.ready.isCompleted)
            return
        val manager = AppWidgetManager.getInstance(context)
        val control = manager.getAppWidgetIds(ComponentName(context, ControlWidgetProvider::class.java))
        val favorites = manager.getAppWidgetIds(ComponentName(context, FavoritesWidgetProvider::class.java))
        if (control.isEmpty() && favorites.isEmpty()) {
            WidgetCheck.follow(context, live = false)
            return
        }
        val data = Snapshot.of(app)
        val fontScale = context.resources.configuration.fontScale
        control.forEach { id ->
            val target = data.targetOf(id)
            // Favorites below the controls, or (switched off, none, or not bound yet) the controls fill the widget
            val favorites = if (target.bound == null || !data.settings.widgetShowFavorites) 0 else data.favoritesFor(target).size
            val sizing = ControlWidgetSizing(data.settings.widgetSpacing.metrics(), fontScale, favorites, data.settings.widgetListMode)
            // The reported sizes and fixed stages, each laid out for exactly that size; the host picks by the real size
            val entries = sizing.entries(sizesOf(manager, id).map { WidgetSize(it.width, it.height) })
            val views = RemoteViews(entries.associate { e -> SizeF(e.width, e.height) to controlViews(context, data, target, id, e, sizing) })
            logFailure("Update of control widget $id") { manager.updateAppWidget(id, views) }
        }
        favorites.forEach { id ->
            val target = data.targetOf(id)
            val views = RemoteViews(sizesOf(manager, id).associateWith { size -> favoritesViews(context, data, target, size.height.roundToInt()) })
            logFailure("Update of favorites widget $id") { manager.updateAppWidget(id, views) }
        }
        WidgetCheck.follow(context, live = data.active != null)
    }

    /** Removes the device binding of deleted widgets. */
    fun forget(context: Context, ids: IntArray) {
        val app = context.applicationContext as VapoApplication
        val keys = ids.map { it.toString() }.toSet()
        app.settings.update { st ->
            st.copy(widgetDevices = st.widgetDevices.filterKeys { it !in keys }, widgetHidden = st.widgetHidden.filterKeys { it !in keys })
        }
    }

    /** The widgets placed now, for the device sheets (which favorites each one shows). */
    fun placed(context: Context): List<sunny.app.sb.vapo.ui.PlacedWidget> {
        val manager = AppWidgetManager.getInstance(context)
        val control = manager.getAppWidgetIds(ComponentName(context, ControlWidgetProvider::class.java))
        val favorites = manager.getAppWidgetIds(ComponentName(context, FavoritesWidgetProvider::class.java))
        return control.map { sunny.app.sb.vapo.ui.PlacedWidget(it, favorites = false) } +
            favorites.map { sunny.app.sb.vapo.ui.PlacedWidget(it, favorites = true) }
    }

    /** Binds widget [id] to the remembered device [address] (null = follow the active device). */
    fun bind(context: Context, id: Int, address: String?) {
        val app = context.applicationContext as VapoApplication
        app.settings.update { st ->
            val map = st.widgetDevices - id.toString()
            st.copy(widgetDevices = if (address == null) map else map + (id.toString() to address))
        }
        updateAll(context)
    }

    /**
     * The sizes in dp the launcher may show widget [id] at (e.g. portrait and landscape); each gets
     * its own view. Launchers that report no sizes give min width and max height (portrait).
     */
    @Suppress("DEPRECATION")
    private fun sizesOf(manager: AppWidgetManager, id: Int): List<SizeF> {
        val options = manager.getAppWidgetOptions(id)
        val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
        if (!sizes.isNullOrEmpty())
            return sizes.distinct().take(16)
        val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
        val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 110)
        return listOf(SizeF(width.toFloat(), height.toFloat()))
    }

    /**
     * Colors of [settings]' widget style, without the opacity (the in-app preview uses the same
     * colors, so it shows what the home screen will show).
     */
    fun colors(context: Context, settings: AppSettings): WidgetColors = when (settings.widgetStyle) {
        WidgetStyle.MaterialYou -> WidgetColors(
            background = context.getColor(android.R.color.system_neutral1_900),
            text = context.getColor(android.R.color.system_neutral1_50),
            button = context.getColor(android.R.color.system_neutral2_700),
            accent = context.getColor(android.R.color.system_accent1_200),
            onAccent = context.getColor(android.R.color.system_accent1_900),
        )
        WidgetStyle.App -> WidgetColors.likeApp(accentOf(settings))
        WidgetStyle.Custom -> WidgetColors.forBackground(parseRgbOr(settings.widgetColor, WidgetColors.Default.background), accentOf(settings))
    }

    private fun accentOf(settings: AppSettings) = parseRgbOr(settings.theme.primary, WidgetColors.Default.accent)

    /** What one widget shows: its bound device (if any) and the live device when that one is active. */
    private class Target(
        /** The bound device; null = the widget follows the active device. */
        val bound: KnownDevice?,
        /** The device whose live values are shown, null when it is not the active one. */
        val device: Vaporizer?,
        /** Favorites this widget leaves out (set in the device's ⚙ sheet). */
        val hidden: Set<String> = emptySet(),
    ) {
        val connected get() = device?.connectionState?.value == ConnectionState.Connected
        val model: DeviceModel? get() = bound?.model ?: device?.model
    }

    /** Everything the widgets show, read once per update. */
    private class Snapshot(val s: Strings, val settings: AppSettings, val unit: TempUnit, app: VapoApplication) {
        val active = app.controller.activeDevice.value
        /** Seconds until the next automatic attempt: the last attempt failed. */
        val retryIn = app.controller.retryInSec.value
        val runningId = (app.controller.workflowRunner.state.value as? RunState.Running)?.workflow?.id
        private val workflows = app.workflows.workflows.value

        fun targetOf(id: Int): Target {
            val address = settings.widgetDevices[id.toString()]
            // Bound to a remembered device or to a demo device
            val bound = address?.let { settings.knownOrDemo(it) }
            val hidden = settings.widgetHidden[id.toString()].orEmpty()
            return if (bound == null) Target(null, active, hidden)
            else Target(bound, active?.takeIf { it.address == bound.address }, hidden)
        }

        /** Starred workflows in the own order that fit the widget's device, the hidden ones included. */
        private fun fittingFor(t: Target): List<Workflow> = workflows.filter { w ->
            w.favorite && when {
                t.device != null -> w.isCompatibleWith(t.device)
                else -> t.model?.let(w::fits) ?: true
            }
        }

        /** Starred workflows in the own order that fit the widget's device and are not hidden in it. */
        fun favoritesFor(t: Target): List<Workflow> = fittingFor(t).filter { it.id !in t.hidden }

        /** Why the widget shows no favorites, null when it shows some. */
        fun emptyReason(t: Target): FavoritesEmpty? =
            favoritesEmptyReason(workflows.count { it.favorite }, fittingFor(t).size, favoritesFor(t).size)

        companion object {
            fun of(app: VapoApplication): Snapshot {
                val settings = app.settings.settings.value
                val fahrenheit = app.controller.activeDevice.value?.state?.value?.fahrenheit
                return Snapshot(stringsFor(settings.language), settings, TempUnit.resolve(settings.tempUnit, fahrenheit), app)
            }
        }
    }

    /** Background (with the chosen opacity), padding of the spacing level, title color and "tap opens the app". */
    private fun RemoteViews.frame(context: Context, c: WidgetColors, settings: AppSettings) {
        val alpha = settings.widgetOpacity.coerceIn(0, 100) * 255 / 100
        tint(R.id.widget_root, Color.argb(alpha, Color.red(c.background), Color.green(c.background), Color.blue(c.background)))
        val p = px(context, settings.widgetSpacing.metrics().padding)
        setViewPadding(R.id.widget_root, p, p, p, p)
        setTextColor(R.id.title, c.text)
        setOnClickPendingIntent(R.id.widget_root, ControlNotification.openApp(context))
    }

    /**
     * Gaps of the large control widget: above the controls and the connect button, between the
     * buttons (−/+ stay close together as a pair) and, with favorites, the fixed control height.
     */
    private fun RemoteViews.spaceControls(m: WidgetMetrics, fill: Boolean) {
        margin(R.id.controls, RemoteViews.MARGIN_TOP, m.gap)
        margin(R.id.connects, RemoteViews.MARGIN_TOP, m.gap)
        margin(R.id.btn_minus, RemoteViews.MARGIN_END, 2)
        margin(R.id.btn_plus, RemoteViews.MARGIN_END, m.gap)
        margin(R.id.btn_heater, RemoteViews.MARGIN_END, m.gap)
        if (!fill) {
            setViewLayoutHeight(R.id.controls, m.button.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
            setViewLayoutHeight(R.id.conn1, m.button.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
            margin(R.id.fav_list, RemoteViews.MARGIN_TOP, m.gap)
        }
    }

    /** The layout file of [layout] (the one-line layout is built by [rowViews]). */
    private fun layoutOf(layout: ControlLayout): Int = when (layout) {
        ControlLayout.LargeFavorites -> R.layout.widget_control_large
        ControlLayout.Large -> R.layout.widget_control_fill
        ControlLayout.Small -> R.layout.widget_control_small
        ControlLayout.Row -> R.layout.widget_control_row
    }

    /**
     * Builds the control widget for one [size]: the one-line layout via [rowViews]; otherwise the
     * shared frame here, then [unboundViews] or, for a bound widget, [boundHeader] followed by
     * [connectedViews] or [disconnectedViews].
     */
    private fun controlViews(
        context: Context,
        d: Snapshot,
        t: Target,
        widgetId: Int,
        size: SizedLayout,
        sizing: ControlWidgetSizing,
    ): RemoteViews {
        if (size.layout == ControlLayout.Row)
            return rowViews(context, d, t, widgetId, size.width)
        val c = colors(context, d.settings)
        val m = d.settings.widgetSpacing.metrics()
        val large = size.layout != ControlLayout.Small
        val fill = size.layout == ControlLayout.Large
        val favoritesRoom = size.height.roundToInt() - sizing.headerHeight
        val v = RemoteViews(context.packageName, layoutOf(size.layout))
        v.frame(context, c, d.settings)
        v.setTextColor(R.id.temps, c.text)
        if (large)
            v.spaceControls(m, fill)
        // Android 12+ applies new views with the same layout onto the old ones: every branch sets the
        // values another branch changes (text and its size, connect button height), or they would stay
        if (large && fill)
            v.setViewLayoutHeight(R.id.conn1, ViewGroup.LayoutParams.MATCH_PARENT.toFloat(), TypedValue.COMPLEX_UNIT_PX)
        val bound = t.bound
        if (bound == null)
            return unboundViews(context, d, v, c, widgetId, large, size.width)

        val parts = BoundControl(context, d, t, v, c, m, large, fill, favoritesRoom, size.width)
        boundHeader(parts, widgetId)
        val device = t.device
        val state = device?.state?.value
        if (device != null && t.connected && state != null)
            connectedViews(parts, device, state)
        else
            disconnectedViews(parts, bound)
        return v
    }

    /**
     * What the bound parts of [controlViews] share, so [boundHeader], [connectedViews],
     * [largeControls] and [disconnectedViews] take one value instead of a long parameter list.
     */
    private class BoundControl(
        val context: Context,
        val d: Snapshot,
        val t: Target,
        /** The views being built; each part adds its calls in the order [controlViews] runs them. */
        val v: RemoteViews,
        val c: WidgetColors,
        val m: WidgetMetrics,
        /** Large or fill layout (not `widget_control_small.xml`). */
        val large: Boolean,
        /** Large layout without favorites (`widget_control_fill.xml`). */
        val fill: Boolean,
        /** Height in dp left for the favorites below the controls. */
        val favoritesRoom: Int,
        /** Width of this size entry in dp, to shorten the temperatures of the small layout. */
        val width: Float,
    ) {
        val s: Strings get() = d.s
    }

    /** Bound control widget, head: lock (tap = unbind) and the connection state as a colored dot. */
    private fun boundHeader(p: BoundControl, widgetId: Int): Unit = with(p) {
        v.setViewVisibility(R.id.btn_lock, View.VISIBLE)
        v.setColorStateList(R.id.btn_lock, "setImageTintList", ColorStateList.valueOf(c.text))
        v.setOnClickPendingIntent(R.id.btn_lock, unbindAction(context, widgetId))
        v.setContentDescription(R.id.btn_lock, s.widgetUnbind)
        v.setViewVisibility(R.id.status_dot, View.VISIBLE)
        val link = widgetLink(t.device?.connectionState?.value, retrying = d.retryIn != null)
        v.setTextColor(R.id.status_dot, visibleOn(statusColor(link), c.background))
        // The state is only a color: say it for screen readers
        v.setContentDescription(R.id.status_dot, link.describe(s))
    }

    /**
     * Bound and connected control widget: device name, temperatures and the heater button;
     * the large layouts add [largeControls].
     */
    private fun connectedViews(p: BoundControl, device: Vaporizer, state: VaporizerState): Unit = with(p) {
        title(p, d.settings.deviceLabel(device.address, device.model, s))
        val temps = temperatureTexts(s, state.currentTemp, state.targetTemp, d.unit)
        // Narrow widgets shorten to "182 → 185 °C" or the current temperature; screen readers get all
        v.fitted(
            R.id.temps,
            if (large) fitOrCut(temps.forms, width - 2 * m.padding, TEMPS_LARGE_SP, textScale(context, TEMPS_LARGE_SP))
            else smallTemperature(temps, width, m.padding, textScale(context, ControlWidgetParts.SMALL_TEMPS_SP)),
        )
        v.setContentDescription(R.id.temps, temps.full)
        v.iconButton(R.id.btn_heater, c.button(WidgetFunction.Heater, d.settings, state.heaterOn), action(context, ControlNotification.ACTION_HEATER, device, on = !state.heaterOn))
        // The icon buttons have no room for text: name and state for screen readers (K2)
        v.setContentDescription(R.id.btn_heater, s.heaterName + ": " + if (state.heaterOn) s.on else s.off)
        if (!large)
            v.setViewVisibility(R.id.btn_connect, View.GONE)
        if (large)
            largeControls(p, device, state)
    }

    /** Large layouts, connected: target −/+, pump and (without fill) the favorites below. */
    private fun largeControls(p: BoundControl, device: Vaporizer, state: VaporizerState): Unit = with(p) {
        v.setViewVisibility(R.id.controls, View.VISIBLE)
        v.setViewVisibility(R.id.connects, View.GONE)
        val temperature = c.button(WidgetFunction.Temperature, d.settings)
        v.iconButton(R.id.btn_minus, temperature, action(context, ControlNotification.ACTION_MINUS, device), label = s.actionMinus)
        v.iconButton(R.id.btn_plus, temperature, action(context, ControlNotification.ACTION_PLUS, device), label = s.actionPlus)
        val pump = if (Capability.Pump in device.capabilities) action(context, ControlNotification.ACTION_PUMP, device, on = !state.pumpOn) else null
        v.iconButton(R.id.btn_pump, c.button(WidgetFunction.Pump, d.settings, state.pumpOn), pump)
        v.setContentDescription(R.id.btn_pump, s.pumpName + ": " + if (state.pumpOn) s.on else s.off)
        if (!fill)
            favoriteList(context, d, t, v, c, favoritesRoom)
    }

    /** Bound but not connected: its device with "connect" or, while it is the active one, "reconnect". */
    private fun disconnectedViews(p: BoundControl, bound: KnownDevice): Unit = with(p) {
        val device = t.device
        v.setViewVisibility(R.id.btn_heater, View.GONE)
        if (large)
            v.setViewVisibility(R.id.controls, View.GONE)
        val isActive = device != null
        title(p, bound.displayName(s))
        // The temperature line is sized for "185 °C → 190 °C"; words like "Nicht verbunden" at that size
        // broke after "Nicht" in a narrow widget (#17), so the state uses body size, shorter words when
        // needed, or nothing: the dot says it too
        val room = if (large) width - 2 * m.padding else smallTextRoom(width, m.padding)
        v.fitted(R.id.temps, fitText(statusTexts(t, d), room, HINT_TEXT_SP, textScale(context, HINT_TEXT_SP)))
        v.setContentDescription(R.id.temps, statusTexts(t, d).first())
        val click = connectAction(context, bound.address)
        val connect = c.button(WidgetFunction.Connect, d.settings)
        if (large) {
            v.setViewVisibility(R.id.connects, View.VISIBLE)
            v.connectButton(if (isActive) R.drawable.ic_w_reconnect else R.drawable.ic_w_link, if (isActive) s.reconnect else s.connect, connect, click)
            if (!fill)
                favoriteList(context, d, t, v, c, favoritesRoom)
        } else {
            v.iconButton(
                R.id.btn_connect, connect, click,
                icon = if (isActive) R.drawable.ic_w_reconnect else R.drawable.ic_w_link,
                label = if (isActive) s.reconnect else s.connect,
            )
        }
    }

    /** Unbound control widget: only "choose device" (no lock, no dot, no favorites). */
    private fun unboundViews(
        context: Context,
        d: Snapshot,
        v: RemoteViews,
        c: WidgetColors,
        widgetId: Int,
        large: Boolean,
        width: Float,
    ): RemoteViews {
        val s = d.s
        val fullRoom = width - 2 * d.settings.widgetSpacing.metrics().padding
        val hintScale = textScale(context, HINT_TEXT_SP)
        v.setViewVisibility(R.id.btn_lock, View.GONE)
        v.setViewVisibility(R.id.status_dot, View.GONE)
        v.setViewVisibility(R.id.btn_heater, View.GONE)
        val titleSp = if (large) TITLE_LARGE_SP else TITLE_SMALL_SP
        v.fitted(R.id.title, fitOrCut(listOf(APP_NAME), fullRoom, titleSp, textScale(context, titleSp)))
        v.setContentDescription(R.id.temps, s.widgetNoDevice)
        val choose = chooseAction(context, widgetId)
        val connect = c.button(WidgetFunction.Connect, d.settings)
        if (large) {
            // A compact hint (C10): a normal text line and a button of normal height, instead of a
            // big line and a button over the whole widget
            v.fitted(R.id.temps, fitOrCut(listOf(s.widgetNoDevice), fullRoom, HINT_TEXT_SP, hintScale))
            v.setViewLayoutHeight(R.id.conn1, d.settings.widgetSpacing.metrics().button.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
            v.setViewVisibility(R.id.controls, View.GONE)
            v.setViewVisibility(R.id.connects, View.VISIBLE)
            v.connectButton(R.drawable.ic_w_phone, s.widgetChooseButton, connect, choose)
        } else {
            // A narrow widget has no room for words beside the button: then "choose device" alone
            val beside = smallTextRoom(width, d.settings.widgetSpacing.metrics().padding)
            val text = unboundText(listOf(s.widgetNoDevice, s.widgetChooseButton), s.widgetChooseButton, beside, fullRoom, HINT_TEXT_SP, hintScale)
            v.fitted(R.id.temps, text.text)
            v.iconButton(R.id.btn_connect, connect, choose.takeIf { text.button }, icon = R.drawable.ic_w_link, label = s.widgetChooseButton)
        }
        // The whole widget opens the choice too
        v.setOnClickPendingIntent(R.id.widget_root, choose)
        return v
    }

    /**
     * The one-line control widget (`widget_control_row`, inbox/vapo-app#90): status dot, temperatures
     * and the heater while connected; the device name and "connect" while not; "choose device" while
     * unbound. No lock (no room); a tap beside the button opens the app or, unbound, the device choice.
     * Every branch sets every value of the layout, since Android applies new views onto the old ones.
     */
    private fun rowViews(context: Context, d: Snapshot, t: Target, widgetId: Int, widthDp: Float): RemoteViews {
        val s = d.s
        val c = colors(context, d.settings)
        val fontScale = textScale(context, ControlWidgetParts.ROW_TEXT_SP)
        val v = RemoteViews(context.packageName, layoutOf(ControlLayout.Row))
        v.frame(context, c, d.settings)
        // Tight padding instead of the spacing level's, so the line fits a 40 dp high widget
        val horizontal = px(context, ControlWidgetParts.ROW_PADDING_HORIZONTAL)
        val vertical = px(context, ControlWidgetParts.ROW_PADDING_VERTICAL)
        v.setViewPadding(R.id.widget_root, horizontal, vertical, horizontal, vertical)
        v.setTextColor(R.id.temps, c.text)
        val connect = c.button(WidgetFunction.Connect, d.settings)
        val bound = t.bound
        if (bound == null) {
            v.setViewVisibility(R.id.status_dot, View.GONE)
            val choose = chooseAction(context, widgetId)
            val text = unboundRow(APP_NAME, s.widgetChooseButton, widthDp, fontScale)
            v.rowText(name = text.text, temps = null)
            val showLabel = rowName(APP_NAME, widthDp, fontScale, s.widgetChooseButton).buttonLabel
            v.rowButton(R.drawable.ic_w_phone, s.widgetChooseButton, s.widgetChooseButton, connect, choose, showLabel, fontScale)
            // Too narrow for both: the text alone says "choose device"
            if (!text.button)
                v.setViewVisibility(R.id.row_button, View.GONE)
            // The whole widget opens the choice too
            v.setOnClickPendingIntent(R.id.widget_root, choose)
            return v
        }
        val link = widgetLink(t.device?.connectionState?.value, retrying = d.retryIn != null)
        v.setViewVisibility(R.id.status_dot, View.VISIBLE)
        v.setTextColor(R.id.status_dot, visibleOn(statusColor(link), c.background))
        v.setContentDescription(R.id.status_dot, link.describe(s))
        val device = t.device
        val state = device?.state?.value
        if (device != null && t.connected && state != null) {
            // Temperatures and heater; the device name dimmed behind them when the line is wide enough
            val temps = temperatureTexts(s, state.currentTemp, state.targetTemp, d.unit)
            val row = rowTemperature(temps, widthDp, fontScale, s.widgetHeat, bound.displayName(s))
            val forms = if (row.text == temps.current) listOf(temps.current, temps.bare) else listOf(row.text)
            val text = rowText(forms, widthDp, fontScale, s.widgetHeat.takeIf { row.buttonLabel })
            v.rowText(name = null, temps = text)
            v.fitted(R.id.row_name, row.name?.let { text.copy(text = ROW_NAME_SEPARATOR + it) }, hidden = View.GONE)
            v.setTextColor(R.id.row_name, dimmedOn(c.text, c.background))
            v.setContentDescription(R.id.temps, temps.full)
            v.rowButton(
                R.drawable.ic_w_heat, s.widgetHeat, s.heaterName + ": " + if (state.heaterOn) s.on else s.off,
                c.button(WidgetFunction.Heater, d.settings, state.heaterOn), action(context, ControlNotification.ACTION_HEATER, device, on = !state.heaterOn), row.buttonLabel, fontScale,
            )
            return v
        }
        // Bound but not connected: its name and "connect" or, while it is the active one, "reconnect"
        val name = bound.displayName(s)
        val label = if (device != null) s.reconnect else s.connect
        val showLabel = rowName(name, widthDp, fontScale, label).buttonLabel
        v.rowText(name = rowText(listOf(name), widthDp, fontScale, label.takeIf { showLabel }), temps = null)
        v.rowButton(
            if (device != null) R.drawable.ic_w_reconnect else R.drawable.ic_w_link, label, label,
            connect, connectAction(context, bound.address), showLabel, fontScale,
        )
        return v
    }

    /** State line of a bound, not connected widget ("connecting …", "next try in 5 s", "not connected"), longest form first. */
    private fun statusTexts(t: Target, d: Snapshot): List<String> {
        val conn = t.device?.connectionState?.value ?: return listOf(d.s.notConnected, d.s.widgetOffline)
        val state = d.s.connection(conn)
        if (conn != ConnectionState.Disconnected)
            return listOf(state)
        return listOfNotNull(d.retryIn?.let { state + " · " + d.s.retryIn(it) }, state, d.s.widgetOffline)
    }

    /** Title of a bound control widget: the device's [name], beside the dot and the lock. */
    private fun title(p: BoundControl, name: String): Unit = with(p) {
        val sp = if (large) TITLE_LARGE_SP else TITLE_SMALL_SP
        val scale = textScale(context, sp)
        val lock = if (large) ControlWidgetParts.LARGE_LOCK else ControlWidgetParts.SMALL_LOCK
        v.fitted(R.id.title, fitOrCut(listOf(name), width - 2 * m.padding - lock - ControlWidgetParts.ROW_DOT * scale, sp, scale))
    }

    private fun favoritesViews(context: Context, d: Snapshot, t: Target, heightDp: Int): RemoteViews {
        val s = d.s
        val c = colors(context, d.settings)
        val m = d.settings.widgetSpacing.metrics()
        val v = RemoteViews(context.packageName, R.layout.widget_favorites)
        v.frame(context, c, d.settings)
        // The gold star sits in front of the title (an icon in the layout)
        v.setTextViewText(R.id.title, t.bound?.displayName(s) ?: s.favoritesTitle)
        v.setColorStateList(R.id.title_star, "setImageTintList", ColorStateList.valueOf(visibleOn(STAR, c.background)))
        emptyState(d, t, v, c)
        v.margin(R.id.connects, RemoteViews.MARGIN_TOP, m.gap)
        v.setViewLayoutHeight(R.id.conn1, m.button.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
        v.margin(R.id.fav_list, RemoteViews.MARGIN_TOP, m.gap)
        var room = heightDp - 2 * m.padding - textLine(context, TITLE_LINE) - m.gap
        // A bound widget whose device is not connected gets a connect button on top
        val bound = t.bound
        if (bound != null && !t.connected) {
            v.setViewVisibility(R.id.connects, View.VISIBLE)
            v.connectButton(
                if (t.device != null) R.drawable.ic_w_reconnect else R.drawable.ic_w_link,
                if (t.device != null) s.reconnect else s.connect,
                c.button(WidgetFunction.Connect, d.settings),
                connectAction(context, bound.address),
            )
            room -= m.button + m.gap
        } else {
            v.setViewVisibility(R.id.connects, View.GONE)
        }
        favoriteList(context, d, t, v, c, room)
        return v
    }

    /**
     * The empty state of the favorites widget: an icon and the honest reason (no stars yet, all
     * hidden in this widget, or none for its device), or nothing while favorites are shown.
     */
    private fun emptyState(d: Snapshot, t: Target, v: RemoteViews, c: WidgetColors) {
        val s = d.s
        val reason = d.emptyReason(t)
        if (reason == null) {
            v.setViewVisibility(R.id.empty_box, View.GONE)
            return
        }
        val device = t.bound?.displayName(s) ?: t.device?.let { d.settings.deviceLabel(it.address, it.model, s) }.orEmpty()
        v.setViewVisibility(R.id.empty_box, View.VISIBLE)
        v.setTextColor(R.id.empty, c.text)
        v.setTextViewText(
            R.id.empty,
            when (reason) {
                FavoritesEmpty.NoStars -> s.widgetNoFavorites
                FavoritesEmpty.AllHidden -> s.widgetFavoritesHidden
                FavoritesEmpty.NoneForDevice -> s.widgetNoFavoritesFor(device)
            },
        )
        v.setImageViewResource(R.id.empty_icon, if (reason == FavoritesEmpty.AllHidden) R.drawable.ic_w_hidden else R.drawable.ic_w_star)
        v.setColorStateList(R.id.empty_icon, "setImageTintList", ColorStateList.valueOf(c.text))
    }

    /**
     * The favorites as rows that share [roomDp] (one entry per row, or two in the grid mode). As
     * many rows as fit at their normal height; since they share the real room, a launcher that
     * reports a wrong size only makes them a bit smaller or larger, never cuts one in half. Few
     * entries grow to at most 1.6 times their height (empty room below). When not all fit, a
     * "+N more" line opens the app.
     */
    private fun favoriteList(context: Context, d: Snapshot, t: Target, v: RemoteViews, c: WidgetColors, roomDp: Int) {
        val favorites = d.favoritesFor(t)
        val m = d.settings.widgetSpacing.metrics()
        val mode = d.settings.widgetListMode
        val itemHeight = if (mode == WidgetListMode.Compact) m.compactItem else m.item
        val columns = if (mode == WidgetListMode.Grid) 2 else 1

        /** Rows of normal height that fit into [room] dp. */
        fun fit(room: Int) = ((room + m.gap) / (itemHeight + m.gap)).coerceAtLeast(0)
        val needed = (favorites.size + columns - 1) / columns
        // When not all fit, the "+N more" line needs room too
        val capacity = if (needed > fit(roomDp)) fit(roomDp - MORE_LINE) else fit(roomDp)
        val rows = minOf(needed, capacity)
        val shown = favorites.take(rows * columns)
        val hidden = favorites.size - shown.size
        if (hidden > 0) {
            v.setViewVisibility(R.id.fav_more, View.VISIBLE)
            v.setTextViewText(R.id.fav_more, d.s.widgetMore(hidden))
            v.setTextColor(R.id.fav_more, c.text)
            v.setOnClickPendingIntent(R.id.fav_more, ControlNotification.openApp(context))
        } else {
            v.setViewVisibility(R.id.fav_more, View.GONE)
        }
        v.removeAllViews(R.id.fav_list)
        if (shown.isEmpty()) {
            v.setViewVisibility(R.id.fav_list, View.GONE)
            return
        }
        v.setViewVisibility(R.id.fav_list, View.VISIBLE)
        val itemLayout = if (mode == WidgetListMode.Compact) R.layout.widget_fav_item_compact else R.layout.widget_fav_item
        shown.chunked(columns).forEachIndexed { r, chunk ->
            val row = RemoteViews(context.packageName, R.layout.widget_fav_row)
            if (r > 0)
                row.margin(R.id.fav_row, RemoteViews.MARGIN_TOP, m.gap)
            chunk.forEachIndexed { i, w ->
                val item = favoriteItem(context, d, t, c, w, itemLayout)
                if (i > 0)
                    item.margin(R.id.fav_item, RemoteViews.MARGIN_START, m.gap)
                row.addView(R.id.fav_row, item)
            }
            // The empty second half of a last grid row
            repeat(columns - chunk.size) { row.addView(R.id.fav_row, RemoteViews(context.packageName, R.layout.widget_fav_spacer)) }
            v.addView(R.id.fav_list, row)
        }
        // Few entries in much room: they grow to at most 1.6 times their height, the rest stays empty
        val spare = (fit(roomDp) / 1.6f - rows).toInt().coerceIn(0, 8)
        repeat(spare) { v.addView(R.id.fav_list, RemoteViews(context.packageName, R.layout.widget_fav_spacer)) }
    }

    /**
     * One favorite: name and play (or stop while it runs) in the favorites color. A tap starts it,
     * stops it, or connects its device and starts once connected; each entry has its own action. When it is not
     * clear on which device ([startTarget]), the tap opens the app, which asks (inbox/vapo-app#148).
     */
    private fun favoriteItem(context: Context, d: Snapshot, t: Target, c: WidgetColors, w: Workflow, layout: Int): RemoteViews {
        val running = d.runningId == w.id
        val colors = c.button(WidgetFunction.Favorite, d.settings, highlighted = running)
        val item = RemoteViews(context.packageName, layout)
        item.setTextViewText(R.id.fav_name, w.name)
        item.setTextColor(R.id.fav_name, colors.content)
        item.setImageViewResource(R.id.fav_icon, if (running) R.drawable.ic_w_stop else R.drawable.ic_w_play)
        item.setContentDescription(R.id.fav_icon, if (running) d.s.stop else d.s.start)
        item.setColorStateList(R.id.fav_icon, "setImageTintList", ColorStateList.valueOf(colors.content))
        item.tint(R.id.fav_item, colors.background)
        val address = t.bound?.address ?: t.device?.address
        if (!running && startTarget(w, address, d.active?.address, d.settings) is StartTarget.Ask) {
            item.setOnClickPendingIntent(R.id.fav_item, LauncherShortcuts.startFromWidget(context, w.id))
            return item
        }
        val action = when {
            running -> ControlNotification.ACTION_STOP_WORKFLOW
            t.connected -> ControlNotification.ACTION_START_WORKFLOW
            else -> ControlNotification.ACTION_CONNECT_AND_START
        }
        val intent = Intent(context, ControlActionReceiver::class.java)
            .setAction(action)
            .putExtra(ControlNotification.EXTRA_WORKFLOW, w.id)
            .putExtra(ControlNotification.EXTRA_SOURCE, ControlNotification.SOURCE_WIDGET)
        address?.let { intent.putExtra(ControlNotification.EXTRA_ADDRESS, it) }
        item.setOnClickPendingIntent(
            R.id.fav_item,
            PendingIntent.getBroadcast(
                context,
                (ACTION_PREFIX + "fav" + action + w.id + address).hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        return item
    }

    /** Opens the device choice for control widget [widgetId]. */
    private fun chooseAction(context: Context, widgetId: Int): PendingIntent = PendingIntent.getActivity(
        context,
        (ACTION_PREFIX + "choose" + widgetId).hashCode(),
        Intent(context, WidgetDeviceActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** The lock of control widget [widgetId]: unbinds it. */
    private fun unbindAction(context: Context, widgetId: Int): PendingIntent = PendingIntent.getBroadcast(
        context,
        (ACTION_PREFIX + "unbind" + widgetId).hashCode(),
        Intent(context, WidgetPinReceiver::class.java)
            .setAction(WidgetPinReceiver.ACTION_UNBIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Connects [address] (or reconnects it when it is the active device), without opening the app. */
    private fun connectAction(context: Context, address: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        (ACTION_PREFIX + "connect" + address).hashCode(),
        Intent(context, ControlActionReceiver::class.java)
            .setAction(ControlNotification.ACTION_CONNECT_DEVICE)
            .putExtra(ControlNotification.EXTRA_SOURCE, ControlNotification.SOURCE_WIDGET)
            .putExtra(ControlNotification.EXTRA_ADDRESS, address),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** A control button for [device]: a tap on a widget that still shows it does nothing to another device. */
    private fun action(context: Context, action: String, device: Vaporizer, on: Boolean? = null): PendingIntent = PendingIntent.getBroadcast(
        context,
        (ACTION_PREFIX + action + device.address + on).hashCode(),
        Intent(context, ControlActionReceiver::class.java).setAction(action)
            .putExtra(ControlNotification.EXTRA_ADDRESS, device.address)
            .putExtra(ControlNotification.EXTRA_SOURCE, ControlNotification.SOURCE_WIDGET)
            .apply { if (on != null) putExtra(ControlNotification.EXTRA_ON, on) },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
