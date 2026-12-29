package sunny.app.sb.vapo.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.TextButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import sunny.app.sb.vapo.ui.theme.Spacing
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.ui.tour.behindTour

/*
 * Small reusable UI building blocks used on several pages.
 */

/** The axis labels of the charts and heat maps follow the system font only up to this factor. */
internal const val CHART_MAX_FONT_SCALE = 1.3f

/**
 * [content] with the system font scale limited to [maxScale], for dense drawings such as lanes and
 * charts, whose labels would otherwise leave their cells.
 */
@Composable
internal fun CappedFontScale(maxScale: Float, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val capped = Density(density.density, density.fontScale.coerceAtMost(maxScale))
    CompositionLocalProvider(LocalDensity provides capped, content = content)
}

/** Card with a heading. */
@Composable
fun SectionCard(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    VapoCard(modifier, title = title, spacing = 0.dp) { content() }
}

/**
 * A value that the user changes but that lives on the device.
 * - [value] shows the wanted value right away, otherwise the reported one.
 * - Changes are sent conflated: while a BLE write is in flight, newer values replace older ones and
 *   only the newest is sent next (no flooding of the device).
 * - The wanted value is dropped once the device reports it, or [SETTLE_MS] after the last send.
 */
class LiveState<T : Any> internal constructor(initial: T) {
    private var wanted by mutableStateOf<T?>(null)
    private var device by mutableStateOf(initial)

    /** What was sent last and is not yet reported back. */
    private var sent: T? = null

    val value: T get() = wanted ?: device

    /** What the device reported last. */
    val reported: T get() = device

    /** True while the device has not confirmed the wanted value yet. */
    val isPending: Boolean get() = wanted?.let { it != device } ?: false

    internal val request: T? get() = wanted

    fun set(v: T) {
        wanted = v
    }

    /** The device reported [v]. */
    internal fun report(v: T) {
        if (v != device)
            sent = null
        device = v
        if (wanted == v)
            wanted = null
    }

    /**
     * True if [v] has to be sent. Compared with the value in flight, not only with the reported one:
     * switching on and off again before the device answers must still send the "off".
     */
    internal fun claim(v: T): Boolean {
        if (v == (sent ?: device))
            return false
        sent = v
        return true
    }

    /** Gives up waiting for [v] (the device may round it, or the write failed). */
    internal fun expire(v: T) {
        if (wanted != v)
            return
        wanted = null
        sent = null
    }

    internal companion object {
        const val SETTLE_MS = 1_500L
    }
}

/** A [LiveState] for numbers that are stepped quickly (held −/+ buttons). */
typealias LiveValue = LiveState<Int>

/** Creates a [LiveState] for [deviceValue]; [send] transmits one value to the device and returns when done. */
@OptIn(FlowPreview::class)
@Composable
fun <T : Any> rememberLiveState(deviceValue: T, send: suspend (T) -> Unit): LiveState<T> {
    val live = remember { LiveState(deviceValue) }
    val sendLatest by rememberUpdatedState(send)
    LaunchedEffect(deviceValue) { live.report(deviceValue) }
    LaunchedEffect(live) {
        snapshotFlow { live.request }
            .filterNotNull()
            .conflate()
            .collect { v ->
                if (live.claim(v))
                    sendLatest(v)
                // Fallback: if the device never reports exactly this value, return to what it says
                launch {
                    delay(LiveState.SETTLE_MS)
                    live.expire(v)
                }
            }
    }
    return live
}

/** [rememberLiveState] for numbers. */
@Composable
fun rememberLiveValue(deviceValue: Int, send: suspend (Int) -> Unit): LiveValue = rememberLiveState(deviceValue, send)

/**
 * Row with a label and a switch. The whole row toggles (bigger touch target, and screen readers
 * announce label + state as one switch).
 */
@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, hint: String? = null, enabled: Boolean = true) {
    Row(
        Modifier
            .behindTour()
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = Spacing.l)) {
            Text(label)
            hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        // onCheckedChange = null: the row handles the click, the switch only shows the state
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/**
 * A name and its value on one line. When both do not fit beside each other (narrow phone, large font) the value moves
 * below, instead of squeezing the name until every line holds one letter.
 */
@Composable
internal fun InfoLine(label: String, value: String, style: TextStyle = LocalTextStyle.current) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, Modifier.padding(end = Spacing.m), color = MaterialTheme.colorScheme.onSurfaceVariant, style = style)
        Text(value, style = style)
    }
}

/** An icon of [VapoIcons] in the current content color; 20 dp fits next to body text. */
@Composable
@Suppress("ComposableParamOrder") // the current order reads better, callers name their arguments
fun VIcon(
    icon: ImageVector,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    tint: Color = LocalContentColor.current,
) = Icon(icon, contentDescription, modifier.size(size), tint)

/**
 * Round icon button (48 dp touch target) for top bars and cards. [description] is read out by
 * screen readers, since the button shows no text.
 */
@Composable
fun IconAction(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 24.dp,
) = IconButton(onClick = onClick, modifier = Modifier.behindTour(), enabled = enabled) {
    Icon(icon, description, Modifier.size(size), if (enabled) tint else tint.copy(alpha = 0.38f))
}

/** Icon followed by text, for buttons, chips and menu entries. */
@Composable
fun IconLabel(
    icon: ImageVector,
    text: String,
    size: Dp = 18.dp,
    tint: Color = LocalContentColor.current,
    style: TextStyle = LocalTextStyle.current,
) = Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, null, Modifier.size(size), tint)
    Spacer(Modifier.width(8.dp))
    Text(text, style = style)
}

/**
 * Lets an element reach [bleed] past its parent's padding on both sides. A horizontally scrolling
 * row then runs to the card's (or screen's) edge instead of being cut off inside the padding.
 */
