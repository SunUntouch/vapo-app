package sunny.app.sb.vapo.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.i18n.En
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private const val TAG = "control"

/** Edge length of the dial in most tests (px = dp, the density is 1). */
private const val DIAL = 300

/** Height of the empty room above the control in the scrolling page. */
private const val ROOM_ABOVE = 300

/**
 * Touch gestures on the temperature ring ([TempDial]) and bar ([TempBar]) (inbox/vapo-app#144): which
 * touches set a target, which belong to the page or to a button, and that a gesture that is cancelled
 * sends nothing to the device. Both controls sit in a scrolling page, as on the control page.
 */
@OptIn(ExperimentalTestApi::class)
class TargetGestureTest {
    /** The page around the control and everything it reports. */
    private class Page {
        var target by mutableIntStateOf(100)
        var min by mutableIntStateOf(40)
        var max by mutableIntStateOf(230)
        var locked by mutableStateOf(false)
        val scroll = ScrollState(0)

        /** The targets that would go to the device. */
        val sent = mutableListOf<Int>()
        var heaterTaps = 0
        var starts = 0
    }

    private enum class Control { Dial, Bar }

    private fun onPage(control: Control, dialSize: Int = DIAL, page: Page = Page(), test: SkikoComposeUiTest.(Page) -> Unit) =
        runSkikoComposeUiTest(Size(400f, 800f), Density(1f)) {
            setContent {
                VapoTheme {
                    Column(Modifier.fillMaxWidth().verticalScroll(page.scroll).padding(horizontal = 16.dp)) {
                        Spacer(Modifier.height(ROOM_ABOVE.dp))
                        when (control) {
                            Control.Dial -> TempDial(
                                current = 25.0, target = page.target, min = page.min, max = page.max, unit = "°C",
                                heaterOn = false, stateLine = "off", stateHighlighted = false, hint = "",
                                onTarget = { page.sent += it }, onToggleHeater = { page.heaterTaps++ },
                                modifier = Modifier.size(dialSize.dp).testTag(TAG), maxSize = dialSize.dp, locked = page.locked,
                                bottomWidth = RING_GAP_WIDTH,
                                bottom = {
                                    StartSplitButton("Start", { page.starts++ }, listOf(MenuEntry(VapoIcons.Save, "variant") {}))
                                },
                            )
                            Control.Bar -> TempBar(
                                current = 25.0, target = page.target, min = page.min, max = page.max, unit = "°C",
                                look = dialLook(heaterOn = false, pumpOn = false, ready = false),
                                modifier = Modifier.testTag(TAG), onTarget = { page.sent += it }, locked = page.locked,
                            )
                        }
                        Spacer(Modifier.height(1_000.dp))
                    }
                }
            }
            test(page)
        }

    private fun SkikoComposeUiTest.touch(block: TouchInjectionScope.() -> Unit) {
        onNodeWithTag(TAG).performTouchInput(block)
        waitForIdle()
    }

    /** The target the control shows right now (while dragging: the value under the finger). */
    private fun SkikoComposeUiTest.shownTarget(): Int {
        val info: ProgressBarRangeInfo = onNodeWithTag(TAG).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        return info.current.toInt()
    }

    /**
     * The system takes the touch away: back swipe, notification shade, palm rejection. Straight on the
     * scene, because the touch injection of the desktop test library ignores its own cancel().
     */
    @OptIn(InternalComposeUiApi::class)
    private fun SkikoComposeUiTest.cancelTouch() {
        runOnUiThread { scene.cancelPointerInput() }
        waitForIdle()
    }

    /** Position on the ring of a [DIAL] sized dial at [degrees] (0 = right, clockwise). */
    private fun onRing(degrees: Double, radius: Double = DIAL / 2.0 - 18.0): Offset {
        val angle = degrees * PI / 180.0
        return Offset((DIAL / 2.0 + radius * cos(angle)).toFloat(), (DIAL / 2.0 + radius * sin(angle)).toFloat())
    }

    /** Position on the bar: [share] of its width, in the middle of the touch band. */
    private fun TouchInjectionScope.onBar(share: Float) = Offset(width * share, height - 50f)

