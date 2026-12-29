package sunny.app.sb.vapo.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.util.regex.Pattern

/** Application ID of :androidApp (not its namespace, see androidApp/build.gradle.kts). */
const val TARGET_PACKAGE = "io.github.sununtouch.vapocontrol"

/** How long a screen may take to appear before the journey goes on without it. */
private const val WAIT_MS = 5_000L

/** Matches a text in English or German: the journey follows whatever language the emulator uses. */
private fun text(en: String, de: String): BySelector = By.text(Pattern.compile("^(${Pattern.quote(en)}|${Pattern.quote(de)})$"))

/**
 * Lifts the two gates in front of the app without taps: grants the Bluetooth (and notification)
 * permissions and switches Bluetooth on. The emulator has a virtual Bluetooth adapter; no real
 * device is needed because the journey only uses the simulated demo devices.
 */
fun MacrobenchmarkScope.prepareDevice() {
    for (permission in listOf("BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "POST_NOTIFICATIONS"))
        device.executeShellCommand("pm grant $packageName android.permission.$permission")
    device.executeShellCommand("svc bluetooth enable")
}

/**
 * The startup journey of the profile: start screen → demo devices → demo Volcano → its control
 * page → the history tab. Each step waits for its screen; a missing one (another layout, a page
 * already open) is skipped, so the profile still covers the start.
 */
fun MacrobenchmarkScope.startupJourney() {
    // The tour offer on a fresh installation
    device.wait(Until.findObject(text("No, thanks", "Nein danke")), WAIT_MS)?.click()
    openDemoVolcano(device)
    // The control page of the demo Volcano: its tabs and controls are composed now
    device.waitForIdle()
    device.wait(Until.findObject(text("History", "Verlauf")), WAIT_MS)?.click()
    device.waitForIdle()
}

/** Switches the demo devices on (if needed) in the device search and opens the demo Volcano. */
private fun openDemoVolcano(device: UiDevice) {
    val demoVolcano = By.text(Pattern.compile("^Volcano.*\\((demo|Demo)\\)$"))
    if (!device.wait(Until.hasObject(demoVolcano), WAIT_MS)) {
        // A fresh installation starts in the device search with the demo devices off
        device.findObject(text("Demo devices", "Demo-Geräte"))?.click()
    }
    device.wait(Until.findObject(demoVolcano), WAIT_MS)?.click()
}
