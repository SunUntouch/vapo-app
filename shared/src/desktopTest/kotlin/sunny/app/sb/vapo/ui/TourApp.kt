package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.test.AfterTest
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import sunny.app.sb.vapo.app.FoundDevice
import sunny.app.sb.vapo.app.TUTORIAL_ADVANCE_DELAY_MS
import sunny.app.sb.vapo.app.TutorialSection
import sunny.app.sb.vapo.app.TutorialStep
import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.app.TutorialView
import sunny.app.sb.vapo.app.VapoController
import sunny.app.sb.vapo.ble.BleAdvertisement
import sunny.app.sb.vapo.ble.BleConnection
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.ble.BleScanner
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.history.SessionRepository
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.TempUnitSetting
import sunny.app.sb.vapo.i18n.stringsFor
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.sim.DemoBlePlatform
import sunny.app.sb.vapo.sim.SimulatedVenty
import sunny.app.sb.vapo.sim.SimulatedVolcano
import sunny.app.sb.vapo.storage.InMemoryTextStore
import sunny.app.sb.vapo.ui.tour.LocalTourTargets
import sunny.app.sb.vapo.ui.tour.TourTargets
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.WorkflowRepository

/** How the app looks on one walk. */
internal data class Look(
    val name: String,
    val size: IntSize = PHONE,
    val fontScale: Float = 1f,
    val language: AppLanguage = AppLanguage.English,
    val fahrenheit: Boolean = false,
    val onPc: Boolean = false,
    val configure: (AppSettings) -> AppSettings = { it },
) {
    override fun toString() = name
}

internal val PHONE = IntSize(412, 890)
internal val PHONE_LANDSCAPE = IntSize(890, 412)
internal val PC = IntSize(1_280, 800)

/** The real app in a headless scene for the tests of the guided tour, with demo devices, two real ones and its own clock. */
@OptIn(ExperimentalTestApi::class)
internal open class TourApp {
    /** What the app tried to connect besides the demo devices. */
    protected val realConnections = mutableListOf<String>()

    /** The real devices as they are, by address; kept over an end of the app. */
    protected val real = mutableMapOf<String, BleConnection>()

    /** Two real devices near the user. */
    protected val hardware = object : BlePlatform {
        override val scanner = object : BleScanner {
            override fun scan() = flow {
                emit(BleAdvertisement(REAL_VOLCANO.address, REAL_VOLCANO.name, REAL_VOLCANO.rssi))
                emit(BleAdvertisement("R:2", "S&B VY123", -50))
                awaitCancellation()
            }
        }

        override fun connectionTo(address: String): BleConnection {
            realConnections += address
            return real.getOrPut(address) { if (address == REAL_VOLCANO.address) SimulatedVolcano(app.scope) else SimulatedVenty(app.scope) }
        }
    }

    protected lateinit var look: Look
    protected val s: Strings get() = stringsFor(look.language)
    protected lateinit var app: App

    /** One start of the app; a second one with the same [store] is the app after its end. */
    protected inner class App(val store: InMemoryTextStore = InMemoryTextStore()) {
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
        val controller: VapoController = VapoController(DemoBlePlatform(hardware, scope) { tour() }, scope, clock = { scheduler.currentTime }, recordStopOnHeaterOff = { true })
        val settings = SettingsRepository(store, scope)
        val workflows = WorkflowRepository(store, scope, defaults = { DefaultWorkflows.all(s) })
        val sessions = SessionRepository(store, scope)
        val backStack = BackStack()
        var targets: TourTargets? = null
        var registry by mutableStateOf<SaveableStateRegistry?>(SaveableStateRegistry(null) { true })
        var size by mutableStateOf(look.size)

        fun tour(): Boolean = controller.tutorialActive.value

        fun load() {
            scope.launch {
                settings.load()
                workflows.load()
                sessions.load()
            }
            scheduler.runCurrent()
        }
    }

    protected val step get() = TutorialStep.fromName(app.settings.settings.value.tutorial.step)
    protected val demo get() = assertNotNull(app.controller.activeDevice.value).also { assertTrue(DemoBlePlatform.isDemo(it.address)) }
    protected val target get() = assertNotNull(app.targets).let { t -> t.usable?.let(t::boundsOf) }

    @AfterTest
    fun stop() = app.scope.cancel()

    protected fun walk(look: Look, test: SkikoComposeUiTest.() -> Unit) {
        this.look = look
        app = App()
        app.load()
        app.settings.update {
            look.configure(it.copy(language = look.language, tempUnit = if (look.fahrenheit) TempUnitSetting.Fahrenheit else TempUnitSetting.Celsius))
        }
        app.scheduler.runCurrent()
        runSkikoComposeUiTest(Size(1_300f, 1_300f), Density(1f, look.fontScale)) {
            show()
            test()
        }
    }

    protected var shown by mutableStateOf<App?>(null)