    /** Drags the finger along the ring from [from] to [to] degrees in small steps. */
    private fun TouchInjectionScope.dragAlongRing(from: Int, to: Int) {
        down(onRing(from.toDouble()))
        val step = if (to > from) 2 else -2
        var at = from
        while (at != to) {
            at += step
            moveTo(onRing(at.toDouble()))
        }
    }

    // --- Setting a target -------------------------------------------------------------------------

    @Test
    fun tapOnTheBarSetsTheTarget() = onPage(Control.Bar) { page ->
        touch { click(onBar(0.5f)) }
        assertEquals(listOf(135), page.sent)
    }

    @Test
    fun horizontalDragOnTheBarFollowsTheFingerAndSendsOnce() = onPage(Control.Bar) { page ->
        touch {
            down(onBar(0.25f))
            repeat(10) { moveBy(Offset(width * 0.025f, 1f)) }
        }
        assertEquals(135, shownTarget())
        assertEquals(emptyList(), page.sent)
        touch { up() }
        assertEquals(listOf(135), page.sent)
        assertEquals(0, page.scroll.value)
    }

    @Test
    fun tapOnTheRingSetsTheTarget() = onPage(Control.Dial) { page ->
        // The top of the ring is the middle of the range
        touch { click(onRing(270.0)) }
        assertEquals(listOf(135), page.sent)
    }

    /** A page whose knob sits at [degrees] on the ring. */
    private fun knobAt(degrees: Int) = Page().apply { target = (40 + (degrees - 135) / 270.0 * 190).roundToInt() }

    /** At the sides the ring runs up and down like a scroll swipe: from the knob on, following it must still win. */
    @Test
    fun dragAlongTheRingFollowsTheFingerEverywhere() {
        for ((from, to) in listOf(150 to 200, 200 to 150, 230 to 310, 340 to 380, 380 to 340, 225 to 265, 315 to 275))
            onPage(Control.Dial, page = knobAt(from)) { page ->
                touch { dragAlongRing(from, to) }
                val wanted = 40 + (to - 135) / 270.0 * 190
                assertTrue(abs(shownTarget() - wanted) <= 1, "$from..$to shows ${shownTarget()}, not $wanted")
                assertEquals(emptyList(), page.sent)
                touch { up() }
                assertEquals(1, page.sent.size, "$from..$to")
                assertTrue(abs(page.sent.single() - wanted) <= 1, "$from..$to sent ${page.sent}, not $wanted")
                assertEquals(0, page.scroll.value, "$from..$to must not scroll")
            }
    }

    /** A finger resting on the control sees its value before it has moved far, for fine adjustment. */
    @Test
    fun restingFingerShowsItsValueAndSmallMovesAdjustIt() {
        for (control in Control.entries)
            onPage(control) { page ->
                touch { down(if (control == Control.Bar) onBar(0.5f) else onRing(270.0)) }
                mainClock.advanceTimeBy(500)
                waitForIdle()
                assertEquals(135, shownTarget(), "$control")
                touch { moveBy(Offset(8f, 0f)) }
                val adjusted = shownTarget()
                assertTrue(adjusted in 137..141, "$control shows $adjusted")
                assertEquals(emptyList(), page.sent, "$control")
                touch { up() }
                assertEquals(listOf(adjusted), page.sent, "$control")
            }
    }

    /** A mouse does not scroll by dragging: the value follows from the first pixel. */
    @Test
    fun mouseSetsTheValueAtOnce() {
        for (control in Control.entries)
            onPage(control) { page ->
                onNodeWithTag(TAG).performMouseInput {
                    moveTo(if (control == Control.Bar) Offset(width * 0.5f, height - 50f) else onRing(270.0))
                    press()
                }
                waitForIdle()
                assertEquals(135, shownTarget(), "$control")
                onNodeWithTag(TAG).performMouseInput { release() }
                waitForIdle()
                assertEquals(listOf(135), page.sent, "$control")
            }
    }

    // --- Scrolling (finding 10) -------------------------------------------------------------------

