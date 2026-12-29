package sunny.app.sb.vapo.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import sunny.app.sb.vapo.app.maintenanceOf
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.i18n.epochOfDate
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.MaintenanceTask
import sunny.app.sb.vapo.settings.MaintenanceUnit
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.ui.theme.parseHexColor
import sunny.app.sb.vapo.ui.theme.toHsl

/** Small faults of single pages and cards (inbox/vapo-app#150). The texts are the English ones. */
@OptIn(ExperimentalTestApi::class)
class SmallFixesTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val store = InMemoryTextStore()
    private val repo = SettingsRepository(store, scope).also { runBlocking { it.load() } }
    private val sessions = SessionRepository(store, scope).also { runBlocking { it.load() } }

    @AfterTest
    fun stop() = scope.cancel()

    // --- Quick temperatures ---

    @Test
    fun aQuickTemperatureInFahrenheitStaysAsItWasChosen() {
        val f = TempUnit.Fahrenheit
        val chosen = listOf(359, 360, 361, 355).fold(listOf(180.0)) { list, shown -> list.withQuickTemp(shown, f) }
        assertEquals(listOf(355, 356, 359, 360, 361), chosen.map(f::whole))
        assertEquals(chosen, chosen.withQuickTemp(356, f), "180 °C is 356 °F already")
        assertEquals(chosen.sorted(), chosen)
        assertEquals(listOf(180.0, 185.0), listOf(180.0).withQuickTemp(185, TempUnit.Celsius))
    }

    @Test
    fun aQuickTemperatureInFahrenheitIsAddedAndRemoved() = runComposeUiTest {
        var settings by mutableStateOf(AppSettings(quickTemps = listOf(181.7, 180.0)))
        setContent {
            CompositionLocalProvider(LocalTempUnit provides TempUnit.Fahrenheit) { QuickTempChips(settings) { settings = it(settings) } }
        }
        onNodeWithText("359\u202F°F").performClick()
        assertEquals(listOf(180.0), settings.quickTemps)
        onNodeWithText(En.quickTempAdd).performClick()
        // Starts 10 ° above the highest one (356 °F)
        onNode(hasText(En.quickTempAdd) and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog())).performClick()
        waitForIdle()
        assertEquals(listOf(356, 366), settings.quickTemps.map(TempUnit.Fahrenheit::whole))
        onNodeWithText("366\u202F°F").assertExists()
    }

    // --- Design ---

    private fun ComposeUiTest.slide(slider: Int, to: Float) {
        val sliders = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        sliders[slider].performSemanticsAction(SemanticsActions.SetProgress) { it(to) }
        waitForIdle()
    }

    /** Grey has no hue; read back from the color, the slider went to red and stayed there. */
    @Test
    fun anOwnColorKeepsItsHueWithoutSaturation() = runComposeUiTest {
        setContent { DesignScreen(repo, dynamicAvailable = true, onBack = {}) }
        val saturation = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).fetchSemanticsNodes()
            .indexOfFirst { it.config[SemanticsProperties.ProgressBarRangeInfo].let { r: ProgressBarRangeInfo -> r.range == 0f..1f } }
        val hue = saturation - 1
        slide(hue, 210f)
        slide(saturation, 0f)
        assertEquals(0f, parseHexColor(repo.settings.value.theme.primary).toHsl().s)
        slide(saturation, 0.8f)
        assertEquals(210f, parseHexColor(repo.settings.value.theme.primary).toHsl().h, 1.5f)
    }

    @Test
    fun highContrastIsOffLimitsWithMaterialYou() = runComposeUiTest {
        repo.updateTheme { it.copy(highContrast = true, dynamicColor = true) }
        setContent { DesignScreen(repo, dynamicAvailable = true, onBack = {}) }
        val switch = onNode(isToggleable() and hasText(En.highContrast))
        switch.assertIsNotEnabled()
        onNodeWithText(En.highContrastFixed, useUnmergedTree = true).assertExists()
        repo.updateTheme { it.copy(dynamicColor = false) }
        waitForIdle()
        switch.assertIsEnabled()
        assertTrue(repo.settings.value.theme.highContrast, "the choice is kept")
    }

    // --- Maintenance ---

    private val screens = MaintenanceTask("s", "Screens", every = 3, doneAt = 1_000, unit = MaintenanceUnit.Days)
    private var settings by mutableStateOf(AppSettings(maintenanceReminders = true, maintenance = mapOf("A" to listOf(screens, screens.copy(id = "t")))))
    private var undo: (() -> Unit)? = null

    @Composable
    private fun Maintenance(card: @Composable () -> Unit) =
        CompositionLocalProvider(LocalSessions provides sessions, LocalUndoOffer provides { _, back -> undo = back }, content = card)

    private fun doneAt() = settings.maintenance.getValue("A").map { it.doneAt }

    /** One tap ended a count of weeks. */
    @Test
    fun aTaskMarkedAsDoneCanBeTakenBack() = runComposeUiTest {
        setContent { Maintenance { MaintenanceCard("A", DeviceModel.Venty, settings, { settings = it(settings) }) } }
        onAllNodes(hasContentDescription(En.maintenanceDone))[0].performClick()
        waitForIdle()
        assertTrue(doneAt()[0] > 1_000 && doneAt()[1] == 1_000L, "${doneAt()}")
        checkNotNull(undo)()
        assertEquals(listOf(1_000L, 1_000L), doneAt())
        assertTrue(maintenanceOf(settings.maintenance.getValue("A"), emptyList(), "A", 1_000 + 4 * 86_400_000L).all { it.due })
    }

    @Test
    fun undoLeavesATaskAloneThatWasDoneAgainSince() {
        val done = settings.maintenanceDone("A", screens, 5_000).maintenanceDone("A", screens, 9_000)
        assertEquals(9_000, done.maintenanceUndone("A", screens, 5_000).maintenance.getValue("A")[0].doneAt)
    }

    @Test
    fun aNewTaskIsNotCalledEdit() = runComposeUiTest {
        setContent { Maintenance { MaintenanceCard("A", DeviceModel.Venty, settings, { settings = it(settings) }) } }
        onNodeWithText(En.maintenanceAdd).performClick()
        onNodeWithText(En.maintenanceNew).assertExists()
    }

    // --- Time ---

    @Test
    fun thePagesNoticeMidnight() = runComposeUiTest {
        val evening = epochOfDate(2026, 11, 3) - 60_000L
        var clock = evening
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        setContent { CompositionLocalProvider(LocalLifecycleOwner provides owner) { Text("at " + rememberNow { clock }) } }
        clock = evening + 30_000L
        mainClock.advanceTimeBy(35_000)
        onNodeWithText("at $evening").assertExists("the same day: nothing to work out again")
        clock = evening + 90_000L
        mainClock.advanceTimeBy(35_000)
        onNodeWithText("at $clock").assertExists()
        // On coming back at once
        owner.lifecycle.currentState = Lifecycle.State.CREATED
        waitForIdle()
        clock += 86_400_000L
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        waitForIdle()
        onNodeWithText("at $clock").assertExists()
    }

    @Test
    fun aNewChartCountsInSeconds() {
        assertEquals(listOf("now", "−20\u202Fs", "−1\u202Fmin", "−3\u202Fmin"), listOf(-5, -20, -60, -170).map { relativeLabel(En, it) })
    }
}
