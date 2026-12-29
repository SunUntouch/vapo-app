package sunny.app.sb.vapo.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import sunny.app.sb.vapo.app.TutorialStep
import sunny.app.sb.vapo.app.TutorialView
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.settings.AppSettings

/** The desktop app offers only settings that do something there (inbox/vapo-app#148); the texts are the English ones. */
@OptIn(ExperimentalTestApi::class)
class PcSettingsTest {
    private var settings by mutableStateOf(AppSettings(readyNotification = true, waitReminder = true))
    private var onPc by mutableStateOf(true)

    /** Every setting that only does something on a phone. */
    private val phoneOnly = with(En) {
        listOf(keepScreenOn, "Material You", widgets, addQuickTile, voiceControl, launcherShortcuts, waitReminderWatch)
    }

    private fun ComposeUiTest.show(page: @Composable () -> Unit) = setContent {
        CompositionLocalProvider(LocalStrings provides En, LocalOnPc provides onPc) { VapoTheme(settings.theme) { page() } }
    }

    private fun ComposeUiTest.assertShown(texts: List<String>, shown: Boolean) {
        waitForIdle()
        texts.forEach { onAllNodesWithText(it).assertCountEquals(if (shown) 1 else 0) }
    }

    @Test
    fun theNotificationsPageHasOnlyTheNotifications() = runComposeUiTest {
        show { NotificationSettingsScreen(settings, { settings = it(settings) }, onOpenWidgets = {}, onAddTile = {}, onBack = {}) }
        val everywhere = with(En) { listOf(readyNotification, notifyWorkflowEnd, notifyWorkflowHints, notifyConnectionLost) }
        val phone = with(En) { listOf(widgets, addQuickTile, voiceControl, launcherShortcuts, readyNotificationHint, pageNotifications) }
        assertShown(everywhere, true)
        assertShown(phone, false)
        onPc = false
        assertShown(everywhere + phone, true)
    }

    @Test
    fun theReminderSaysNothingOfWatchAndVibration() = runComposeUiTest {
        show { RemindersSettingsScreen(settings, { settings = it(settings) }, onTryReminder = {}, onBack = {}) }
        assertShown(listOf(En.waitReminderWatch, En.waitReminderHint), false)
        assertShown(listOf(En.waitReminderHintPc), true)
        onPc = false
        assertShown(listOf(En.waitReminderWatch, En.waitReminderHint), true)
    }

    @Test
    fun theMainPageHasNoScreenSetting() = runComposeUiTest {
        show { AppSettingsScreen(settings, { settings = it(settings) }, SettingsNav(), SettingsActions(), dynamicAvailable = false) }
        assertShown(listOf(En.keepScreenOn, En.pageNotifications), false)
        onPc = false
        assertShown(listOf(En.keepScreenOn, En.pageNotifications), true)
    }

    @Test
    fun theSearchFindsOnlyWhatIsThere() {
        fun titles(onPc: Boolean) = searchIndex(En, SettingsActions(addTile = {}), onPc).map { it.title }
        assertEquals(emptyList(), phoneOnly.filter { it in titles(onPc = true) })
        assertEquals(emptyList(), (phoneOnly - En.waitReminderWatch).filter { it !in titles(onPc = false) })
        assertTrue(searchIndex(En, SettingsActions(), onPc = true).none { it.where == En.pageNotifications })
    }

    @Test
    fun theDataStaysOnTheDeviceItIsOn() = runComposeUiTest {
        show { AboutDialog("1.0", installSource = null) {} }
        assertShown(listOf(En.aboutPrivacyPc), true)
        assertShown(listOf(En.aboutPrivacy), false)
        onPc = false
        assertShown(listOf(En.aboutPrivacy), true)
        assertShown(listOf(En.aboutPrivacyPc), false)
    }

    /** The guided tour leads through the same pages. */
    @Test
    fun theTourSpeaksOfNoPhoneOnThePc() {
        val view = TutorialView(onPc = true)
        val phoneWords = listOf("widget", "phone", "handy", "screen stays on", "Bildschirm anbleibt")
        listOf(En, De).forEach { s ->
            assertTrue(phoneWords.any { it in s.tutorialText(TutorialStep.SettingsControl, TutorialView()) }, "missing on the phone")
            TutorialStep.entries.forEach { step ->
                val text = listOfNotNull(s.tutorialTitle(step, view), s.tutorialText(step, view), s.tutorialAction(step, view)).joinToString(" ")
                assertEquals(emptyList(), phoneWords.filter { text.contains(it, ignoreCase = true) }, "$step: $text")
            }
        }
    }
}
