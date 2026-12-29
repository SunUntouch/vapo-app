package sunny.app.sb.vapo.tile

import android.app.PendingIntent
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.settings.BadgeIcon
import sunny.app.sb.vapo.device.DeviceModel
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import sunny.app.sb.vapo.LauncherShortcuts
import sunny.app.sb.vapo.VapoApplication
import sunny.app.sb.vapo.awaitReady
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.LockedAction
import sunny.app.sb.vapo.app.needsUnlock
import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.device.Vaporizer
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.service.BadgeBitmaps
import sunny.app.sb.vapo.service.VapoService
import sunny.app.sb.vapo.sim.tileDevice

/**
 * Quick settings tile "heater", named like every switch (fixed name "Heater", the state below; the
 * icon is the device's badge):
 *
 * - **Connected:** a tap switches the heater on or off; the subtitle shows "on · current → target"
 *   or "off · target", the tile is active while the heater is on.
 * - **Not connected:** a tap connects the last used device (in the background, like the widget);
 *   the subtitle shows the connection state.
 * - A long press opens the app (MainActivity handles QS_TILE_PREFERENCES).
 *
 * The tile follows the app state only while it is visible (onStartListening … onStopListening).
 */
class HeaterTileService : TileService() {
    private var scope: CoroutineScope? = null

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun onStartListening() {
        super.onStartListening()
        val app = application as VapoApplication
        scope?.cancel()
        scope = MainScope().also { sc ->
            sc.launch {
                val device = app.controller.activeDevice.flatMapLatest { d ->
                    if (d == null) flowOf(null) else combine(d.connectionState, d.state) { c, st -> Triple(d, c, st) }
                }
                combine(device, app.settings.settings) { d, settings -> d to settings }.collect { (d, settings) ->
                    val tile = qsTile ?: return@collect
                    val s = stringsFor(settings.language)
                    when {
                        d != null && d.second == ConnectionState.Connected -> showConnected(tile, s, settings, d.first, d.third)
                        d != null && d.second == ConnectionState.Connecting -> showConnecting(
                            tile,
                            s.heaterName,
                            s.tileConnecting,
                            badgeIcon(settings.knownDevices.firstOrNull { it.address == d.first.address }, d.first.model),
                        )
                        else -> showNotConnected(tile, s, settings, d?.first)
                    }
                    tile.updateTile()
                }
            }
        }
    }

    /** Fills [tile] for the connected device [dev] in state [st]: heater switch with temperatures. */
    private fun showConnected(tile: Tile, s: Strings, settings: AppSettings, dev: Vaporizer, st: VaporizerState) {
        val unit = TempUnit.resolve(settings.tempUnit, st.fahrenheit)
        // Like every switch (K2): a fixed name, the state below; the icon is the device's badge
        tile.label = s.heaterName
        // On: "on · current → target"; off: "off · target"
        tile.subtitle = if (st.heaterOn) s.on + " · " + s.degreesOrDash(st.currentTemp, unit) + " → " + s.degreesOrDash(st.targetTemp, unit)
        else s.tileHeaterOff + " · " + s.degreesOrDash(st.targetTemp, unit)
        tile.state = if (st.heaterOn) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = badgeIcon(settings.knownDevices.firstOrNull { it.address == dev.address }, dev.model)
    }

    /**
     * Fills [tile] without a connection: "tap to connect" for the active device [active] (or the last
     * used one), unavailable when no device is known at all.
     */
    private fun showNotConnected(tile: Tile, s: Strings, settings: AppSettings, active: Vaporizer?) {
        val shown = settings.tileDevice(active)
        val anyDevice = shown != null
        tile.label = if (anyDevice) s.heaterName else sunny.app.sb.vapo.i18n.APP_NAME
        tile.subtitle = if (anyDevice) s.tileTapToConnect else s.notConnected
        tile.state = if (anyDevice) Tile.STATE_INACTIVE else Tile.STATE_UNAVAILABLE
        tile.icon = badgeIcon(shown, shown?.model)
    }