    protected fun SkikoComposeUiTest.show() {
        shown = app
        setContent {
            val app = shown ?: return@setContent
            app.registry?.let {
                CompositionLocalProvider(
                    LocalSaveableStateRegistry provides it,
                    LocalWindowInfo provides object : WindowInfo {
                        override val isWindowFocused = true
                        override val containerSize = app.size
                    },
                ) {
                    Box(Modifier.size(app.size.width.dp, app.size.height.dp)) {
                        VapoApp(
                            app.controller, app.workflows, app.settings,
                            backHandler = { enabled, onBack ->
                                app.targets = LocalTourTargets.current
                                app.backStack.Handler(enabled, onBack)
                            },
                            sessions = app.sessions,
                            onPc = look.onPc,
                        )
                    }
                }
            }
        }
        pass(0)
    }

    /** [ms] of app time pass, then the pages show it. */
    protected fun SkikoComposeUiTest.pass(ms: Long) {
        waitForIdle()
        app.scheduler.advanceTimeBy(ms)
        app.scheduler.runCurrent()
        waitForIdle()
    }

    /** The app and the pages have reacted to everything, the glide of the hole is over. */
    protected fun SkikoComposeUiTest.settle() {
        pass(3_000)
        mainClock.advanceTimeBy(400)
        pass(100)
    }

    /** Time for the tour to move on by itself. */
    protected fun SkikoComposeUiTest.waitForNextStep() {
        pass(3_000)
        mainClock.advanceTimeBy(TUTORIAL_ADVANCE_DELAY_MS + 200)
        settle()
    }

    protected fun SkikoComposeUiTest.turn() {
        val saved = checkNotNull(app.registry).performSave()
        app.registry = null
        waitForIdle()
        app.size = IntSize(app.size.height, app.size.width)
        app.registry = SaveableStateRegistry(saved) { true }
        settle()
    }

    /** The system ends the app; the user starts it again and goes on with the tour. */
    protected fun SkikoComposeUiTest.endAndStartAgain(keepPages: Boolean) {
        app.scheduler.advanceTimeBy(5_000)
        val saved = if (keepPages) checkNotNull(app.registry).performSave() else null
        shown = null
        waitForIdle()
        app.scope.cancel()
        app = App(app.store)
        app.registry = SaveableStateRegistry(saved) { true }
        app.load()
        shown = app
        pass(0)
        tap(s.tutorialResume)
        settle()
    }

    protected fun SkikoComposeUiTest.nodes(matcher: SemanticsMatcher = SemanticsMatcher("any") { true }): List<SemanticsNode> =
        // As a screen reader sees them: the unmerged tree of the tests still lists what is hidden inside another node
        onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().filter { node -> node.path().drop(1).none { it.config.isClearingSemantics } }

    protected fun SkikoComposeUiTest.shows(text: String) = nodes(hasText(text, substring = true)).isNotEmpty()

    protected fun SkikoComposeUiTest.tap(text: String) {
        onAllNodes(hasText(text) and hasClickAction()).onFirst().performClick()
        pass(0)
    }

    protected fun SkikoComposeUiTest.view() = app.settings.settings.value.let { st ->
        TutorialView(
            bar = app.targets?.isOnPage(TutorialTargets.BAR) == true,
            balloonReady = st.balloons.any { it.stopMs > 0 },
            ownWorkflowId = st.tutorial.workflowId,
            onPc = look.onPc,
        )
    }

    protected fun title(step: TutorialStep, view: TutorialView) = s.tutorialTitle(step, view)

    /** A message at the bottom has a pane title too. */
    protected val SemanticsNode.isCard get() = config.getOrNull(SemanticsProperties.PaneTitle)?.let { it in cardTitles } == true

    protected val cardTitles get() = TutorialStep.entries.flatMap { step -> listOf(false, true).map { title(step, TutorialView(bar = it, onPc = look.onPc)) } }

    /** A button of the card. */
    protected fun SkikoComposeUiTest.card(label: String) {
        val inCard = hasAnyAncestor(SemanticsMatcher("card") { it.isCard })
        onAllNodes(hasText(label) and hasClickAction() and inCard).onFirst().performClick()
        settle()
    }

    protected fun SkikoComposeUiTest.next() = card(if (step?.nextIn(section) == null) s.tutorialFinish else s.tutorialNext)

    protected val section get() = TutorialSection.fromName(app.settings.settings.value.tutorial.section)

    protected fun SemanticsNode.path(): List<SemanticsNode> = generateSequence(this) { it.parent }.toList()

    protected fun SemanticsNode.label(): String = "$boundsInWindow " + config.filter { (key, _) -> key.name in listOf("ContentDescription", "Text", "Role") }.map { it.value } +
        children.flatMap { child -> child.config.filter { it.key.name in listOf("ContentDescription", "Text") }.map { it.value } }

    protected fun Rect.holds(other: Rect) = other.left >= left - 1 && other.top >= top - 1 && other.right <= right + 1 && other.bottom <= bottom + 1

    protected companion object {
        val REAL_VOLCANO = FoundDevice("R:1", "S&B VOLCANO A", -50, DeviceModel.VolcanoHybrid)
    }
}
