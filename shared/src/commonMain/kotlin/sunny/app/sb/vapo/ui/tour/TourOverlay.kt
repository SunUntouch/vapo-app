package sunny.app.sb.vapo.ui.tour

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import sunny.app.sb.vapo.ui.theme.rememberReducedMotion

/*
 * A small spotlight tour engine (inbox/vapo-app#19), independent of what the tour explains:
 *
 *   Modifier.tourTarget("id")  marks an element; its bounds land in [TourTargets]
 *   TourOverlay(...)           dims the app, cuts a hole around the marked element and shows a card
 *   TourContent { app }        keeps screen reader and keyboard out of what is dimmed (TourGuard.kt)
 *
 *  ┌──────────────────────────┐
 *  │░░░░░░░░░░░░░░░░░░░░░░░░░░│  ░ = scrim; it swallows touches (four blockers around the hole)
 *  │░░░░░┌────────────┐░░░░░░░│
 *  │░░░░░│  element   │░░░░░░░│  the hole: touches reach the element, unless the step only explains
 *  │░░░░░└────────────┘░░░░░░░│
 *  │░░ ┌──────────────────┐ ░░│
 *  │░░ │ Step 3 of 11      │ ░░│  the card: below the hole, or above when there is more room there
 *  │░░ │ Title / text      │ ░░│
 *  │░░ │ Skip   Back  Next │ ░░│
 *  │░░ └──────────────────┘ ░░│
 *  └──────────────────────────┘
 *
 * A bottom sheet or dialog is a window of its own, drawn above this overlay. For steps inside a
 * sheet the card moves into a TourSlot at the top of the sheet's content instead (no hole there:
 * the sheet is all the user sees).
 *
 * Why four blockers instead of one layer with a hole: Compose hit-tests by rectangles; a node with
 * a pointer input over the whole screen would catch the touches in the hole as well. The scrim is a
 * plain drawing without pointer input, so it lets them through.
 */

/**
 * Where the marked elements are, in window coordinates. One instance per tour host, handed down
 * with [LocalTourTargets]; outside a tour the marks cost nothing.
 */
@Stable
class TourTargets {
    /** One registration: [owner] tells two elements with the same id apart while one leaves and one comes. */
    private class Entry(val owner: Any, val bounds: Rect)

    private val entries = mutableStateMapOf<String, Entry>()

    /** The id the shown step points at; that element scrolls itself into view. */
    var focused: String? by mutableStateOf(null)

    /** Bounds of [id] in window coordinates; null = not on screen (also when scrolled fully out of view). */
    fun boundsOf(id: String): Rect? = entries[id]?.bounds?.takeIf { it.width > 0f && it.height > 0f }

    internal fun put(id: String, owner: Any, bounds: Rect) {
        val old = entries[id]
        if (old == null || old.owner !== owner || old.bounds != bounds)
            entries[id] = Entry(owner, bounds)
    }

    internal fun remove(id: String, owner: Any) {
        if (entries[id]?.owner === owner)
            entries.remove(id)
    }

    /** [id] is part of the page, also while it is scrolled out of view. */
    fun isOnPage(id: String): Boolean = id in entries

    /** The scrim covers the app: nothing of it can be used but [usable] (TourGuard.kt). */
    internal var dimmed: Boolean by mutableStateOf(false)

    /** The marked element that can be used right now, null = none. */
    internal var usable: String? by mutableStateOf(null)

    /** The keyboard is somewhere in the app / in the usable element. */
    internal var appFocused: Boolean by mutableStateOf(false)
    internal var usableFocused: Boolean by mutableStateOf(false)

    /** Lead the keyboard to the first button of the card, to "next" and to the usable element. */
    internal val cardFocus = FocusRequester()
    internal val nextFocus = FocusRequester()
    internal val usableFocus = FocusRequester()

    /** How many [TourSlot]s per id are composed right now (a sheet that is open). */
    private val openSlots = mutableStateMapOf<String, Int>()

    /** The shown step wants its card in a slot: which one and what the card says, null = over the app. */
    internal var slotCard: TourSlotCard? by mutableStateOf(null)

    /** A [TourSlot] with [id] is on screen, so a step for it shows its card there. */
    fun isSlotOpen(id: String): Boolean = (openSlots[id] ?: 0) > 0

    internal fun openSlot(id: String) {
        openSlots[id] = (openSlots[id] ?: 0) + 1
    }

    internal fun closeSlot(id: String) {
        val left = (openSlots[id] ?: 0) - 1
        if (left > 0)
            openSlots[id] = left
        else
            openSlots.remove(id)
    }
}

