package sunny.app.sb.vapo.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.AccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.IntSize
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sunny.app.sb.vapo.app.TutorialAction
import sunny.app.sb.vapo.app.TutorialScreen
import sunny.app.sb.vapo.app.TutorialSection
import sunny.app.sb.vapo.app.TutorialStep
import sunny.app.sb.vapo.app.TutorialTargets
import sunny.app.sb.vapo.i18n.AppLanguage
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.ControlTab
import sunny.app.sb.vapo.util.withUnit
import sunny.app.sb.vapo.workflow.DefaultWorkflows
import sunny.app.sb.vapo.workflow.RunState
import sunny.app.sb.vapo.workflow.WorkflowStep

/**
 * The guided tour through the real app (inbox/vapo-app#149): every step can be done and has a way on, "next" alone reaches
 * the end too, and nothing behind the dimming can be used, by nobody.
 *
 * What the walks have in common. The tests lie in several classes, so they can run side by side.
 */
@OptIn(ExperimentalTestApi::class)
internal open class TourWalk : TourApp() {
    // --- What can be reached ---

    protected fun SemanticsNode.has(vararg names: String) = config.any { (key, value) -> key.name in names && !(value is List<*> && value.isEmpty()) }

    // Not "Dismiss": a message at the bottom may be sent away
    protected val SemanticsNode.isControl get() = has("OnClick", "OnLongClick", "SetProgress", "SetText", "CustomActions", "Expand", "PageDown")

    /** In the card or in the usable element. */
    protected fun allowed(node: SemanticsNode): Boolean =
        node.path().any { it.isCard } || target?.holds(node.boundsInWindow) == true

    /** Everything a screen reader could use although it is behind the dimming. */
    protected fun SkikoComposeUiTest.assertNothingBehind(where: String) {
        val targets = assertNotNull(app.targets)
        if (!targets.dimmed)
            return
        val behind = nodes().filter { it.isControl && !allowed(it) }
        val leaks = behind.filterNot { node ->
            // Around the usable element: there, but without its actions
            target?.let { node.boundsInWindow.holds(it) } == true && node.answersNoAction()
        }
        assertEquals(emptyList(), leaks.map { it.label() }, "$look, $where: reachable behind the dimming")
    }

    protected fun SemanticsNode.answersNoAction(): Boolean {
        fun done(action: AccessibilityAction<() -> Boolean>?) = action?.action?.invoke() == true
        return !done(config.getOrNull(SemanticsActions.OnClick)) && !done(config.getOrNull(SemanticsActions.OnLongClick)) &&
            config.getOrNull(SemanticsActions.SetProgress)?.action?.invoke(50f) != true &&
            config.getOrNull(SemanticsActions.CustomActions).isNullOrEmpty()
    }

    protected fun SkikoComposeUiTest.focused(): SemanticsNode? = nodes(SemanticsMatcher.expectValue(SemanticsProperties.Focused, true)).firstOrNull()

    protected fun SkikoComposeUiTest.press(key: Key, shift: Boolean = false) {
        onAllNodes(isRoot()).onFirst().performKeyInput { if (shift) withKeyDown(Key.ShiftLeft) { pressKey(key) } else pressKey(key) }
        waitForIdle()
    }

    /** Tab goes round the card and the usable element. */
    protected fun SkikoComposeUiTest.assertKeyboardStays(where: String) {
        if (app.targets?.dimmed != true)
            return
        var inTarget = false
        var first = 0
        for (shift in listOf(false, true))
            // Until it comes back to the control it began with
            for (tab in 0..MAX_TABS) {
                assertTrue(tab < MAX_TABS, "$look, $where: Tab does not come round")
                press(Key.Tab, shift)
                val node = assertNotNull(focused(), "$look, $where: no focus")
                assertTrue(allowed(node), "$look, $where: the keyboard is at ${node.label()}, not in $target")
                inTarget = inTarget || node.path().none { it.isCard }
                if (tab == 0)
                    first = node.id
                else if (node.id == first)
                    break
            }
        val usable = target
        if (usable != null && app.targets?.usable !in listOf(TutorialTargets.DIAL, TutorialTargets.BAR))
            assertTrue(inTarget, "$look, $where: the keyboard does not reach the element")
    }

    // --- Doing what a step asks for ---

