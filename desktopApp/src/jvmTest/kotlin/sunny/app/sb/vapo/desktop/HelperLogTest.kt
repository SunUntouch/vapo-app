package sunny.app.sb.vapo.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.ble.BleLog
import sunny.app.sb.vapo.util.SystemLog

/** The lines of the BLE helper name device addresses: for the user in the app, not for the console (inbox/vapo-app#143). */
class HelperLogTest {
    private val console = mutableListOf<String>()
    private val line = "helper: disconnect AA:BB:CC:DD:EE:FF: 3 s later Windows says STILL CONNECTED"

    private fun log(detailed: Boolean) = HelperLog(SystemLog(detailed) { _, text, _ -> console += text })

    @Test
    fun theInstalledAppShowsThemOnlyInTheApp() {
        val log = log(detailed = false)
        log.add(line)
        assertEquals(emptyList(), console)
        assertEquals(line, log.lines.tryReceive().getOrNull())
        assertNull(log.lines.tryReceive().getOrNull())
    }

    @Test
    fun theDeveloperToolsShowThemInTheConsoleAsWell() {
        val log = log(detailed = true)
        log.add(line)
        assertEquals(listOf(line), console)
        assertEquals(line, log.lines.tryReceive().getOrNull())
    }

    /** The lines already say that they come from the helper: they read "helper: helper: disconnect …" (inbox/vapo-app#146). */
    @Test
    fun theAppShowsTheLinesAsTheyAre() = runTest {
        val log = log(detailed = false)
        val shown = BleLog()
        backgroundScope.launch { log.showIn(shown) }
        log.add(line)
        log.add("helper ended")
        testScheduler.runCurrent()
        assertEquals(listOf(line, "helper ended"), shown.entries.value.map { it.text })
    }

    /** The tests run like the installed app: without the property of the developer tools. */
    @Test
    fun withoutTheDeveloperToolsThereAreNoDetails() = assertFalse(devTools)
}
