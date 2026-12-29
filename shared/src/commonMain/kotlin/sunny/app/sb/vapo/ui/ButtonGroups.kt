package sunny.app.sb.vapo.ui

import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.ui.theme.Spacing
import sunny.app.sb.vapo.ui.theme.connectedShape
import sunny.app.sb.vapo.ui.tour.behindTour
import sunny.app.sb.vapo.util.withUnit
import kotlin.math.min

/*
 * Buttons that belong together: one connected group over the full row width, outer corners round,
 * inner corners small. Used for −/+ steppers, choices out of a few options and action pairs.
 */

/** From this font scale on, a choice shows its check mark or icon above the label. */
internal const val STACKED_FONT_SCALE = 1.5f

/** Largest factor by which the height of a group button follows the font size. */
private const val MAX_BUTTON_GROWTH = 1.3f

/** Height of the buttons in a group: grows with the font, but not without limit. */
@ReadOnlyComposable
@Composable
private fun groupHeight(): Dp = 44.dp * min(LocalDensity.current.fontScale, MAX_BUTTON_GROWTH).coerceAtLeast(1f)

/** Check mark of the chosen quick temperature in [TargetRow]. */
private val TARGET_MARK_SIZE = 12.dp

/** Height of a compact [StepperGroup]. */
internal val COMPACT_GROUP_HEIGHT = 40.dp

/**
 * Shape of button [index] of [count] connected buttons, following the corner setting. [outer]
 * overrides the outer corners (big action pairs); with square corners chosen they stay square.
 */
@Composable
fun groupShape(index: Int, count: Int, outer: Dp? = null): Shape {
    val shapes = VapoTheme.shapes
    val end = if (shapes.cornerRadius == 0) 0.dp else outer ?: shapes.groupOuter
    return connectedShape(index, count, end, shapes.groupInner)
}

/**
 * A number with −/+ buttons as one connected group over the full width: big step, step, the value,
 * step, big step. Buttons repeat while held ([RepeatButton]).
 *
 * @param text how the value is written; by default the number with its [unit]
 * @param compact a lower group with smaller icons and labels, for tight places such as the
 *   temperature bar on the sequencer lanes
 */
