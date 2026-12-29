package sunny.app.sb.vapo.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType

/**
 * How long a finger rests on the ring or the bar before the value under it is shown. Shorter touches
 * may still become a scroll swipe; showing their value would make the display flicker while scrolling.
 */
private const val PREVIEW_DELAY_MS = 100L

/**
 * Follows one touch on the temperature ring ([TempDial]) or bar ([TempBar]) from [down] until it ends and
 * returns the target it chose, or null when nothing may be sent to the device (inbox/vapo-app#144).
 *
 * Both controls sit in a scrolling page, so a finger touching them does not choose anything yet:
 * - It moves less than the touch slop and lifts: a tap, the target jumps there (#121).
 * - Its first clear movement is a scroll swipe ([isScroll]): the page takes over, null.
 * - Any other movement is a drag: the value follows, the page stands still.
 *
 * A mouse never scrolls by dragging, so its button drags right away.
 *
 * Null also when the gesture is cancelled: the system takes the touch away (back swipe, notification
 * shade, palm rejection), which Compose reports as a released pointer that is already consumed.
 *
 * @param valueAt target at a touch position
 * @param isScroll whether a movement (distance from [down]) that just passed the touch slop belongs to the page
 * @param onValue the value to show under the finger, while dragging or after it rested for a moment
 */
internal suspend fun AwaitPointerEventScope.awaitTargetGesture(
    down: PointerInputChange,
    valueAt: (Offset) -> Int,
    isScroll: (moved: Offset) -> Boolean,
    onValue: (Int) -> Unit,
): Int? {
    var value = valueAt(down.position)
    var dragging = down.type == PointerType.Mouse
    var shown = dragging
    if (dragging) {
        down.consume()
        onValue(value)
    }
    val previewAt = down.uptimeMillis + PREVIEW_DELAY_MS
    var lastTime = down.uptimeMillis
    while (true) {
        val event = if (shown) awaitPointerEvent()
        else withTimeoutOrNull((previewAt - lastTime).coerceAtLeast(1L)) { awaitPointerEvent() }
        if (event == null) {
            shown = true
            onValue(value)
            continue
        }
        val change = event.changes.firstOrNull { it.id == down.id }
        // Cancelled, or someone else (the page, a button) took the touch over
        if (change == null || change.isConsumed)
            return null
        lastTime = change.uptimeMillis
        if (!change.pressed) {
            change.consume()
            return value
        }
        val moved = change.position - down.position
        if (!dragging && moved.getDistance() > viewConfiguration.touchSlop) {
            if (isScroll(moved))
                return null
            dragging = true
            shown = true
        }
        value = valueAt(change.position)
        if (shown)
            onValue(value)
        // Consumed only as a drag: until then the page may still scroll
        if (dragging)
            change.consume()
    }
}
