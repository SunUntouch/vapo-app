package sunny.app.sb.vapo.desktop.windows

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import sunny.app.sb.vapo.desktop.systemLog

/** Whether this is Windows. Check it before touching anything else in this package: that loads `user32.dll`. */
val isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows")

/** Calls into Windows that need no window (JNA). Only for Windows, see [isWindows]. */
object WindowsSystem {
    /**
     * `SetThreadExecutionState` belongs to the calling thread and ends with it, so both calls have to come from
     * one thread that lives as long as the app.
     */
    private val awakeThread = Executors.newSingleThreadExecutor { Thread(it, "vapo-keep-awake").apply { isDaemon = true } }
        .asCoroutineDispatcher()

    /** Keeps Windows from going to sleep by itself while [on]. */
    suspend fun setAwake(on: Boolean): Unit = withContext(awakeThread) {
        val state = if (on) WinBase.ES_CONTINUOUS or WinBase.ES_SYSTEM_REQUIRED else WinBase.ES_CONTINUOUS
        val worked = Kernel32.INSTANCE.SetThreadExecutionState(state) != 0
        systemLog.note("Window", "Keep awake ${if (on) "on" else "off"}${if (worked) "" else ": refused by Windows"}")
    }

    /**
     * Brings the window of process [pid] to the front, also a minimized one; false = it has no visible window.
     * Windows only lets the program in the foreground do that, which a program the user just started is.
     */
    fun bringToFront(pid: Long): Boolean {
        var window: WinDef.HWND? = null
        val isWindowOfPid = WinUser.WNDENUMPROC { candidate, _ ->
            val owner = IntByReference()
            User32.INSTANCE.GetWindowThreadProcessId(candidate, owner)
            // The app's window has a title, the hidden helper windows of Java are not visible
            if (owner.value.toLong() == pid && User32.INSTANCE.IsWindowVisible(candidate) && User32.INSTANCE.GetWindowTextLength(candidate) > 0)
                window = candidate
            window == null
        }
        User32.INSTANCE.EnumWindows(isWindowOfPid, null)
        val found = window ?: return false
        val placement = WinUser.WINDOWPLACEMENT()
        User32.INSTANCE.GetWindowPlacement(found, placement)
        if (placement.showCmd == WinUser.SW_SHOWMINIMIZED)
            User32.INSTANCE.ShowWindow(found, WinUser.SW_RESTORE)
        User32.INSTANCE.SetForegroundWindow(found)
        return true
    }
}