@Composable
fun StepperGroup(
    value: Int,
    onChange: (Int) -> Unit,
    range: IntRange,
    unit: String,
    modifier: Modifier = Modifier,
    step: Int = 1,
    bigStep: Int? = null,
    enabled: Boolean = true,
    text: (Int) -> String = { withUnit(it, unit) },
    compact: Boolean = false,
) {
    val s = strings
    val colors = MaterialTheme.colorScheme
    val current by rememberUpdatedState(value)
    fun set(v: Int) = onChange(v.coerceIn(range))
    val count = if (bigStep == null) 3 else 5
    val height = if (compact) COMPACT_GROUP_HEIGHT else groupHeight()
    val iconSize = if (compact) 16.dp else 18.dp
    val labelStyle = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge
    val valueStyle = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium

    Row(
        Modifier.behindTour().then(modifier).fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(Spacing.groupGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun RowScope.stepButton(index: Int, amount: Int, label: String?) {
            val up = amount > 0
            GroupStepButton(
                up,
                spoken = if (up) s.increaseBy(text(amount)) else s.decreaseBy(text(-amount)),
                onStep = { set(current + amount) },
                shape = groupShape(index, count),
                height = height,
                enabled = enabled && if (up) value < range.last else value > range.first,
                iconSize = iconSize,
                label = label,
                labelStyle = labelStyle,
            )
        }

        @Suppress("VarsWithoutStateBacking") // local counter of one composition pass, not state
        var index = 0
        bigStep?.let { big -> stepButton(index++, -big, "$big") }
        stepButton(index++, -step, null)
        // The value sits in its own field between the buttons
        Surface(
            Modifier.weight(2f).fillMaxHeight().heightIn(min = height),
            shape = groupShape(index++, count),
            color = colors.surfaceContainer,
        ) {
            Box(Modifier.padding(horizontal = Spacing.xs), contentAlignment = Alignment.Center) {
                WordFittingText(text(value), valueStyle, oneLine = true)
            }
        }
        stepButton(index++, step, null)
        bigStep?.let { big -> stepButton(index, big, "$big") }
    }
}

/** A setting with a number: the label on its own line, the [StepperGroup] below over the full width. */
@Composable
fun LabeledStepper(
    label: String,
    value: Int,
    onChange: (Int) -> Unit,
    range: IntRange,
    unit: String,
    step: Int = 1,
    bigStep: Int? = null,
    enabled: Boolean = true,
    text: (Int) -> String = { withUnit(it, unit) },
) = Column(Modifier.fillMaxWidth().padding(vertical = Spacing.xs), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(label)
    StepperGroup(value, onChange, range, unit, step = step, bigStep = bigStep, enabled = enabled, text = text)
}

/**
 * One choice out of a few fixed options, as a connected button group over the full width. The
 * selected button turns fully round and shows a check mark (or keeps its [icon]). Labels may take
 * two lines. Long or changing lists (devices, balloons) stay chips; the quick temperatures are a
 * [WrappingChoiceGroup].
 *
 * @param selected the chosen value; a value that is not among the options (or null) marks none,
 *   e.g. a target temperature set on the ring between two quick temperatures
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun <T> ChoiceGroup(
    options: List<Pair<T, String>>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: (T) -> ImageVector? = { null },
    /** False for a switch between sub pages: the round shape and the color alone say which one. */
    checkMark: Boolean = true,
) {
    val height = groupHeight()
    val stacked = LocalDensity.current.fontScale >= STACKED_FONT_SCALE
    Row(
        Modifier.behindTour().then(modifier).fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.groupGap),
    ) {
        options.forEachIndexed { i, (value, label) ->
            val checked = value == selected
            GroupToggle(
                checked, label, { onSelect(value) }, groupShape(i, options.size), height, enabled,
                mark = icon(value) ?: VapoIcons.Check.takeIf { checked && checkMark },
                stacked = stacked,
            )
        }
    }
}

/**
 * One option of a connected choice group ([ChoiceGroup], [TargetRow]): same width and height as its
 * neighbours, fully round while [checked]. With [stacked] (large font) the [mark] sits above the label.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RowScope.GroupToggle(
    checked: Boolean,
    label: String,
    onClick: () -> Unit,
    shape: Shape,
    height: Dp,
    enabled: Boolean,
    mark: ImageVector?,
    stacked: Boolean,
    /** Size of [mark]; narrow buttons (the eight places of [TargetRow]) use a smaller one. */
    markSize: Dp = 16.dp,
    /** Inner room left and right of the label. */
    padding: Dp = 6.dp,
) {
    val colors = MaterialTheme.colorScheme
    val shapes = VapoTheme.shapes
    ToggleButton(
        checked = checked,
        onCheckedChange = { onClick() },
        // Same width and height for every option, whatever the length of its label
        modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = height).semantics {
            role = Role.RadioButton
            this.selected = checked
        },
        enabled = enabled,
        shapes = ToggleButtonShapes(
            shape = shape,
            pressedShape = RoundedCornerShape(shapes.groupInner),
            checkedShape = RoundedCornerShape(shapes.groupOuter),
        ),
        colors = ToggleButtonDefaults.toggleButtonColors(
            containerColor = colors.surfaceContainerHigh,
            contentColor = colors.onSurface,
            checkedContainerColor = colors.secondaryContainer,
            checkedContentColor = colors.onSecondaryContainer,
        ),
        contentPadding = PaddingValues(horizontal = padding, vertical = 6.dp),
    ) {
        @Composable
        fun text() = WordFittingText(label, MaterialTheme.typography.labelLarge)
        // With a large font the mark moves above the label, which then keeps the full width
        if (stacked)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                mark?.let { VIcon(it, size = markSize) }
                text()
            }
        else {
            mark?.let {
                VIcon(it, size = markSize)
                Spacer(Modifier.width(if (markSize < 16.dp) 1.dp else Spacing.xs))
            }
            text()
        }
    }
}

/**
 * A − or + button of a connected group ([StepperGroup], [TargetRow]): repeats while held
 * ([RepeatButton]), [spoken] is what the screen reader says, [label] an optional step size next to it.
 */