    @Test
    fun verticalSwipeOverTheBarScrollsAndChangesNothing() = onPage(Control.Bar) { page ->
        touch {
            down(onBar(0.9f))
            repeat(10) { moveBy(Offset(1f, -15f)) }
        }
        assertEquals(100, shownTarget())
        touch { up() }
        assertEquals(emptyList(), page.sent)
        assertTrue(page.scroll.value > 50, "scrolled ${page.scroll.value}")
    }

    /** The preview of a resting finger goes away again when the finger then scrolls. */
    @Test
    fun scrollAfterRestingOnTheBarChangesNothing() = onPage(Control.Bar) { page ->
        touch { down(onBar(0.9f)) }
        mainClock.advanceTimeBy(500)
        touch { repeat(10) { moveBy(Offset(1f, -15f)) } }
        assertEquals(100, shownTarget())
        touch { up() }
        assertEquals(emptyList(), page.sent)
        assertTrue(page.scroll.value > 50, "scrolled ${page.scroll.value}")
    }

    @Test
    fun verticalSwipeAcrossTheTopOfTheRingScrollsAndChangesNothing() {
        for (degrees in listOf(240.0, 270.0, 300.0))
            onPage(Control.Dial) { page ->
                touch {
                    down(onRing(degrees))
                    repeat(10) { moveBy(Offset(1f, -15f)) }
                    up()
                }
                assertEquals(emptyList(), page.sent, "$degrees")
                assertTrue(page.scroll.value > 50, "$degrees scrolled ${page.scroll.value}")
            }
    }

    /** A thumb scrolling over the ring's sides must not change the target (decision of 2026-12-29). */
    @Test
    fun verticalSwipeOnTheSidesOfTheRingScrollsAndChangesNothing() {
        for ((degrees, knob) in listOf(0 to 270, 30 to 330, 180 to 270, 150 to 200, 340 to 200))
            onPage(Control.Dial, page = knobAt(knob)) { page ->
                touch {
                    down(onRing(degrees.toDouble()))
                    repeat(10) { moveBy(Offset(1f, -15f)) }
                    up()
                }
                assertEquals(emptyList(), page.sent, "$degrees")
                assertTrue(page.scroll.value > 50, "$degrees scrolled ${page.scroll.value}")
            }
    }

    /** Away from the knob a sideways movement still drags the target. */
    @Test
    fun sidewaysDragAtTheTopWorksAwayFromTheKnob() = onPage(Control.Dial, page = knobAt(160)) { page ->
        touch {
            dragAlongRing(270, 310)
            up()
        }
        assertTrue(abs(page.sent.single() - (40 + (310 - 135) / 270.0 * 190)) <= 1, "sent ${page.sent}")
        assertEquals(0, page.scroll.value)
    }

    // --- Cancelled and locked gestures (finding 2) ------------------------------------------------

    @Test
    fun cancelledDragSendsNothing() {
        for (control in Control.entries)
            onPage(control) { page ->
                touch {
                    if (control == Control.Bar) {
                        down(onBar(0.5f))
                        repeat(5) { moveBy(Offset(20f, 0f)) }
                    } else
                        dragAlongRing(270, 310)
                }
                assertNotEquals(100, shownTarget(), "$control")
                cancelTouch()
                assertEquals(emptyList(), page.sent, "$control")
                assertEquals(100, shownTarget(), "$control")
            }
    }

    @Test
    fun cancelledTouchWithoutMovementSendsNothing() {
        for (control in Control.entries)
            onPage(control) { page ->
                touch { down(if (control == Control.Bar) onBar(0.5f) else onRing(270.0)) }
                cancelTouch()
                assertEquals(emptyList(), page.sent, "$control")
                assertEquals(100, shownTarget(), "$control")
            }
    }