/** The card of a step that stands in the slot [slot], with everything its buttons need. */
internal class TourSlotCard(val slot: String, val content: TourCardContent)

/** A card with its labels and button actions. */
internal class TourCardContent(
    val card: TourCard,
    val labels: TourLabels,
    val onNext: () -> Unit,
    val onBack: (() -> Unit)?,
    val onSkip: (() -> Unit)?,
    val onSkipSection: (() -> Unit)?,
)

/**
 * A place for the tour card inside a window of its own (a bottom sheet, which the overlay cannot
 * draw into): put it at the top of the sheet's content. While it is composed, a step with this
 * [id] as its slot shows its card here and the overlay over the app stays away. When the tour moves
 * on from such a step to one without this slot (or ends), [onLeave] closes the sheet.
 */
@Composable
fun TourSlot(id: String, onLeave: () -> Unit) {
    val targets = LocalTourTargets.current ?: return
    DisposableEffect(targets, id) {
        targets.openSlot(id)
        onDispose { targets.closeSlot(id) }
    }
    val shown = targets.slotCard?.takeIf { it.slot == id }
    /** A card stood here: once it goes, the sheet has served the tour. */
    var hadCard by remember { mutableStateOf(false) }
    val leave by rememberUpdatedState(onLeave)
    LaunchedEffect(shown != null) {
        if (shown != null)
            hadCard = true
        else if (hadCard)
        {
            hadCard = false
            leave()
        }
    }
    // The sheet scrolls already: a second vertical scroll inside it would get no height limit
    shown?.content?.let { TourCardView(it, Modifier.fillMaxWidth(), scrolls = false) }
}

/** The targets of the running tour, null = no tour host (the marks do nothing). */
val LocalTourTargets = staticCompositionLocalOf<TourTargets?> { null }

/**
 * How much of the bottom of the surrounding scroll area something floats over (e.g. the editor's
 * toolbar): a marked element scrolls this much higher, so it is not hidden under it.
 */
val LocalTourCoveredBottom = compositionLocalOf { 0.dp }

/**
 * Marks this element as the tour target [id]: its bounds are tracked (also while scrolling), and
 * it scrolls into view when a step points at it, again when it grows while shown (new rows), and
 * above a floating toolbar ([LocalTourCoveredBottom]).
 *
 * Deliberately still `composed` (detekt ModifierComposed, inbox/vapo-app#83, #107): it reads three
 * composition locals, keys a bring-into-view effect on snapshot state (focus, height, covered room)
 * and unregisters on dispose. A `Modifier.Node` version has to rebuild each of these by hand
 * (CompositionLocalConsumerModifierNode, ObserverModifierNode plus an own coroutine for the
 * scrolling, the node's bring-into-view), which is about three times the code, and its scroll timing
 * can only be checked on a device. The tour marks only a handful of elements, so the recomposition
 * cost `composed` has does not matter here.
 */
@OptIn(ExperimentalFoundationApi::class)
@Suppress("ModifierComposed") // deliberate exception, see KDoc (inbox/vapo-app#83)
fun Modifier.tourTarget(id: String): Modifier = composed {
    val targets = LocalTourTargets.current
    if (targets == null)
        Modifier
    else
    {
        val owner = remember { Any() }
        val requester = remember { BringIntoViewRequester() }
        val covered = with(LocalDensity.current) { LocalTourCoveredBottom.current.toPx() }
        /** The element's size (width, height); no state, it is only read when scrolling. */
        val size = remember { FloatArray(2) }
        /** Its height as state: a shown element that grows (new rows) scrolls into view again. */
        var height by remember { mutableIntStateOf(0) }
        DisposableEffect(targets, id) {
            onDispose { targets.remove(id, owner) }
        }
        val focused = targets.focused == id
        val usable = targets.usable == id
        val focusManager = LocalFocusManager.current
        /** Scrolled out of view: only what is in the hole can be dragged, so the user could not bring it back. */
        var hidden by remember { mutableStateOf(false) }
        DisposableEffect(usable) {
            onDispose {
                if (usable)
                    targets.usableFocused = false
            }
        }
        // Also when the covered room changes while shown (floating buttons measured a frame later)
        LaunchedEffect(focused, if (focused) height else 0, if (focused) covered else 0f, focused && hidden) {
            if (focused)
                // With the covered room below it, so the element ends above a floating toolbar
                requester.bringIntoView(Rect(0f, 0f, size[0], size[1] + covered).takeIf { size[1] > 0f })
        }
        Modifier
            .then(TourTargetElement(id))
            .then(if (usable) Modifier.usableFocus(targets, focusManager) else Modifier)
            .bringIntoViewRequester(requester)
            .onGloballyPositioned {
                size[0] = it.size.width.toFloat()
                size[1] = it.size.height.toFloat()
                if (focused)
                    height = it.size.height
                val bounds = it.boundsInWindow()
                hidden = bounds.width <= 0f || bounds.height <= 0f
                targets.put(id, owner, bounds)
            }
    }
}