@Composable
private fun RowScope.GroupStepButton(
    up: Boolean,
    spoken: String,
    onStep: () -> Unit,
    shape: Shape,
    height: Dp,
    enabled: Boolean,
    iconSize: Dp = 18.dp,
    label: String? = null,
    labelStyle: TextStyle = MaterialTheme.typography.labelLarge,
) {
    val colors = MaterialTheme.colorScheme
    RepeatButton(
        onStep,
        Modifier.weight(1f).fillMaxHeight().heightIn(min = height).semantics { contentDescription = spoken },
        enabled = enabled,
        shape = shape,
        // Narrow buttons: little inner room, one line each
        contentPadding = PaddingValues(horizontal = Spacing.xs),
        containerColor = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
    ) {
        // Next to the sign there is no room for a large "10": it was cut to "1", which reads as another step
        IconAndFittingLabel(if (up) VapoIcons.Add else VapoIcons.Remove, label, iconSize, labelStyle, gap = 2.dp)
    }
}

/**
 * The target temperature as one connected group (#58 variant B): − · the quick temperatures · +.
 * − / + change the target by one degree and repeat while held; a quick temperature is marked while
 * it is the target (a target set in between marks none). The current value itself is in the dial.
 * Without quick temperatures the value stands between − and +. Too many quick temperatures for one
 * row wrap like [WrappingChoiceGroup]: − and + stay at the ends of the first row.
 *
 * @param quick the quick temperatures in the display unit, already limited to [range]
 * @param onStep a change by − / + (for the usage counter), [onQuick] a quick temperature
 */
@Composable
fun TargetRow(
    value: Int,
    quick: List<Int>,
    range: IntRange,
    unit: String,
    onStep: (Int) -> Unit,
    onQuick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val s = strings
    val current by rememberUpdatedState(value)
    val height = groupHeight()
    val stacked = LocalDensity.current.fontScale >= STACKED_FONT_SCALE
    // − and + count as two places of the first row
    val perRow = (if (stacked) CHOICES_PER_ROW_LARGE_FONT else CHOICES_PER_ROW) + 2
    val rows = if (quick.isEmpty()) listOf(0) else choiceRows(quick.size + 2, perRow).let { sizes ->
        // The first row gives two places to − and +
        listOf(sizes.first() - 2) + sizes.drop(1)
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.groupGap)) {
        @Suppress("VarsWithoutStateBacking") // local counter of one composition pass, not state
        var start = 0
        rows.forEachIndexed { r, size ->
            val first = r == 0
            val count = size + if (first) (if (quick.isEmpty()) 3 else 2) else 0
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.groupGap),
            ) {
                @Suppress("VarsWithoutStateBacking") // local counter of one composition pass, not state
                var index = 0
                if (first)
                    GroupStepButton(
                        false, s.decreaseBy(withUnit(1, unit)), { onStep((current - 1).coerceIn(range)) },
                        groupShape(index++, count), height, enabled && value > range.first,
                    )
                if (quick.isEmpty())
                    Surface(
                        Modifier.weight(2f).fillMaxHeight().heightIn(min = height),
                        shape = groupShape(index++, count),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Box(Modifier.padding(horizontal = Spacing.xs), contentAlignment = Alignment.Center) {
                            WordFittingText(withUnit(value, unit), MaterialTheme.typography.titleMedium, oneLine = true)
                        }
                    }
                quick.subList(start, start + size).forEach { q ->
                    val checked = q == value
                    GroupToggle(
                        checked, "$q", { onQuick(q.coerceIn(range)) }, groupShape(index++, count), height, enabled,
                        mark = VapoIcons.Check.takeIf { checked }, stacked = stacked,
                        // Up to eight places in a row: a small check, little room, so "185" keeps its size
                        markSize = TARGET_MARK_SIZE, padding = 2.dp,
                    )
                }
                if (first)
                    GroupStepButton(
                        true, s.increaseBy(withUnit(1, unit)), { onStep((current + 1).coerceIn(range)) },
                        groupShape(index, count), height, enabled && value < range.last,
                    )
            }
            start += size
        }
    }
}