fun Modifier.bleed(bleed: Dp): Modifier = layout { measurable, constraints ->
    if (!constraints.hasBoundedWidth) {
        val p = measurable.measure(constraints)
        return@layout layout(p.width, p.height) { p.place(0, 0) }
    }
    val extra = bleed.roundToPx() * 2
    val p = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(p.width - extra, p.height) { p.place(-extra / 2, 0) }
}

/**
 * Horizontal scrolling that runs to the edge of a parent with [bleed] padding, while the first
 * and last item still line up with the rest of the content.
 */
@Composable
fun Modifier.edgeScroll(bleed: Dp = 16.dp): Modifier =
    bleed(bleed).horizontalScroll(rememberScrollState()).padding(horizontal = bleed)

/** Small heading of a group of settings inside a card or sheet (accent color, a little room above). */
@Composable
fun SubHeader(text: String) =
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))

/**
 * A longer explanation behind "ⓘ How it works": folded by default so it does not push the content
 * down; a tap shows or hides it.
 */
@Composable
fun CollapsibleHint(text: String, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        TextButton(onClick = { open = !open }, Modifier.foldState(open), contentPadding = PaddingValues(horizontal = 4.dp)) {
            VIcon(VapoIcons.Info, size = 18.dp)
            Spacer(Modifier.width(6.dp))
            Text(strings.howItWorks)
            VIcon(if (open) VapoIcons.ExpandMore else VapoIcons.ChevronRight, size = 18.dp)
        }
        if (open)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * A checkbox with its label as one control: the whole row toggles, and screen readers read the
 * label together with the state (a separate Text next to a Checkbox stays unlabeled for them).
 */
@Composable
fun CheckboxRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) =
    Row(
        Modifier.behindTour().then(modifier).fillMaxWidth().toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
        Text(label)
    }

/**
 * Landscape with room for two columns: the window is wider than high and at least 600 dp wide.
 * Screens then put things side by side instead of below each other.
 */
@ReadOnlyComposable
@Composable
fun isWideLayout(): Boolean {
    val size = LocalWindowInfo.current.containerSize
    val widthDp = with(LocalDensity.current) { size.width.toDp() }
    return size.width > size.height && widthDp >= 600.dp
}

/** Below this height (a phone in landscape) half a window is too little for a sheet, [rememberPageSheetState]. */
private val SHORT_WINDOW = 480.dp

/**
 * State of a bottom sheet that opens at half height, but fully in a short window: a phone in landscape
 * showed the running balloon measurement without its "full" button (#158).
 *
 * @param full always open fully, for a sheet whose main buttons are at its end.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberPageSheetState(full: Boolean = false): SheetState {
    val height = LocalWindowInfo.current.containerSize.height
    return rememberModalBottomSheetState(skipPartiallyExpanded = full || with(LocalDensity.current) { height.toDp() } < SHORT_WINDOW)
}

/**
 * Visible height of the left pane of a wide [TwoPane] (its padding already taken off), null in a
 * single column. Lets the control page choose the round dial in landscape when it fits (#17).
 */
val LocalPaneHeight = androidx.compose.runtime.compositionLocalOf<Dp?> { null }

/**
 * Widest the pages get (#117): a maximized desktop window or a big tablet shows them centered on the
 * normal background, so buttons do not stretch over the whole screen. Phones never reach it.
 */
val MAX_CONTENT_WIDTH = 1200.dp

/**
 * Widest the right pane of a wide [TwoPane] gets (#117): it holds buttons and cards, which only grow
 * wider and harder to reach with the mouse. The left pane (the dial) takes the rest.
 */
private val MAX_RIGHT_PANE_WIDTH = 560.dp

/** Top + bottom padding of the left pane of a wide [TwoPane]. */
private val LEFT_PANE_PADDING = 28.dp

/**
 * Two panes side by side when [wide] (each scrolls on its own), otherwise one scrolling column
 * with [left] above [right]. Both get 16 dp padding and 12 dp between their items. The left pane
 * provides its visible height as [LocalPaneHeight].
 */
@Composable
@Suppress("ComposableParamOrder") // the current order reads better, callers name their arguments
fun TwoPane(
    wide: Boolean,
    modifier: Modifier = Modifier,
    left: @Composable ColumnScope.() -> Unit,
    right: @Composable ColumnScope.() -> Unit,
    /** Wide only: stays on top of the left pane and does not scroll (e.g. the device name and its buttons). */
    leftTop: (@Composable () -> Unit)? = null,
    /** Scroll position of the left pane, narrow of the whole column; for callers that scroll it themselves. */
    leftScroll: ScrollState = rememberScrollState(),
) {
    if (wide) {
        // Equal halves up to MAX_RIGHT_PANE_WIDTH for the right pane, the left pane gets what is left
        androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxSize()) {
        val rightWidth = minOf((maxWidth - 4.dp) / 2, MAX_RIGHT_PANE_WIDTH)
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                if (leftTop != null)
                    Box(Modifier.padding(start = 16.dp, top = 8.dp, end = 8.dp)) { leftTop() }
                // The left pane scrolls, so its content cannot see how high it is: pass the visible height on
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f)) {
                    androidx.compose.runtime.CompositionLocalProvider(LocalPaneHeight provides maxHeight - LEFT_PANE_PADDING) {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(leftScroll).padding(start = 16.dp, top = 12.dp, bottom = 16.dp, end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            content = left,
                        )
                    }
                }
            }
            Column(
                Modifier.width(rightWidth).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 8.dp, top = 16.dp, bottom = 16.dp, end = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = right,
            )
        }
        }
    } else {
        Column(
            modifier.fillMaxSize().verticalScroll(leftScroll).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            left()
            right()
        }
    }
}