/**
 * What the card of the shown step says.
 *
 * @property counter e.g. "Step 3 of 11"
 * @property action what to do now, shown only while the step's element is on screen; null = nothing to do
 */
class TourCard(
    val counter: String,
    val title: String,
    val text: String,
    val action: String?,
)

/** The button labels of the card (the engine knows no language of its own). */
class TourLabels(val next: String, val back: String, val skip: String, val skipSection: String)

/**
 * The tour layer over the app: scrim with a hole around [targetId], blockers, the [card].
 * Place it as the last child of a full-size Box over the app.
 *
 * @param targetId the marked element of this step, null or not on screen = the card stands in the middle
 * @param passThrough the element in the hole stays usable (the step waits for an action on it);
 *   false = it is only shown
 * @param onBack null = no "back" on this step
 * @param onSkip null = no "skip" (the last step)
 * @param onSkipSection null = no "skip section" (only on the first step of a section)
 * @param slot the card belongs into this [TourSlot] while one is on screen; the overlay then draws nothing
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TourOverlay(
    targets: TourTargets,
    targetId: String?,
    card: TourCard,
    labels: TourLabels,
    passThrough: Boolean,
    onNext: () -> Unit,
    onBack: (() -> Unit)?,
    onSkip: (() -> Unit)?,
    onSkipSection: (() -> Unit)? = null,
    slot: String? = null,
) {
    val density = LocalDensity.current
    val content = TourCardContent(card, labels, onNext, onBack, onSkip, onSkipSection)
    // Handed to the slot every time, so its card shows the current texts and actions
    SideEffect {
        targets.slotCard = slot?.let { TourSlotCard(it, content) }
    }
    // The overlay's own place in the window: the target bounds are in window coordinates
    var origin by remember { mutableStateOf(Offset.Zero) }
    val padding = with(density) { HOLE_PADDING.toPx() }
    val element = targetId?.let { targets.boundsOf(it) }?.translate(-origin)
    val shown = rememberAnimatedHole(targetId, element?.inflate(padding))
    val inSlot = slot != null && targets.isSlotOpen(slot)
    SideEffect {
        targets.dimmed = !inSlot
        targets.usable = targetId.takeIf { passThrough && element != null && !inSlot }
    }

    LaunchedEffect(targetId) {
        targets.focused = targetId
    }
    DisposableEffect(targets) {
        onDispose {
            targets.focused = null
            targets.slotCard = null
            targets.dimmed = false
            targets.usable = null
        }
    }
    // The card stands in the open sheet; the sheet's own scrim dims the app
    if (inSlot)
        return

    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        val outline = MaterialTheme.colorScheme.primary
        // The scrim: a drawing only, so touches in the hole reach the app below
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            drawRect(SCRIM)
            if (shown != null)
            {
                val radius = CornerRadius(HOLE_RADIUS.toPx())
                drawRoundRect(Color.Black, shown.topLeft, shown.size, radius, blendMode = BlendMode.Clear)
                drawRoundRect(outline, shown.topLeft, shown.size, radius, style = Stroke(OUTLINE_WIDTH.toPx()))
            }
        }
        // Touches outside the element (or everywhere, when the step only explains) stop here. Exactly at the element
        // of this step: the hole is a little wider, and on its way from the last element it passes others
        if (element == null || !passThrough)
            FullBlocker()
        else
            BlockersAround(element)
        CardLayout(shown) {
            val focusManager = LocalFocusManager.current
            TourCardView(
                if (shown != null) content else content.withoutAction(),
                Modifier.focusRequester(targets.cardFocus).tourFocusPlace(focusManager, targets::leaveCard),
                nextFocus = targets.nextFocus,
            )
        }
    }
}

/** The card without its action line: the element it would name is not on screen. */
private fun TourCardContent.withoutAction() =
    TourCardContent(TourCard(card.counter, card.title, card.text, null), labels, onNext, onBack, onSkip, onSkipSection)

/**
 * The hole as it is drawn: it glides to a new element (a new step), but follows the same element
 * without delay (scrolling, rotation). Without reduced motion only.
 */