/** One button of an [ActionGroup]: its symbol, label, whether it can be used and what it does. */
class GroupAction(val icon: ImageVector, val label: String, val enabled: Boolean = true, val onClick: () -> Unit)

/**
 * Actions that belong together ("back up" + "restore", "choose folder" + "back up now") as one
 * connected group over the full width: outer corners round, inner ones small, every button equally
 * wide AND high. Before, each place built its own row of buttons with the lone-button padding of
 * 24 dp, so on a phone "Ordner wählen" wrapped and its button grew taller than "Jetzt sichern", and
 * "Wiederherstellen" broke inside the word (2026-12-06). Here the padding is small, the label never
 * breaks inside a word ([WordFittingText]) and with a large font the symbol moves above it.
 */
@Composable
fun ActionGroup(actions: List<GroupAction>, modifier: Modifier = Modifier) {
    val height = groupHeight()
    Row(
        modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(Spacing.groupGap),
    ) {
        actions.forEachIndexed { i, action ->
            FilledTonalButton(
                onClick = action.onClick,
                modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = height),
                enabled = action.enabled,
                shape = groupShape(i, actions.size),
                contentPadding = PaddingValues(horizontal = Spacing.s, vertical = 6.dp),
            ) {
                IconAndFittingLabel(action.icon, action.label, 18.dp, MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/**
 * A symbol with a [label] that always fits ([WordFittingText]): side by side, and with a large font
 * the symbol above, so the label keeps the full width of the button.
 */
@Composable
internal fun IconAndFittingLabel(icon: ImageVector, label: String?, iconSize: Dp, style: TextStyle, gap: Dp = 6.dp) {
    if (LocalDensity.current.fontScale >= STACKED_FONT_SCALE)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            VIcon(icon, size = iconSize)
            label?.let { WordFittingText(it, style) }
        }
    else
        Row(verticalAlignment = Alignment.CenterVertically) {
            VIcon(icon, size = iconSize)
            label?.let {
                Spacer(Modifier.width(gap))
                WordFittingText(it, style)
            }
        }
}

/**
 * A centered label of up to two lines that never breaks inside a word: when its longest word is
 * wider than the room (a narrow button with a 200 % font, "Schlauch"), the font shrinks just
 * enough for that word to fit.
 *
 * A plain [Layout] that measures with a [TextMeasurer] and draws the result itself: the groups
 * ask for intrinsic heights (all buttons equally high), which `BoxWithConstraints` does not support.
 * The text drawn is the one stored while placing, as intrinsic queries measure but never place.
 * It is kept in a state that the draw phase reads: a new color at the same size (enabled after
 * connecting) must redraw, not only a new size. As the text is drawn, not composed, it is exposed
 * to accessibility services through the semantics.
 *
 * @param oneLine keeps a value and its unit ("220 °C") on one line, shrinking the whole of it
 */
@Composable
internal fun WordFittingText(text: String, style: TextStyle, oneLine: Boolean = false) {
    val measurer = rememberTextMeasurer()
    val color = LocalContentColor.current
    val resolved = style.merge(TextStyle(color = color, textAlign = TextAlign.Center))
    val placed = remember { mutableStateOf<TextLayoutResult?>(null) }
    Layout(
        Modifier
            .semantics { this.text = AnnotatedString(text) }
            .drawBehind { placed.value?.let { drawText(it) } },
    ) { _, constraints ->
        val result = fitWords(measurer, if (oneLine) text.replace(' ', NO_BREAK_SPACE) else text, resolved, constraints.maxWidth)
        layout(result.size.width, result.size.height) { placed.value = result }
    }
}

/** Looks like a space, but the line never breaks there. */
private const val NO_BREAK_SPACE = '\u00A0'

/** Lays [text] out in at most two lines within [room] px, shrunk so that no word is wider than [room]. */
private fun fitWords(measurer: TextMeasurer, text: String, style: TextStyle, room: Int): TextLayoutResult {
    fun naturalWidth(part: String, partStyle: TextStyle) =
        measurer.measure(part, partStyle, maxLines = 1, softWrap = false).size.width
    val bounded = room != Constraints.Infinity
    val widest = text.split(' ').filter { it.isNotEmpty() }.maxOfOrNull { naturalWidth(it, style) } ?: 0
    // A word laid out at exactly its measured width can still wrap (fractions of a pixel), hence the slack
    val scale = if (bounded && widest > 0 && widest + WORD_FIT_SLACK_PX > room)
        (room - WORD_FIT_SLACK_PX).coerceAtLeast(1).toFloat() / widest * WORD_FIT_MARGIN
    else 1f
    fun layOut(factor: Float): TextLayoutResult {
        val fitted = if (factor < 1f) style.copy(fontSize = style.fontSize * factor) else style
        // As wide as the text needs, at most the room; centered lines within that width
        val width = (naturalWidth(text, fitted) + WORD_FIT_SLACK_PX).let { if (bounded) min(it, room) else it }
        return measurer.measure(text, fitted, overflow = TextOverflow.Ellipsis, maxLines = 2, constraints = Constraints.fixedWidth(width))
    }
    // The single-line measure and the line breaker can differ by a few pixels for a word that is just
    // as wide as the room ("Ges|amt" at 200 %): check the real layout and shrink a little more if needed
    var factor = scale
    var result = layOut(factor)
    repeat(WORD_FIT_RETRIES) {
        if (!result.breaksInsideWord(text))
            return result
        factor *= WORD_FIT_STEP
        result = layOut(factor)
    }
    return result
}

/** True if a line of this layout ends inside a word of [text] (not at a space or the end). */
private fun TextLayoutResult.breaksInsideWord(text: String): Boolean =
    (0 until lineCount - 1).any { line ->
        val end = getLineEnd(line)
        end in 1 until text.length && text[end - 1] != ' ' && text[end] != ' '
    }

/** How often [fitWords] shrinks again when a word still breaks, and by how much each time. */
private const val WORD_FIT_RETRIES = 6
private const val WORD_FIT_STEP = 0.95f

/** A little room left over when a word is shrunk to fit, against rounding at the edge. */
private const val WORD_FIT_MARGIN = 0.97f

/** Pixels added to a measured width, so a word does not wrap at exactly its own width. */
private const val WORD_FIT_SLACK_PX = 2

/** Largest number of quick choices in one row: normal font, and from [STACKED_FONT_SCALE] on. */
const val CHOICES_PER_ROW = 6
const val CHOICES_PER_ROW_LARGE_FONT = 3

/**
 * Splits [count] options into rows of at most [perRow], as even as possible: 7 with 6 per row
 * become 4 + 3 instead of 6 + 1, so no button is much wider than the others.
 * Returns the size of every row; empty for no options.
 */
fun choiceRows(count: Int, perRow: Int): List<Int> {
    if (count <= 0)
        return emptyList()
    val per = perRow.coerceAtLeast(1)
    val rows = (count + per - 1) / per
    val base = count / rows
    val longer = count % rows
    // The first rows take the one extra each
    return List(rows) { if (it < longer) base + 1 else base }
}

/**
 * A [ChoiceGroup] for a longer list (quick temperatures): wraps into several connected rows of at
 * most [CHOICES_PER_ROW] (with a large font [CHOICES_PER_ROW_LARGE_FONT]), split evenly by
 * [choiceRows], with [Spacing.groupGap] between the rows.
 *
 * @param perRow how many options a row may hold; fewer than the default for longer labels
 */
@Composable
fun <T> WrappingChoiceGroup(
    options: List<Pair<T, String>>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    perRow: Int = if (LocalDensity.current.fontScale >= STACKED_FONT_SCALE) CHOICES_PER_ROW_LARGE_FONT else CHOICES_PER_ROW,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.groupGap)) {
        @Suppress("VarsWithoutStateBacking") // local counter of one composition pass, not state
        var start = 0
        choiceRows(options.size, perRow).forEach { size ->
            ChoiceGroup(options.subList(start, start + size), selected, onSelect, enabled = enabled)
            start += size
        }
    }
}

/** The small label above a group of buttons ("Target temperature", "Quick select"). */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
