package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Rule
import org.junit.rules.Timeout
import sunny.app.sb.vapo.app.AutoBackupSettings
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.SafetySettings
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BleLog
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.DayKey
import sunny.app.sb.vapo.history.Sample
import sunny.app.sb.vapo.history.Session
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.TimeFormat
import sunny.app.sb.vapo.i18n.formatHour
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.BadgeIcon
import sunny.app.sb.vapo.settings.COLOR_PRESETS
import sunny.app.sb.vapo.settings.HistorySettings
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.settings.WidgetStyle
import sunny.app.sb.vapo.settings.WorkflowListView
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.util.currentTimeMillis
import sunny.app.sb.vapo.util.withUnit
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.Workflow
import sunny.app.sb.vapo.workflow.WorkflowRepository
import sunny.app.sb.vapo.workflow.WorkflowStep
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * What a screen reader gets to know (role, name, state, action), in both languages, and how big the targets are
 * (inbox/vapo-app#146).
 */
@OptIn(ExperimentalTestApi::class)
class AccessibilityTest {
    /** A page that never comes to rest fails here instead of blocking the whole test run. */
    @get:Rule
    val limit: Timeout = Timeout.seconds(60)

    private val noHardware = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan() = flow<BleAdvertisement> { awaitCancellation() }
        }
        override fun connectionTo(address: String): BleConnection = error("no hardware")
    }
    private val scheduler = TestCoroutineScheduler()
    private val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
    private val controller = VapoController(DemoBlePlatform(noHardware, scope) { true }, scope, clock = { scheduler.currentTime })
    private val store = InMemoryTextStore()
    private val settings = SettingsRepository(store, scope)
    private val workflows = WorkflowRepository(store, scope, defaults = { emptyList() })
    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val sessions = SessionRepository(InMemoryTextStore(), sessionScope)

    @AfterTest
    fun stop() {
        scope.cancel()
        sessionScope.cancel()
    }

    /** [page] in German and in English, each time built anew. */
    private fun inBothLanguages(page: @Composable () -> Unit, size: Size = Size(420f, 1_600f), test: SkikoComposeUiTest.(Strings) -> Unit) =
        listOf(De, En).forEach { s ->
            runSkikoComposeUiTest(size, Density(1f)) {
                setContent { CompositionLocalProvider(LocalStrings provides s) { VapoTheme { page() } } }
                waitForIdle()
                test(s)
            }
        }

    private fun SkikoComposeUiTest.named(name: String) = onNode(hasContentDescription(name) and hasClickAction())

    private fun SkikoComposeUiTest.pass(ms: Long) {
        waitForIdle()
        scheduler.advanceTimeBy(ms)
        scheduler.runCurrent()
        waitForIdle()
    }

    private val SemanticsNodeInteraction.node: SemanticsNode get() = fetchSemanticsNode()
    private val SemanticsNodeInteraction.role get() = node.config.getOrNull(SemanticsProperties.Role)
    private val SemanticsNodeInteraction.state get() = node.config.getOrNull(SemanticsProperties.StateDescription)
    private val SemanticsNodeInteraction.ticked get() = node.config.getOrNull(SemanticsProperties.ToggleableState)
    private val SemanticsNodeInteraction.chosen get() = node.config.getOrNull(SemanticsProperties.Selected)

    private fun assertBigEnough(node: SemanticsNode) {
        val area = node.touchBoundsInRoot
        assertTrue(area.width >= 48f && area.height >= 48f, "${node.config} is only $area")
    }

    // --- Workflow list: start and its options ---

    /** The one-line list, connected to the demo Volcano. */
    private fun workflowList(view: WorkflowListView, test: SkikoComposeUiTest.(Strings) -> Unit) {
        scope.launch {
            settings.load()
            workflows.load()
            workflows.save(Workflow(id = "a", name = "Evening", steps = listOf(WorkflowStep.Heater(true), WorkflowStep.Wait(600))))
            settings.update { it.copy(workflowListView = view) }
        }
        scheduler.runCurrent()
        controller.connect(FoundDevice(DemoBlePlatform.VOLCANO_ADDRESS, DemoBlePlatform.VOLCANO_NAME, -40, DeviceModel.VolcanoHybrid))
        scheduler.advanceTimeBy(CONNECT_MS)
        inBothLanguages(
            {
                // As in VapoApp: the start button of the running workflow stops it
                val run by controller.workflowRunner.state.collectAsState()
                val id = (run as? RunState.Running)?.workflow?.id
                CompositionLocalProvider(LocalRunningWorkflow provides RunningWorkflow(id, { controller.workflowRunner.cancel() })) {
                    WorkflowListScreen(controller, workflows, settings, onEdit = {}, onNew = {})
                }
            },
            Size(420f, 900f),
            test,
        )
    }

    private val running get() = controller.workflowRunner.state.value is RunState.Running

    /** Start switches on a heater: only a tap on the button itself may do that, none on or beside the small arrow. */
    @Test
    fun aTapOnOrBesideTheArrowNeverStarts() = workflowList(WorkflowListView.Compact) { s ->
        val arrow = named(s.startOptions)
        val start = named(s.start)
        assertBigEnough(arrow.node)
        assertBigEnough(start.node)
        val area = arrow.node.boundsInRoot
        val startsAt = start.node.boundsInRoot
        assertTrue(startsAt.right <= area.left, "$startsAt overlaps $area")
        // Around the arrow: above and below it, on its edges, in the gap to the start button, in the corners
        val spots = listOf(area.left - 1f, area.left, area.center.x, area.right - 1f, area.right + 3f).flatMap { x ->
            listOf(area.top - 4f, area.top + 1f, area.center.y, area.bottom - 1f, area.bottom + 4f).map { y -> Offset(x, y) }
        }
        spots.forEach { spot ->
            onAllNodes(isRoot()).onFirst().performTouchInput { click(spot) }
            pass(100)
            assertTrue(!running, "started by a tap at $spot, arrow at $area")
            // An open menu lies over the page and would take the next tap
            if (onAllNodesWithText(s.startKeepHeater, substring = true).fetchSemanticsNodes().isNotEmpty()) {
                onAllNodes(isRoot()).onFirst().performTouchInput { click(Offset(5f, 5f)) }
                pass(100)
            }
        }
        arrow.performClick()
        pass(100)
        assertEquals(1, onAllNodesWithText(s.startKeepHeater, substring = true).fetchSemanticsNodes().size, "the arrow opens the menu")
    }

    @Test
    fun theStartButtonStarts() = workflowList(WorkflowListView.Compact) { s ->
        named(s.start).performClick()
        pass(100)
        assertTrue(running)
        assertEquals(Role.Button, named(s.stop).role)
        named(s.stop).performClick()
        pass(5_000)
        assertTrue(!running)
    }

    @Test
    fun theStarSaysWhetherItIsOn() = workflowList(WorkflowListView.Compact) { s ->
        listOf(true, false).forEach { on ->
            named(s.favorite).performClick()
            pass(100)
            assertEquals(Role.Checkbox, named(s.favorite).role)
            assertEquals(ToggleableState(on), named(s.favorite).ticked)
        }
    }

    @Test
    fun aGroupSaysWhetherItIsFoldedAndConnected() = workflowList(WorkflowListView.Grouped) { s ->
        val name = s.allDevices
        val group = onNode(hasText(name, substring = true) and hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
        assertEquals(s.stateOpen, group.state)
        assertEquals(s.groupCollapse, group.node.config[SemanticsActions.OnClick].label)
        assertBigEnough(group.node)
        group.performClick()
        pass(100)
        assertEquals(s.stateFolded, group.state)
        assertEquals(s.groupExpand, group.node.config[SemanticsActions.OnClick].label)
        group.performClick()
        pass(100)
    }

    // --- Dialogs ---

    @Test
    fun symbolsAndColorsOfABadgeHaveNames() {
        val known = KnownDevice("AA", "S&B VOLCANO H", DeviceModel.VolcanoHybrid)
        var saved: KnownDevice? = null
        inBothLanguages({ RenameDialog(known, onSave = { saved = it }, onDismiss = {}) }) { s ->
            val icons = BadgeIcon.entries.filter { it != BadgeIcon.Auto }.map { s.badgeIconName(it) }
            val colors = listOf(s.badgeDefaultColor) + BADGE_COLORS.map { s.colorName(it) } + s.ownColor
            assertEquals((icons + colors).size, (icons + colors).toSet().size, "two choices with the same name")
            assertTrue(colors.none { it.startsWith("#") })
            (icons + colors).forEach { name ->
                assertEquals(Role.RadioButton, named(name).role, name)
                assertBigEnough(named(name).node)
            }
            assertEquals(listOf(s.badgeIconName(BadgeIcon.Desktop), s.badgeDefaultColor), (icons + colors).filter { named(it).chosen == true })
            named(s.badgeIconName(BadgeIcon.Moon)).performScrollTo().performClick()
            named(s.colorName(BADGE_COLORS[3])).performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf(s.badgeIconName(BadgeIcon.Moon), s.colorName(BADGE_COLORS[3])), (icons + colors).filter { named(it).chosen == true })
            onNode(hasText(s.save)).performClick()
            assertEquals(BadgeIcon.Moon to BADGE_COLORS[3], saved?.let { it.badgeIcon to it.badgeColor })
        }
    }

    @Test
    fun theImportDialogSaysWhatIsTicked() {
        val offered = listOf("One", "Two").map { Workflow(id = it, name = it, steps = listOf(WorkflowStep.Wait(5))) }
        var imported: List<String>? = null
        inBothLanguages({ ImportDialog(offered, { list -> imported = list.map { it.name } }, {}) }) { s ->
            fun row(name: String) = onNode(hasText(name) and hasClickAction())
            assertEquals(Role.Checkbox to ToggleableState.On, row("Two").role to row("Two").ticked)
            assertBigEnough(row("Two").node)
            row("Two").performClick()
            waitForIdle()
            assertEquals(ToggleableState.Off, row("Two").ticked)
            onNode(hasText(s.importButton(1))).performClick()
            assertEquals(listOf("One"), imported)
        }
    }

    @Test
    fun theColorWheelCanBeSetWithoutSeeingIt() {
        var picked: Int? = null
        inBothLanguages({ ColorPickerDialog(0xFFFF0000.toInt(), onPick = { picked = it }, onDismiss = {}) }) { s ->
            val wheel = onNode(hasContentDescription(s.hue, substring = true))
            assertEquals("0°, 100 %", wheel.state)
            wheel.performSemanticsAction(SemanticsActions.SetProgress) { it(120f) }
            waitForIdle()
            val paler = wheel.node.config[SemanticsActions.CustomActions].single { it.label == s.lessSaturation }
            runOnIdle { paler.action() }
            waitForIdle()
            assertEquals("120°, 90 %", wheel.state)
            onNode(hasText(s.ok)).performClick()
            assertEquals("#1AFF1A", argbToHex(assertNotNull(picked)))
        }
    }

    // --- Lists of sessions ---

    @Test
    fun comparingSaysWhichSessionsAreTicked() {
        val now = currentTimeMillis()
        runBlocking {
            sessions.load()
            repeat(3) {
                val start = now - (3 - it) * 60_000L
                sessions.save(Session("s$it", "addr", "Volcano", DeviceModel.VolcanoHybrid, start, start + 50_000, List(26) { i -> Sample(i * 2, 150.0 + i, 180.0) }))
            }
        }
        inBothLanguages({ HistoryTab(HistoryNav(), null, sessions, BleLog(), HistorySettings(), {}, { _, _ -> }) }) { s ->
            val folds = onNode(hasText(s.today) and hasClickAction())
            assertEquals(s.stateOpen, folds.state)
            onNode(hasContentDescription(s.compareSessions)).performClick()
            waitForIdle()
            // Filter chips have the role of a checkbox too, but say "selected" (Material)
            val boxes = onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState),
            )
            fun ticks() = boxes.fetchSemanticsNodes().map { it.config[SemanticsProperties.ToggleableState] }
            // The heading of the group first
            assertEquals(List(4) { ToggleableState.Off }, ticks())
            boxes[2].performClick()
            waitForIdle()
            assertEquals(listOf(ToggleableState.Indeterminate, ToggleableState.Off, ToggleableState.On, ToggleableState.Off), ticks())
            boxes.onFirst().performClick()
            waitForIdle()
            assertEquals(List(4) { ToggleableState.On }, ticks())
        }
    }

    // --- Buttons that repeat ---

    @Test
    fun aStepButtonSaysWhenItsLimitIsReachedAndWorksWithTheKeyboard() {
        var value by mutableIntStateOf(8)
        inBothLanguages({ Column { StepperGroup(value, { value = it }, 1..10, "%") } }) { s ->
            value = 8
            waitForIdle()
            val more = onNode(hasContentDescription(s.increaseBy(withUnit(1, "%"))))
            val less = onNode(hasContentDescription(s.decreaseBy(withUnit(1, "%"))))
            assertBigEnough(more.node)
            more.assertIsEnabled().requestFocus()
            more.assertIsFocused()
            more.performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            more.performKeyInput { pressKey(Key.Spacebar) }
            waitForIdle()
            assertEquals(10, value)
            more.assertIsNotEnabled()
            more.performClick()
            waitForIdle()
            assertEquals(10, value)
            less.assertIsEnabled()
        }
    }

    // --- Sliders and choices ---

    /** Every slider says its value in words and, when that does not tell it, what it changes. */
    private fun assertSlidersSpeak(atLeast: Int, s: Strings, test: SkikoComposeUiTest) {
        val sliders = test.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).fetchSemanticsNodes()
        assertTrue(sliders.size >= atLeast, "only ${sliders.size} sliders in $s")
        sliders.forEach { slider ->
            val value = slider.config.getOrNull(SemanticsProperties.StateDescription).orEmpty()
            val name = slider.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull().orEmpty()
            assertTrue(value.any { it.isDigit() }, "no value: ${slider.config}")
            assertTrue((name + value).count { it.isLetter() } >= 4, "no name: ${slider.config}")
        }
    }

    @Test
    fun theSlidersOfTheSettingsHaveNamesAndValues() {
        val on = AppSettings(
            safety = SafetySettings(maxTargetOn = true, heatWarnOn = true, heatOffAfterWarn = true),
            readyNotification = true,
            waitReminder = true,
            demoDevices = true,
        )
        inBothLanguages({ SafetySettingsScreen(on, {}, null) {} }) { s -> assertSlidersSpeak(4, s, this) }
        inBothLanguages({ NotificationSettingsScreen(on, {}, onOpenWidgets = {}, onAddTile = {}, onBack = {}) }) { s -> assertSlidersSpeak(1, s, this) }
        inBothLanguages({ RemindersSettingsScreen(on, {}, onTryReminder = {}, onBack = {}) }) { s -> assertSlidersSpeak(1, s, this) }
        inBothLanguages({ AutoBackupCard(AutoBackupSettings(enabled = true), {}, {}, {}) }) { s -> assertSlidersSpeak(1, s, this) }
    }

    @Test
    fun theDesignPageSaysWhichPaletteIsChosen() {
        // Without steam: its live preview never comes to rest, and waitForIdle would wait for ever
        settings.update { it.copy(steamOnControl = false, steamAnimation = false) }
        inBothLanguages({ DesignScreen(settings, dynamicAvailable = false) {} }, Size(420f, 3_000f)) { s ->
            assertSlidersSpeak(8, s, this)
            val names = COLOR_PRESETS.map { s.presetName(it.id) }
            fun tile(name: String) = onNode(hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            names.forEach { assertBigEnough(tile(it).node) }
            tile(names[1]).performClick()
            waitForIdle()
            assertEquals(listOf(names[1]), names.filter { tile(it).chosen == true })
        }
    }

    @Test
    fun theColorsOfTheWidgetsHaveNames() {
        settings.update { it.copy(widgetStyle = WidgetStyle.Custom, widgetColorByFunction = true) }
        inBothLanguages({ WidgetSettingsScreen(settings, workflows, null, null) {} }, Size(420f, 3_000f)) { s ->
            assertSlidersSpeak(1, s, this)
            val black = named(s.colorName("#000000"))
            assertEquals(Role.RadioButton, black.role)
            assertBigEnough(black.node)
            black.performClick()
            waitForIdle()
            assertEquals(true, black.chosen)
            val heater = onNode(hasText(s.fnHeater) and hasClickAction())
            assertEquals(Role.Button to s.chooseColor, heater.role to heater.node.config[SemanticsActions.OnClick].label)
            assertBigEnough(heater.node)
        }
    }

    /**
     * Each slider on the page moves with the arrow keys, one step there and back. One that is rounded to coarse steps used to
     * stay where it was.
     */
    private fun SkikoComposeUiTest.assertArrowKeysMove(atLeast: Int, s: Strings) {
        val sliders = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        val count = sliders.fetchSemanticsNodes().size
        assertTrue(count >= atLeast, "only $count sliders in $s")
        repeat(count) { i ->
            val slider = sliders[i]
            fun press(key: Key): String? {
                slider.performKeyInput { pressKey(key) }
                waitForIdle()
                return slider.state
            }
            slider.requestFocus()
            val before = slider.state
            val less = press(Key.DirectionLeft)
            val more = press(Key.DirectionRight)
            // At its lower end it only goes up
            assertTrue(less != before || more != before, "stuck at $before")
            if (less != before && more?.contains('°') != true)
                assertEquals(before, more)
        }
    }

    @Test
    fun everySliderMovesWithTheArrowKeys() {
        var shown by mutableStateOf(
            AppSettings(
                safety = SafetySettings(maxTargetOn = true, heatWarnOn = true, heatOffAfterWarn = true),
                readyNotification = true, waitReminder = true, demoDevices = true,
            ),
        )
        val change: ((AppSettings) -> AppSettings) -> Unit = { shown = it(shown) }
        inBothLanguages({ SafetySettingsScreen(shown, change, null) {} }) { s -> assertArrowKeysMove(4, s) }
        inBothLanguages({ NotificationSettingsScreen(shown, change, onOpenWidgets = {}, onAddTile = {}, onBack = {}) }) { s -> assertArrowKeysMove(1, s) }
        inBothLanguages({ RemindersSettingsScreen(shown, change, onTryReminder = {}, onBack = {}) }) { s -> assertArrowKeysMove(1, s) }
        var backup by mutableStateOf(AutoBackupSettings(enabled = true))
        inBothLanguages({ AutoBackupCard(backup, { backup = it(backup) }, {}, {}) }) { s -> assertArrowKeysMove(1, s) }
        settings.update { it.copy(steamOnControl = false, steamAnimation = false) }
        inBothLanguages({ DesignScreen(settings, dynamicAvailable = false) {} }, Size(420f, 3_000f)) { s -> assertArrowKeysMove(8, s) }
        inBothLanguages({ WidgetSettingsScreen(settings, workflows, null, null) {} }, Size(420f, 3_000f)) { s -> assertArrowKeysMove(1, s) }
    }

    // --- Charts ---

    /** Hundreds of colored cells are one sentence, with the hours by the clock of the phone. */
    @Test
    fun theHeatMapNamesItsStrongestHours() {
        val midnight = DayKey.of(DayKey.of(currentTimeMillis()).epoch() - 1).epoch()
        runBlocking {
            sessions.load()
            sessions.save(Session("s", "addr", "Volcano", DeviceModel.VolcanoHybrid, midnight, midnight + 600_000, List(300) { i -> Sample(i * 2, 180.0, 180.0, heater = true) }))
        }
        try {
            TimeFormat.use24Hour = false
            inBothLanguages({ StatsScreen(sessions) {} }, Size(420f, 3_000f)) { s ->
                onNode(hasText(s.heatDayHour)).performClick()
                waitForIdle()
                val said = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription)).fetchSemanticsNodes()
                    .flatMap { it.config[SemanticsProperties.ContentDescription] }
                assertTrue(said.any { it.startsWith(s.chartSummary(emptyList())) && formatHour(0) in it }, "$said")
            }
        } finally {
            TimeFormat.use24Hour = true
        }
    }

    private companion object {
        /** Enough for the demo device to connect and report its state. */
        const val CONNECT_MS = 3_000L
    }
}