@Composable
private fun rememberAnimatedHole(targetId: String?, hole: Rect?): Rect? {
    val reduced = rememberReducedMotion()
    val animatable = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
    var shownId by remember { mutableStateOf<String?>(null) }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(targetId, hole) {
        if (hole == null)
        {
            visible = false
            return@LaunchedEffect
        }
        val glide = visible && shownId != targetId && !reduced
        shownId = targetId
        visible = true
        if (glide)
            animatable.animateTo(hole, tween(HOLE_GLIDE_MS))
        else
            animatable.snapTo(hole)
    }
    return if (visible && hole != null) animatable.value else null
}

/** The four blockers around [hole]: above, below, left and right of it. */
@Composable
private fun BlockersAround(hole: Rect) {
    val far = Float.MAX_VALUE / 4
    Blocker(Rect(0f, 0f, far, hole.top))
    Blocker(Rect(0f, hole.bottom, far, far))
    Blocker(Rect(0f, hole.top, hole.left, hole.bottom))
    Blocker(Rect(hole.right, hole.top, far, hole.bottom))
}

/** Swallows every touch on its element and hides it from the screen reader (the scrim is no content). */
private val Swallow = Modifier
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true)
                awaitPointerEvent().changes.forEach { it.consume() }
        }
    }
    .clearAndSetSemantics { }

/** A blocker over the whole overlay. */
@Composable
private fun FullBlocker() = Box(Modifier.fillMaxSize().then(Swallow))

/** A blocker over [area] (overlay coordinates), cut to the overlay's size; far edges stand for "to the end". */
@Composable
private fun Blocker(area: Rect) {
    Layout(
        content = { Box(Modifier.fillMaxSize().then(Swallow)) },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val maxWidth = constraints.maxWidth.toFloat()
        val maxHeight = constraints.maxHeight.toFloat()
        val left = area.left.coerceIn(0f, maxWidth)
        val top = area.top.coerceIn(0f, maxHeight)
        val right = area.right.coerceIn(left, maxWidth)
        val bottom = area.bottom.coerceIn(top, maxHeight)
        val width = (right - left).roundToInt()
        val height = (bottom - top).roundToInt()
        // An empty strip (the hole touches the edge) needs no blocker
        val placeable = if (width > 0 && height > 0) measurables.first().measure(Constraints.fixed(width, height)) else null
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable?.place(left.roundToInt(), top.roundToInt())
        }
    }
}

/**
 * Places the card: below the hole, or above it when it does not fit below; when it fits neither
 * (landscape, a big element), beside the hole, on the side with more room; when that is too narrow
 * too, on the side (above / below) with more room, as high as that room is, so the element stays free.
 * With very little room it covers a part of the hole, but stays low enough to leave the rest usable (large font, an
 * element as high as the screen). Without a hole in the middle. Always inside the safe area (status bar, navigation
 * bar, cutouts).
 *
 * The height for the choice comes from the intrinsic measurement: one layout pass may measure the
 * card only once, and beside the hole it gets a different width.
 */
@Composable
private fun CardLayout(hole: Rect?, content: @Composable () -> Unit) {
    val insets = WindowInsets.safeDrawing
    Layout(content = content, modifier = Modifier.fillMaxSize()) { measurables, constraints ->
        val card = measurables.first()
        val margin = CARD_MARGIN.roundToPx()
        val gap = CARD_GAP.roundToPx()
        val left = insets.getLeft(this, layoutDirection) + margin
        val top = insets.getTop(this) + margin
        val right = constraints.maxWidth - insets.getRight(this, layoutDirection) - margin
        val bottom = constraints.maxHeight - insets.getBottom(this) - margin
        val height = (bottom - top).coerceAtLeast(0)
        val fullWidth = minOf(right - left, CARD_MAX_WIDTH.roundToPx()).coerceAtLeast(0)

        /** Measures the card [width] wide and places it with its top-left corner at the result of [at]. */
        fun place(width: Int, maxHeight: Int = height, at: (cardWidth: Int, cardHeight: Int) -> IntPair): MeasureResult {
            val placeable = card.measure(Constraints(maxWidth = width, maxHeight = maxHeight))
            val (x, y) = at(placeable.width, placeable.height)
            return layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(x, y) }
        }

        if (hole == null)
            return@Layout place(fullWidth) { w, h -> IntPair(left + (right - left - w) / 2, top + (height - h) / 2) }

        val holeTop = hole.top.roundToInt()
        val holeBottom = hole.bottom.roundToInt()
        val below = bottom - (holeBottom + gap)
        val above = (holeTop - gap) - top
        val expected = card.maxIntrinsicHeight(fullWidth)
        /** Centred under / over the hole, kept inside the safe area. */
        fun centredX(w: Int) = (hole.center.x.roundToInt() - w / 2).coerceIn(left, (right - w).coerceAtLeast(left))
        when
        {
            below >= expected -> place(fullWidth) { w, _ -> IntPair(centredX(w), holeBottom + gap) }
            above >= expected -> place(fullWidth) { w, h -> IntPair(centredX(w), holeTop - gap - h) }
            else ->
            {
                val besideRight = right - (hole.right.roundToInt() + gap)
                val besideLeft = (hole.left.roundToInt() - gap) - left
                val side = maxOf(besideRight, besideLeft)
                if (side >= CARD_MIN_SIDE_WIDTH.roundToPx())
                {
                    val width = minOf(side, CARD_MAX_WIDTH.roundToPx())
                    place(width) { w, h ->
                        val x = if (besideRight >= besideLeft) hole.right.roundToInt() + gap else hole.left.roundToInt() - gap - w
                        val y = (hole.center.y.roundToInt() - h / 2).coerceIn(top, (bottom - h).coerceAtLeast(top))
                        IntPair(x, y)
                    }
                }
                else
                {
                    val room = maxOf(below, above)
                    val least = CARD_MIN_HEIGHT.roundToPx() + CARD_MIN_TEXT_HEIGHT.roundToPx()
                    // Over an element as high as the screen it takes the top: a page scrolls, and new rows come at the end
                    val fillsPage = room < least && holeBottom - holeTop > height * PAGE_FILLING
                    val limit = if (room >= least) room else maxOf(least, (height * CARD_OVER_ELEMENT).roundToInt()).coerceAtMost(height)
                    place(fullWidth, limit) { w, h -> IntPair(centredX(w), if (below >= above && !fillsPage) bottom - h else top) }
                }
            }
        }
    }
}