    protected fun SkikoComposeUiTest.touch(at: Offset) {
        onAllNodes(isRoot()).onFirst().performTouchInput { click(at) }
        pass(100)
    }

    protected fun SkikoComposeUiTest.cardArea() = nodes().firstOrNull { it.isCard }?.boundsInWindow ?: Rect.Zero

    /** A place on the element the card does not cover. */
    protected fun SkikoComposeUiTest.freePlace(): Offset {
        val area = assertNotNull(target, "$look, $step: nothing to tap")
        val card = cardArea()
        val places = listOf(0.5f, 0.2f, 0.8f).flatMap { y -> listOf(0.5f, 0.2f, 0.8f).map { x -> Offset(area.left + area.width * x, area.top + area.height * y) } }
        return assertNotNull(places.firstOrNull { it !in card }, "$look, $step: the card $card covers $area")
    }

    /** Taps the element, beside the card when that covers a part of it. */
    protected fun SkikoComposeUiTest.tapTarget() = touch(freePlace())

    /** Taps the last [what] in the element; when it is not to be seen, the element is moved with the finger before. */
    protected fun SkikoComposeUiTest.tapInTarget(what: SemanticsMatcher, times: Int = 1) {
        fun visible() = onAllNodes(what).fetchSemanticsNodes().lastOrNull { target?.holds(it.boundsInWindow) == true && !it.boundsInWindow.isEmpty && it.boundsInWindow.center !in cardArea() }
        // Up, down, then sideways for a row that runs over its edge
        val moves = List(6) { Offset(0f, -60f) } + List(6) { Offset(0f, 60f) } + List(6) { Offset(-60f, 0f) }
        for (move in moves) {
            if (visible() != null)
                break
            val from = freePlace()
            onAllNodes(isRoot()).onFirst().performTouchInput { swipe(from, from + move, 400) }
            pass(500)
        }
        repeat(times) { touch(assertNotNull(visible(), "$look, $step: not to be seen").boundsInWindow.center) }
    }

    protected fun SkikoComposeUiTest.dragTemperature() {
        val before = demo.state.value.targetTemp
        val area = assertNotNull(target)
        generateSequence(area.top + 4) { it + 14 }.takeWhile { it < area.bottom && demo.state.value.targetTemp == before }
            .forEach { touch(Offset(area.left + area.width * 0.45f, it)); pass(1_000) }
        assertFalse(demo.state.value.targetTemp == before, "$look: the target did not change")
    }

    protected fun SkikoComposeUiTest.measureBalloon() {
        onNode(hasText(s.balloonMeasureNew)).performScrollTo().performClick()
        pass(10_000)
        tap(s.balloonFull)
        onNode(hasSetTextAction()).performTextReplacement(BALLOON)
        tap(s.save)
    }

    protected fun up(amount: Int) = hasContentDescription(s.increaseBy(withUnit(amount, if (look.fahrenheit) "°F" else "°C")))

    /** Does exactly what the card says. */
    protected fun SkikoComposeUiTest.act(step: TutorialStep) {
        when (step)
        {
            TutorialStep.Dial -> dragTemperature()
            TutorialStep.BalloonMeasure -> measureBalloon()
            TutorialStep.BalloonChoose -> tapInTarget(hasText(BALLOON, substring = true))
            TutorialStep.SetTarget -> {
                tapInTarget(up(5), if (look.fahrenheit) 3 else 2)
                if (look.fahrenheit)
                    tapInTarget(up(1), 2)
            }
            TutorialStep.SetWait -> tapInTarget(hasContentDescription(s.decreaseBy(withUnit(5, "s"))), 11)
            TutorialStep.BalloonChange -> {
                tapInTarget(hasText(s.addDuringTarget) and hasClickAction())
                tapInTarget(up(5), if (look.fahrenheit) 7 else 4)
            }
            // Beside the button lies the arrow of its menu
            TutorialStep.StartOwn, TutorialStep.Workflow -> assertNotNull(target).let { touch(Offset(it.left + it.width * 0.3f, it.center.y)) }
            TutorialStep.RunOwn -> {
                repeat(80) {
                    if ((app.controller.workflowRunner.state.value as? RunState.Running)?.waitingForTap != true)
                        pass(5_000)
                }
                // "Continue" ignores a tap right after it took the place of "Pause", and a message may lie on it for a moment
                mainClock.advanceTimeBy(10_000)
                settle()
                tapTarget()
            }
            else -> tapTarget()
        }
    }

