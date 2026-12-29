package sunny.app.sb.vapo.desktop

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import sunny.app.sb.vapo.ble.BleLog
import sunny.app.sb.vapo.util.SystemLog

/** Whether the app was started with the developer tools (`./gradlew :desktopApp:run -PvapoDevTools`). */
internal val devTools: Boolean = System.getProperty("vapo.devTools") == "true"

/** The way to the console. Only a start with [devTools] writes details there, see [SystemLog]. */
internal val systemLog = SystemLog(detailed = devTools) { tag, text, _ -> println("$tag: $text") }

/**
 * What the BLE helper logs. The lines name the addresses of the devices, so they go into the Bluetooth log inside the app, where
 * the user finds them when a device stays connected, and to the console only with the developer tools.
 */
internal class HelperLog(private val console: SystemLog = systemLog) {
    private val waiting = Channel<String>(Channel.UNLIMITED)

    /** The lines for the app, also those from before it was ready to show them. */
    val lines: ReceiveChannel<String> get() = waiting

    fun add(line: String) {
        console.detail("BLE") { line }
        waiting.trySend(line)
    }

    /** Shows the lines in the Bluetooth log of the app, as they are: they already name the helper. Runs until it is cancelled. */
    suspend fun showIn(log: BleLog) {
        for (line in waiting) log.info(line)
    }
}