    /** A workflow started from a widget or the notification locks the control under the finger. */
    @Test
    fun lockedMidDragSendsNothing() {
        for (control in Control.entries)
            onPage(control) { page ->
                touch {
                    if (control == Control.Bar) {
                        down(onBar(0.5f))
                        repeat(5) { moveBy(Offset(20f, 0f)) }
                    } else
                        dragAlongRing(270, 310)
                }
                page.locked = true
                waitForIdle()
                assertEquals(100, shownTarget(), "$control")
                // Unlocked again before the finger lifts: the old gesture stays dropped
                page.locked = false
                waitForIdle()
                touch {
                    moveBy(Offset(5f, 5f))
                    up()
                }
                assertEquals(emptyList(), page.sent, "$control")
                assertEquals(100, shownTarget(), "$control")
            }
    }

    @Test
    fun lockedControlLetsThePageScroll() {
        for (control in Control.entries)
            onPage(control, page = Page().apply { locked = true }) { page ->
                touch {
                    down(if (control == Control.Bar) onBar(0.5f) else onRing(270.0))
                    repeat(10) { moveBy(Offset(1f, -15f)) }
                    up()
                }
                touch { click(if (control == Control.Bar) onBar(0.5f) else onRing(270.0)) }
                assertEquals(emptyList(), page.sent, "$control")
                assertTrue(page.scroll.value > 50, "$control")
            }
    }

    // --- Range changed mid-drag (finding 14) ------------------------------------------------------

    /** °C to °F or another device: the value under the finger belongs to the old range. */
    @Test
    fun changedRangeMidDragDropsTheValue() {
        for (control in Control.entries)
            onPage(control) { page ->
                touch {
                    if (control == Control.Bar) {
                        down(onBar(0.5f))
                        repeat(5) { moveBy(Offset(20f, 0f)) }
                    } else
                        dragAlongRing(270, 310)
                }
                page.min = 104
                page.max = 446
                page.target = 212
                waitForIdle()
                assertEquals(212, shownTarget(), "$control")
                touch { up() }
                assertEquals(212, shownTarget(), "$control")
                assertEquals(emptyList(), page.sent, "$control")
            }
    }

    // --- The button in the gap (finding 1) --------------------------------------------------------

    /**
     * On a small dial the ends of the start button reach into the touch band of the ring: every touch
     * there belongs to the button alone.
     */
    @Test
    fun touchesOnTheGapButtonNeverSetATarget() = onPage(Control.Dial, dialSize = 180) { page ->
        val dial = onNodeWithTag(TAG).fetchSemanticsNode().boundsInRoot
        val start = onNode(hasContentDescription(En.startOptions)).fetchSemanticsNode().boundsInRoot
        val button = Rect(dial.center.x - (start.right - dial.center.x), start.top, start.right, start.bottom)
        var onBand = 0
        for (x in listOf(button.left + 3, button.left + 6, button.right - 6, button.right - 3))
            for (y in (button.top.toInt()..button.bottom.toInt() step 4)) {
                val local = Offset(x, y.toFloat()) - dial.topLeft
                val fromCenter = local - Offset(dial.width / 2, dial.height / 2)
                val ringDegrees = (Math.toDegrees(atan2(fromCenter.y, fromCenter.x).toDouble()) - 135 + 720) % 360
                if (ringDegrees > 270)
                    continue
                val startsBefore = page.starts
                touch { click(local) }
                val menuOpened = onAllNodes(hasText("variant")).fetchSemanticsNodes().isNotEmpty()
                // Rounded corners: a touch outside the shape is not on the button
                if (!menuOpened && page.starts == startsBefore) {
                    page.sent.clear()
                    continue
                }
                onBand++
                assertEquals(emptyList(), page.sent, "tap at $local, $ringDegrees degrees along the ring")
                if (menuOpened) {
                    onNode(hasText("variant")).performTouchInput { click() }
                    waitForIdle()
                }
            }
        assertTrue(onBand > 0, "the button does not reach the ring band, the test checks nothing")
    }

    @Test
    fun tapInTheMiddleSwitchesTheHeaterButNoTarget() = onPage(Control.Dial) { page ->
        touch { click(center) }
        assertEquals(1, page.heaterTaps)
        assertEquals(emptyList(), page.sent)
    }

    @Test
    fun cancelledTouchInTheMiddleSwitchesNothing() = onPage(Control.Dial) { page ->
        touch { down(center) }
        cancelTouch()
        assertEquals(0, page.heaterTaps)
    }
}
