package sunny.app.sb.vapo.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import sunny.app.sb.vapo.app.AppNotice
import sunny.app.sb.vapo.app.SafetyEvent
import sunny.app.sb.vapo.device.OffEvent
import sunny.app.sb.vapo.device.SwitchPart
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.settings.AppSettings

/** The runtime alerts of the desktop app (inbox/vapo-app#116) with a fake tray and a fake tone. */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopAlertsTest {

    private class FakeTray : DesktopNotifier {
        val shown = mutableListOf<Pair<String, String>>()
        override fun show(title: String, text: String, warning: Boolean) {
            shown += title to text
        }
    }

    private val tray = FakeTray()
    private var tones = 0
    private var settings = AppSettings(waitReminder = true, waitReminderIntervalSec = 30)
    private val alerts = DesktopAlerts(tray, { tones++ }, settings = { settings })

    @Test
    fun warnEventShowsOneNotification() = runTest {
        val events = MutableSharedFlow<SafetyEvent>()
        backgroundScope.launch { alerts.followSafety(events) }
        runCurrent()
        events.emit(SafetyEvent.Warn(minutes = 15, offInMin = 5))
        runCurrent()
        val s = stringsFor(settings.language)
        assertEquals(listOf(s.safetyWarnTitle(15) to s.safetyWarnTextOff(5)), tray.shown)
        // Cleared has nothing to remove on the PC; the switch-off is a second notification
        events.emit(SafetyEvent.Cleared)
        events.emit(SafetyEvent.HeaterOff())
        runCurrent()
        assertEquals(2, tray.shown.size)
        assertEquals(s.safetyHeaterOffTitle, tray.shown.last().first)
    }

    /** inbox/vapo-app#137: the switch-off that is not confirmed reaches the user also while the window is minimized. */
    @Test
    fun openAndLateSwitchOffsAreShown() = runTest {
        val events = MutableSharedFlow<OffEvent>()
        backgroundScope.launch { alerts.follow(emptyFlow(), events, emptyFlow()) }
        runCurrent()
        events.emit(OffEvent.Unconfirmed(SwitchPart.Heater))
        events.emit(OffEvent.OffLate(SwitchPart.Pump))
        events.emit(OffEvent.TakenOver(SwitchPart.Heater))
        runCurrent()
        val s = stringsFor(settings.language)
        assertEquals(
            listOf(
                s.switchOffOpenTitle(SwitchPart.Heater) to s.switchOffOpenText,
                s.switchedOffLate(SwitchPart.Pump) to s.switchedOffLateText,
            ),
            tray.shown,
        )
    }

    private val hint = AppNotice.Hint("Bong", "Lid on")
    private val finished = AppNotice.RunEnded("Vapo Control", "Bong finished", cancelled = false, toldAsConnectionLost = false)
    private val stopped = finished.copy(text = "Bong stopped", cancelled = true)
    private val ready = AppNotice.Ready("Ready", "180 °C")

    private fun TestScope.shown(vararg notices: AppNotice): List<Pair<String, String>> {
        tray.shown.clear()
        backgroundScope.launch { alerts.followNotices(flowOf(*notices)) }
        runCurrent()
        return tray.shown.toList()
    }

    /** inbox/vapo-app#148: the settings page "Notifications" did nothing on the PC. */
    @Test
    fun optionalNotificationsAreShown() = runTest {
        assertEquals(
            listOf("Bong" to "Lid on", "Vapo Control" to "Bong finished", "Vapo Control" to "Bong stopped", "Ready" to "180 °C"),
            shown(hint, finished, stopped, ready),
        )
        // The window shows the hint itself, and the user has just pressed "stop" there
        alerts.windowInFront = true
        assertEquals(listOf("Vapo Control" to "Bong finished", "Ready" to "180 °C"), shown(hint, finished, stopped, ready))
    }

    @Test
    fun aLostConnectionAndItsWorkflowAreOneMessage() = runTest {
        val s = stringsFor(settings.language)
        val lost = AppNotice.ConnectionLost("Connection lost", "Volcano is gone.", workflow = "Bong")
        assertEquals(
            listOf("Connection lost" to "Volcano is gone. " + s.workflowEndedToo("Bong")),
            shown(lost, finished.copy(toldAsConnectionLost = true)),
        )
        assertEquals(listOf("Connection lost" to "Volcano is gone."), shown(lost.copy(workflow = null)))
    }

    /** Closing the app stops the workflow and disconnects: no message about what the user just did. */
    @Test
    fun whileClosingNothingIsShown() = runTest {
        alerts.closing = true
        assertEquals(emptyList(), shown(finished, ready, AppNotice.ConnectionLost("Connection lost", "", workflow = null)))
    }

    @Test
    fun reminderRepeatsWhileWaitingAndStopsOnContinue() = runTest {
        val waiting = MutableStateFlow(false)
        backgroundScope.launch { alerts.followReminder(waiting) }
        runCurrent()
        assertEquals(0, tones)
        waiting.value = true
        runCurrent()
        assertEquals(1, tones, "right away")
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(2, tones, "after one interval")
        waiting.value = false
        runCurrent()
        advanceTimeBy(300_000)
        runCurrent()
        assertEquals(2, tones, "no tone after continue")
    }

    @Test
    fun reminderSwitchedOffPlaysNothing() = runTest {
        settings = settings.copy(waitReminder = false)
        val waiting = MutableStateFlow(true)
        backgroundScope.launch { alerts.followReminder(waiting) }
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(0, tones)
    }

    @Test
    fun toneSamplesAreAudible() {
        val pcm = SineTone.pcm()
        // 350 ms of 16-bit mono at 44.1 kHz, not silent
        assertEquals((44_100 * 350 / 1_000) * 2, pcm.size)
        assertTrue(pcm.any { it != 0.toByte() })
    }
}