/** Two pixel values (x, y). */
private data class IntPair(val first: Int, val second: Int)

/**
 * The card: "step x of n" (left out when blank), title, text, the action line, then
 * skip · skip section · back · next. The texts are a live region, so a screen reader reads each new
 * step by itself.
 *
 * @param scrolls the card scrolls by itself when it is too high (over the app); false inside a
 *   container that scrolls already (a [TourSlot] in a sheet)
 * @param nextFocus leads the keyboard to "next"
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TourCardView(
    content: TourCardContent,
    modifier: Modifier = Modifier,
    scrolls: Boolean = true,
    nextFocus: FocusRequester = remember { FocusRequester() },
) {
    val card = content.card
    val labels = content.labels
    val colors = MaterialTheme.colorScheme
    Card(
        modifier.semantics { paneTitle = card.title },
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerHigh),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (card.counter.isNotBlank())
                Text(card.counter, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            Column(
                // Only the text scrolls: the way on and the way out stay on the screen
                Modifier.then(if (scrolls) Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()) else Modifier)
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(card.title, style = MaterialTheme.typography.titleLarge)
                Text(card.text, style = MaterialTheme.typography.bodyMedium)
                if (card.action != null)
                    Text(card.action, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.primary)
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                content.onSkip?.let { TextButton(onClick = it) { Text(labels.skip) } }
                content.onSkipSection?.let { TextButton(onClick = it) { Text(labels.skipSection) } }
                content.onBack?.let { TextButton(onClick = it) { Text(labels.back) } }
                Button(onClick = content.onNext, modifier = Modifier.focusRequester(nextFocus)) { Text(labels.next) }
            }
        }
    }
}

/** The dimmed app around the hole; the same in dark and light (a light scrim would not dim a dark app). */
private val SCRIM = Color.Black.copy(alpha = 0.62f)

/** Room between the element and the edge of the hole. */
private val HOLE_PADDING = 6.dp
private val HOLE_RADIUS = 16.dp
private val OUTLINE_WIDTH = 2.dp
private const val HOLE_GLIDE_MS = 280

private val CARD_MAX_WIDTH = 420.dp

/** Narrower than this, a card beside the hole would wrap too much: it goes above or below instead. */
private val CARD_MIN_SIDE_WIDTH = 260.dp
private val CARD_MARGIN = 16.dp

/** Lower than this (with [CARD_MIN_TEXT_HEIGHT], which grows with the font) the card would only show its buttons. */
private val CARD_MIN_HEIGHT = 140.dp
private val CARD_MIN_TEXT_HEIGHT = 80.sp

/** Share of the height the card takes at most when it has to cover a part of the element; its text scrolls. */
private const val CARD_OVER_ELEMENT = 0.4f

/** From this share of the height on an element counts as filling the page. */
private const val PAGE_FILLING = 0.6f

/** Room between the hole and the card. */
private val CARD_GAP = 12.dp