    protected val looks = listOf(
        Look("phone"),
        Look("phone, °F, German", language = AppLanguage.German, fahrenheit = true),
        Look("phone, font 200 %", fontScale = 2f, language = AppLanguage.German),
        Look("phone, landscape", size = PHONE_LANDSCAPE),
        Look("phone, landscape, font 200 %, °F", size = PHONE_LANDSCAPE, fontScale = 2f, fahrenheit = true),
        Look("PC", size = PC, onPc = true),
        Look("PC, small window, °F", size = IntSize(520, 600), onPc = true, fahrenheit = true, language = AppLanguage.German),
        Look("big switches, no ring button, lanes, hose", configure = {
            it.copy(ringStart = false, dialToggles = false, editorLanes = true, controlTab = ControlTab.Hose)
        }),
    )

    protected fun SkikoComposeUiTest.start(only: TutorialSection?) {
        if (only == null) {
            tap(s.tutorialOfferStart)
        } else {
            app.settings.update { it.copy(tutorial = it.tutorial.copy(offerPending = false)) }
            pass(0)
            onAllNodes(hasContentDescription(s.appSettings) and hasClickAction()).onFirst().performClick()
            pass(0)
            onNode(hasText(s.tutorialOpen) and hasClickAction()).performScrollTo().performClick()
            pass(0)
            tap(s.tutorialSectionName(only))
        }
        settle()
    }

    protected fun SkikoComposeUiTest.assertShown(expected: TutorialStep) {
        assertEquals(expected, step, "$look")
        assertTrue(shows(title(expected, view())), "$look, $expected: the card is not shown")
        assertEquals(emptyList(), realConnections, "$look, $expected")
    }

    protected fun steps(only: TutorialSection?) = generateSequence(TutorialStep.startOf(only)) { it.nextIn(only) }

    /** "Next" and nothing else, on every step. */
    protected fun nextOnly(look: Look, only: TutorialSection?) = walk(look) {
        start(only)
        for (expected in steps(only)) {
            assertShown(expected)
            assertNothingBehind("$expected")
            // Many key presses: not in every look again
            if (look.fontScale == 1f && !look.fahrenheit)
                assertKeyboardStays("$expected")
            if (expected.screen == TutorialScreen.Editor && expected !in listOf(TutorialStep.AddBalloon, TutorialStep.BalloonChange))
                assertNotNull(target, "$look, $expected: the card points at nothing")
            next()
        }
        assertNull(step, "$look: the tour is over")
        assertFalse(app.tour(), "$look")
        assertEquals(DefaultWorkflows.all(s).size, app.workflows.workflows.value.size, "$look: nothing was saved")
    }

    /** Doing what the card says moves on by itself, on every step. */
    protected fun doing(look: Look, only: TutorialSection?) = walk(look) {
        start(only)
        for (expected in steps(only)) {
            assertShown(expected)
            // Without the element (switched off in the settings) the card only explains
            val waits = expected.action != TutorialAction.None && (target != null || app.targets?.dimmed == false)
            if (waits) {
                act(expected)
                waitForNextStep()
            } else {
                assertTrue(expected.action == TutorialAction.None || !look.configure(AppSettings()).ringStart || only == TutorialSection.Settings, "$look, $expected: nothing to do")
                next()
            }
        }
        if (only == null) {
            assertNull(step.takeIf { it != TutorialStep.Done }, "$look")
            assertTrue(shows(s.tutorialCleanupTitle), "$look")
            val own = app.workflows.workflows.value.single { it.id == app.settings.settings.value.tutorial.workflowId }
            assertEquals(
                listOf(WorkflowStep.SetTarget::class, WorkflowStep.Wait::class, WorkflowStep.FillBalloon::class, WorkflowStep.WaitForTap::class),
                own.steps.map { it::class },
            )
            tap(s.tutorialCleanupRemove)
            settle()
            assertTrue(app.settings.settings.value.balloons.isEmpty(), "$look")
        }
        assertFalse(app.tour(), "$look")
    }

    /** Goes to [to] with "next". */
    protected fun SkikoComposeUiTest.nextUntil(to: TutorialStep) {
        while (step != to)
            next()
    }

    protected companion object {
        const val BALLOON = "Party"

        /** More controls than any step has. */
        const val MAX_TABS = 60
    }
}
