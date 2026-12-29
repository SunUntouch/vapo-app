package sunny.app.sb.vapo.util

/**
 * What the app writes into the log of the system: logcat on Android, the console of the desktop app. Other people can get to see
 * that log, for example in a bug report of the phone, so the version users install writes only fixed texts there: no Bluetooth
 * data, no addresses of devices or folders, no names (inbox/vapo-app#143). Everything else is kept for test builds. What helps the
 * user stays inside the app: the Bluetooth log and the run log on the history page.
 *
 * The app logs only through this class; `SystemLogCallsTest` finds every other call.
 *
 * @param detailed true in a test build, which writes everything
 * @param write writes one line for the given tag; the last value is true for a warning
 */
class SystemLog(private val detailed: Boolean, private val write: (tag: String, text: String, warning: Boolean) -> Unit) {
    /** A fixed [text] that says nothing about the user, their devices or folders. */
    fun note(tag: String, text: String, warning: Boolean = false) = write(tag, text, warning)

    /** A text that can hold such data; it is not even put together outside a test build. */
    fun detail(tag: String, text: () -> String) {
        if (detailed)
            write(tag, text(), false)
    }

    /**
     * [what] (a fixed text) failed because of [error]. The message of an error often names the folder or the device, so
     * outside a test build only the kinds of the errors are written, e.g. "SecurityException < IOException".
     */
    fun failure(tag: String, what: String, error: Throwable) =
        write(tag, "$what: " + if (detailed) error.stackTraceToString() else kinds(error), true)

    /** The class of [error] and of the errors behind it. */
    private fun kinds(error: Throwable): String =
        generateSequence(error) { it.cause }.take(MAX_CAUSES).joinToString(" < ") { it::class.simpleName ?: "?" }

    companion object {
        /** Errors can name each other as their cause. */
        private const val MAX_CAUSES = 5
    }
}