    override fun onStopListening() {
        scope?.cancel()
        scope = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val app = application as VapoApplication
        if (app.ready.isCompleted) {
            click(app)
            return
        }
        // The tap can have started the app: before its data is loaded it knows no device and only opened itself. In the
        // app's scope, because closing the quick settings ends the one of the tile
        app.appScope.launch {
            if (awaitReady(app))
                click(app)
        }
    }

    private fun click(app: VapoApplication) {
        val device = app.controller.activeDevice.value
        if (device != null && device.connectionState.value == ConnectionState.Connected) {
            app.usage.action("heater.tile")
            // Off is the safe direction: no unlock, and sent as "off" explicitly (inbox/vapo-app#87)
            if (device.state.value.heaterOn) app.controller.setHeaterOn(false)
            else runUnlocked(LockedAction.TileHeaterOn) { heatFromTile(app, countUsage = false) }
            return
        }
        if (app.settings.settings.value.tileDevice(device) == null) {
            openApp(null)
            return
        }
        runUnlocked(LockedAction.TileConnectAndHeat) { heatFromTile(app, countUsage = true) }
    }

    /** Runs [block] at once, or after the user unlocked the phone when [action] needs it. */
    private fun runUnlocked(action: LockedAction, block: () -> Unit) {
        if (isLocked && needsUnlock(action)) unlockAndRun(block) else block()
    }

    /**
     * Heats: reads the state anew (it may have changed while the phone was being unlocked) and
     * switches the heater on explicitly, or connects the device the tile shows and heats.
     */
    private fun heatFromTile(app: VapoApplication, countUsage: Boolean) {
        val device = app.controller.activeDevice.value
        if (device != null && device.connectionState.value == ConnectionState.Connected) {
            app.controller.setHeaterOn(true)
            return
        }
        val shown = app.settings.settings.value.tileDevice(device) ?: run {
            openApp(null)
            return
        }
        // One tap connects and heats; the tile shows "connecting" right away
        qsTile?.let { tile ->
            val s = stringsFor(app.settings.settings.value.language)
            showConnecting(tile, s.heaterName, s.tileConnecting, badgeIcon(shown, shown.model))
            tile.updateTile()
        }
        if (countUsage) app.usage.action("heater.tile-connect")
        app.controller.connectAndHeat(FoundDevice(shown.address, shown.name, 0, shown.model))
        // The foreground service keeps the connection; if Android refuses to start it from here,
        // the app opens and connects from the foreground instead
        if (!VapoService.start(this))
            openApp(shown.address)
    }

    private fun showConnecting(tile: Tile, label: String, text: String, icon: Icon) {
        tile.label = label
        tile.subtitle = text
        tile.state = Tile.STATE_ACTIVE
        tile.icon = icon
    }

    /** Rendered tile icons per symbol (they only change when the user picks another symbol). */
    private val iconCache = mutableMapOf<BadgeIcon, Icon>()

    /**
     * The badge symbol of [known] (the one chosen in the app, else the device type) as a tile icon:
     * drawn white with transparent cut-outs, as Android tints tile icons itself. Letters cannot be
     * a tile icon, so they fall back to the symbol of the device type.
     */
    private fun badgeIcon(known: KnownDevice?, model: DeviceModel?): Icon {
        val glyph = BadgeBitmaps.glyphOf(known, model ?: DeviceModel.VolcanoHybrid) ?: BadgeIcon.Desktop
        return iconCache.getOrPut(glyph) { Icon.createWithBitmap(BadgeBitmaps.bitmap(glyph)) }
    }

    /** Opens the app (and connects [address] when given), collapsing the quick settings. */
    private fun openApp(address: String?) {
        val intent = (if (address != null) LauncherShortcuts.connectIntent(this, address) else Intent(this, sunny.app.sb.vapo.MainActivity::class.java))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else
            startActivityAndCollapseBefore34(intent)
    }

    /** Android 12 and 13 only know the Intent variant (deprecated, and throwing, from Android 14 on). */
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun startActivityAndCollapseBefore34(intent: Intent) = startActivityAndCollapse(intent)
}
