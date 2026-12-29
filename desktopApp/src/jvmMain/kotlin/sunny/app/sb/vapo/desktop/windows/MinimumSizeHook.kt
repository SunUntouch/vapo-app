package sunny.app.sb.vapo.desktop.windows

import androidx.compose.ui.unit.DpSize
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.awt.Window
import kotlin.math.ceil
import sunny.app.sb.vapo.desktop.systemLog

/** Sent before the size or position of a window changes; the answer holds the smallest size that is allowed. */
private const val WM_GETMINMAXINFO = 0x0024

/** The last message of a window. */
private const val WM_NCDESTROY = 0x0082

/** Offset of `ptMinTrackSize` in `MINMAXINFO`, after three POINTs of two 32-bit numbers each. */
private const val MIN_TRACK_X = 24L
private const val MIN_TRACK_Y = MIN_TRACK_X + 4

/** Pixels per dp are the monitor's dpi divided by this. */
private const val DPI_OF_100_PERCENT = 96.0

/**
 * The smallest length of one side in pixels: [dp] on a monitor with [dpi], but not more than its usable [screen]
 * length in pixels. On a small screen with a high scaling the window would otherwise not fit on it.
 */
internal fun minimumPixels(dp: Float, dpi: Int, screen: Int): Int = minOf(ceil(dp * dpi / DPI_OF_100_PERCENT).toInt(), screen)

/**
 * Enforces a smallest window size in dp on Windows (inbox/vapo-app#124). `java.awt.Window.setMinimumSize` cannot:
 * the JDK hands the number to Windows without converting it, and Windows reads it as pixels, so at 150 % only
 * 267 of 400 dp were left.
 *
 * Windows asks a window for its smallest size on every change (`WM_GETMINMAXINFO`), also when it moves to a monitor
 * with another scaling. This answers with the dpi the window has at that moment. To get the question it puts itself in front
 * of the window's own message handler; every message still goes on to that one.
 */
class MinimumSizeHook private constructor(private val handle: WinDef.HWND, private val minimum: DpSize) : AutoCloseable {

    /** The two calls JNA's own `User32` does not have. */
    @Suppress("FunctionName") // named like the functions of Windows
    private interface User32Extra : StdCallLibrary {
        fun GetDpiForWindow(window: WinDef.HWND): Int
        fun SetWindowLongPtr(window: WinDef.HWND, index: Int, value: WinUser.WindowProc): Pointer?
    }

    /** The handler that was there before; every message is passed on to it. */
    @Volatile
    private var original: Pointer? = null

    /** Called by Windows on AWT's window thread. Kept in a field: Windows does not keep it from the garbage collector. */
    private val handler = WinUser.WindowProc { window, message, wParam, lParam ->
        val next = original
        val result = if (next != null)
            User32.INSTANCE.CallWindowProc(next, window, message, wParam, lParam)
        else
            User32.INSTANCE.DefWindowProc(window, message, wParam, lParam)
        when (message) {
            WM_GETMINMAXINFO -> raiseMinimum(Pointer(lParam.toLong()), window)
            WM_NCDESTROY -> keepAlive -= this
        }
        result
    }

    /** After the original handler, which has filled in its own values. Never throws into Windows. */
    private fun raiseMinimum(info: Pointer, window: WinDef.HWND) {
        runCatching {
            val dpi = extra.GetDpiForWindow(window)
            val monitor = WinUser.MONITORINFO()
            User32.INSTANCE.GetMonitorInfo(User32.INSTANCE.MonitorFromWindow(window, WinUser.MONITOR_DEFAULTTONEAREST), monitor)
            val usable = monitor.rcWork.toRectangle()
            info.setInt(MIN_TRACK_X, maxOf(info.getInt(MIN_TRACK_X), minimumPixels(minimum.width.value, dpi, usable.width)))
            info.setInt(MIN_TRACK_Y, maxOf(info.getInt(MIN_TRACK_Y), minimumPixels(minimum.height.value, dpi, usable.height)))
        }
    }

    private fun install() {
        // Read first: a message can arrive as soon as the new handler is set
        original = Pointer(User32.INSTANCE.GetWindowLongPtr(handle, WinUser.GWL_WNDPROC).toLong())
        keepAlive += this
        extra.SetWindowLongPtr(handle, WinUser.GWL_WNDPROC, handler)
    }

    /** Puts the original handler back. */
    override fun close() {
        val before = original ?: return
        User32.INSTANCE.SetWindowLongPtr(handle, WinUser.GWL_WNDPROC, before)
        keepAlive -= this
    }

    companion object {
        private val extra: User32Extra = Native.load("user32", User32Extra::class.java, W32APIOptions.UNICODE_OPTIONS)

        /** Hooks of living windows, so Windows never calls a handler that was collected. */
        private val keepAlive: MutableSet<MinimumSizeHook> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** Enforces [minimum] for [window], which has to be displayable. Null if it could not be set up. */
        @Suppress("TooGenericExceptionCaught") // without the hook the window only gets too small: no reason not to start
        fun install(window: Window, minimum: DpSize): MinimumSizeHook? = try {
            MinimumSizeHook(WinDef.HWND(Native.getWindowPointer(window)), minimum).apply { install() }
        } catch (e: Throwable) {
            systemLog.failure("Window", "Minimum window size not enforced", e)
            null
        }
    }
}
