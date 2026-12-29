package sunny.app.sb.vapo.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.abs

/** Whom the running gesture belongs to. */
private enum class ChartGesture { Undecided, Chart, Page }

/**
 * Zooming and dragging a chart that lies in a scrolling page. Unlike `detectTransformGestures` it leaves an up or down
 * swipe with one finger to the page, else a page with a big chart can hardly be scrolled (inbox/vapo-app#147). The chart
 * gets two fingers in any direction, and one finger that moves sideways while [canPan] (zoomed in).
 */
internal suspend fun PointerInputScope.detectChartGestures(
    canPan: () -> Boolean,
    onGesture: (centroid: Offset, pan: Offset, zoom: Float) -> Unit,
) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false)
    var owner = ChartGesture.Undecided
    var moved = Offset.Zero
    do {
        val event = awaitPointerEvent()
        if (event.changes.count { it.pressed } > 1)
            owner = ChartGesture.Chart
        val pan = event.calculatePan()
        if (owner == ChartGesture.Undecided) {
            moved += pan
            if (maxOf(abs(moved.x), abs(moved.y)) > viewConfiguration.touchSlop)
                owner = if (abs(moved.x) > abs(moved.y) && canPan()) ChartGesture.Chart else ChartGesture.Page
        }
        if (owner == ChartGesture.Chart) {
            val zoom = event.calculateZoom()
            if (zoom != 1f || pan != Offset.Zero)
                onGesture(event.calculateCentroid(useCurrent = false), pan, zoom)
            event.changes.forEach { if (it.positionChanged()) it.consume() }
        }
    } while (event.changes.any { it.pressed })
}
