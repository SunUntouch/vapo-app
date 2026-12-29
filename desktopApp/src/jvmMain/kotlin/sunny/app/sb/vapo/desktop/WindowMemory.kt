package sunny.app.sb.vapo.desktop

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.io.File
import kotlin.math.ceil
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Size of a first start: phone-like proportions. */
private val DEFAULT_SIZE = DpSize(480.dp, 900.dp)

/**
 * Smallest window (#117): below it the pages no longer fit. The window cannot be dragged smaller, and
 * a smaller size from the file (an older version, a broken file) is raised to it.
 */
val MIN_WINDOW_SIZE = DpSize(400.dp, 640.dp)

/**
 * [MIN_WINDOW_SIZE] in the units of `java.awt.Window.setMinimumSize`. AWT works in its own scaled
 * user space ([awtScale], the screen's default transform), Compose in dp with [density] pixels per dp:
 * one dp is `density / awtScale` AWT units.
 *
 * On Windows both scales are the same, so it stays 400 × 640, and that is **not enough** there: AWT only uses the
 * value in its own scaled units when the app sets a size. For dragging it passes the number on to Windows
 * unconverted, and Windows takes it as pixels (JDK 23, `WWindowPeer.updateMinimumSize`), so at 150 % the window
 * could still be dragged to 267 dp (inbox/vapo-app#124). There
 * [MinimumSizeHook][sunny.app.sb.vapo.desktop.windows.MinimumSizeHook] enforces the size in addition.
 */
fun minimumAwtSize(density: Float, awtScale: Double): Dimension {
    val unitsPerDp = density / awtScale.coerceAtLeast(MIN_AWT_SCALE)
    return Dimension(
        ceil(MIN_WINDOW_SIZE.width.value * unitsPerDp).toInt(),
        ceil(MIN_WINDOW_SIZE.height.value * unitsPerDp).toInt(),
    )
}

/** Guard against a broken screen transform (0 would divide by zero). */
private const val MIN_AWT_SCALE = 0.1

/**
 * Remembers the window's size, position and maximized state between starts, in `window.json` beside
 * the app data. Kept apart from the app settings on purpose: it is a desktop detail, and the settings
 * format is shared with the phone (backups move between them).
 *
 * A position that lies on no screen any more (a monitor was unplugged) is dropped and the window is
 * centered instead.
 */
class WindowMemory(private val file: File) {

    /** The state to open the window with: the remembered one, or the default size centered. */
    fun load(): WindowState {
        val saved = runCatching { Json.parseToJsonElement(file.readText()).jsonObject }.getOrNull()
            ?: return WindowState(size = DEFAULT_SIZE, position = WindowPosition(Alignment.Center))

        fun number(key: String) = (saved[key] as? JsonPrimitive)?.floatOrNull
        val width = number("width")?.coerceAtLeast(MIN_WINDOW_SIZE.width.value) ?: DEFAULT_SIZE.width.value
        val height = number("height")?.coerceAtLeast(MIN_WINDOW_SIZE.height.value) ?: DEFAULT_SIZE.height.value
        val x = number("x")
        val y = number("y")
        val maximized = (saved["maximized"] as? JsonPrimitive)?.booleanOrNull == true

        val position = if (x != null && y != null && isOnAScreen(x, y, width))
            WindowPosition(x.dp, y.dp)
        else
            WindowPosition(Alignment.Center)
        return WindowState(
            placement = if (maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            size = DpSize(width.dp, height.dp),
            position = position,
        )
    }

    /**
     * Stores [state]. While maximized only the flag changes: size and position keep the last floating
     * values, so "restore" returns to them after the next start.
     */
    fun save(state: WindowState) {
        val maximized = state.placement == WindowPlacement.Maximized
        val previous = runCatching { Json.parseToJsonElement(file.readText()).jsonObject }.getOrNull()
        val json = buildJsonObject {
            if (maximized && previous != null) {
                previous.filterKeys { it != "maximized" }.forEach { (key, value) -> put(key, value) }
            } else {
                put("width", state.size.width.value)
                put("height", state.size.height.value)
                if (state.position.isSpecified) {
                    put("x", state.position.x.value)
                    put("y", state.position.y.value)
                }
            }
            put("maximized", maximized)
        }
        runCatching { file.writeText(json.toString()) }
    }

    /**
     * Whether the title bar at ([x], [y]) would be on one of the screens now attached: its top edge
     * and at least a grip of its width must be visible, else the window could not be moved back.
     * Screen bounds are in pixels and the position in dp; on scaled screens both are the same unit for
     * AWT (it works in scaled user space), so no conversion is needed.
     */
    private fun isOnAScreen(x: Float, y: Float, width: Float): Boolean {
        if (GraphicsEnvironment.isHeadless())
            return false
        val grip = Rectangle(x.toInt(), y.toInt(), width.toInt().coerceAtMost(GRIP_WIDTH), GRIP_HEIGHT)
        return GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.any { screen ->
            screen.defaultConfiguration.bounds.contains(grip)
        }
    }

    private companion object {
        /** Part of the title bar that must be visible to drag the window. */
        const val GRIP_WIDTH = 100
        const val GRIP_HEIGHT = 30
    }
}
