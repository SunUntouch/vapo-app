package sunny.app.sb.vapo.ui

import kotlin.math.ceil
import kotlin.math.roundToInt
import sunny.app.sb.vapo.i18n.Strings
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.settings.WidgetListMode
import sunny.app.sb.vapo.util.withUnit

/**
 * Which layout the control widget gets at a size, and how its texts are shortened in narrow widgets
 * (inbox/vapo-app#90). Pure functions, so the choice can be tested without a launcher; the Android
 * widget only turns the result into RemoteViews.
 *
 * Why stages: from Android 12 on, a `RemoteViews(Map<SizeF, RemoteViews>)` lets the **host** pick the
 * view by the real size of the widget, while the sizes a launcher reports can be larger than what it
 * gives (Microsoft Launcher: reports ~110 dp, gives 99 dp). So the map holds fixed stages at the
 * minimum height of every layout, next to the reported sizes; the host then takes the largest layout
 * that really fits.
 */

/** The layouts of the control widget, from the smallest to the largest. */
enum class ControlLayout {
    /** One line: status dot, temperatures (or the device name) and one button (`widget_control_row`). */
    Row,

    /** Title line, temperatures and the heater or connect button (`widget_control_small`). */
    Small,

    /** Title, temperatures and the controls filling the rest (`widget_control_fill`). */
    Large,

    /** Title, temperatures, controls and the favorites below (`widget_control_large`). */
    LargeFavorites,
}

/** One entry of the size map: the layout built for a widget of [width] × [height] dp. */
data class SizedLayout(val width: Float, val height: Float, val layout: ControlLayout)

/** A size in dp as a launcher reports it. */
data class WidgetSize(val width: Float, val height: Float)

/** Sizes in dp of the parts of the control widget layouts (as in their XML files) at font scale 1. */
object ControlWidgetParts {
    /** Largest number of sizes in one RemoteViews size map (an Android limit). */
    const val MAX_SIZES = 16

    /** Smallest width the widget can be resized to (`minResizeWidth`), and the narrowest stage. */
    const val MIN_WIDTH = 110f

    /** From this width on the large layouts are used (four buttons in a row). */
    const val LARGE_MIN_WIDTH = 220f

    /** Title line (13 sp) and lock (26 dp) of the large layouts. */
    const val LARGE_TITLE_LINE = 18
    const val LARGE_LOCK = 26

    /** Temperature line (26 sp) of the large layouts. */
    const val LARGE_TEMPS_LINE = 34

    /** Title line (12 sp) and lock (22 dp) of the small layout. */
    const val SMALL_TITLE_LINE = 16
    const val SMALL_LOCK = 22

    /** Temperature line (20 sp) of the small layout and its text size. */
    const val SMALL_TEMPS_LINE = 27
    const val SMALL_TEMPS_SP = 20f

    /** Button of the small layout: 48 × 40 dp with 3 dp margin on every side. */
    const val SMALL_BUTTON_HEIGHT = 46
    const val SMALL_BUTTON_WIDTH = 54

    /** One-line layout: padding (vertical, horizontal), button height, text line (15 sp) and size. */
    const val ROW_PADDING_VERTICAL = 4
    const val ROW_PADDING_HORIZONTAL = 10
    const val ROW_BUTTON = 32
    const val ROW_TEXT_LINE = 20
    const val ROW_TEXT_SP = 15f

    /** Status dot of the one-line layout (10 sp text and 5 dp margin), at font scale 1. */
    const val ROW_DOT = 12

    /** Button of the one-line layout: margin before it, padding on both sides, icon, gap to the label. */
    const val ROW_BUTTON_MARGIN = 6
    const val ROW_BUTTON_PADDING = 8
    const val ROW_ICON = 18
    const val ROW_LABEL_GAP = 6
    const val ROW_LABEL_SP = 13f

    /** Largest text of the one-line layout in dp: with the line spacing it fills the height of the button. */
    const val ROW_MAX_TEXT = 24f

    /** Smallest text in dp a widget shrinks to, only reached near the smallest width, see [fitText]. */
    const val MIN_TEXT = 10f

    /** The device name of a one-line widget keeps at least this much room before the button gets its label. */
    const val ROW_MIN_NAME = 64

    /**
     * Added to the minimum height of a stage: the host rounds the real size up before it compares
     * (`ceil(size) >= stage`), so a stage at exactly the minimum height would also be taken in a view up
     * to 1 dp lower than that.
     */
    const val HOST_ROUNDING = 1f

    /** Height of the "+N more" line below the favorites (as in the layouts). */
    const val MORE_LINE = 22

    /**
     * Width of one character as a share of the text size: a little above the real average of digits,
     * letters and "°", so an estimate rather picks the shorter text than cuts one.
     */
    const val CHAR_WIDTH_EM = 0.6f
}

/**
 * Minimum heights of the control widget layouts for spacing [metrics], system font scale [fontScale],
 * [favorites] shown favorites (0 when they are switched off or the widget has none) in list mode
 * [listMode], and the size map built from them.
 */
class ControlWidgetSizing(
    private val metrics: WidgetMetrics,
    private val fontScale: Float,
    favorites: Int,
    listMode: WidgetListMode = WidgetListMode.List,
) {
    private val p = ControlWidgetParts

    /** [dp] of a text line, grown with the font scale. */
    private fun text(dp: Int) = (dp * fontScale).roundToInt()

    /** Height of one row of favorites (compact or normal entries). */
    private val itemHeight = if (listMode == WidgetListMode.Compact) metrics.compactItem else metrics.item

    /** Rows the favorites need (two per row in the grid). */
    private val favoriteRows = if (listMode == WidgetListMode.Grid) (favorites + 1) / 2 else favorites

    /** Height of the one-line layout. */
    val rowHeight: Int = 2 * p.ROW_PADDING_VERTICAL + maxOf(text(p.ROW_TEXT_LINE), p.ROW_BUTTON)

    /** Height of the small layout: padding, title line (or lock) and temperatures (or button). */
    val smallHeight: Int =
        2 * metrics.padding + maxOf(text(p.SMALL_TITLE_LINE), p.SMALL_LOCK) + maxOf(text(p.SMALL_TEMPS_LINE), p.SMALL_BUTTON_HEIGHT)

    /** Height of the large layout without favorites: padding, title, temperatures, gap, controls. */
    val largeHeight: Int =
        2 * metrics.padding + maxOf(text(p.LARGE_TITLE_LINE), p.LARGE_LOCK) + text(p.LARGE_TEMPS_LINE) + metrics.gap + metrics.button

    /** Height above the favorites of the large layout: [largeHeight] and the gap to the list. */
    val headerHeight: Int = largeHeight + metrics.gap

    /**
     * Height of the large layout with [rows] rows of favorites (0 = only the "+N more" line); the
     * "+N more" line counts in while not all rows are shown. Matches the room the widget gives the list.
     */
    fun favoritesHeight(rows: Int): Int {
        if (rows <= 0)
            return headerHeight + p.MORE_LINE
        val list = rows * (itemHeight + metrics.gap) - metrics.gap
        return headerHeight + list + if (rows < favoriteRows) p.MORE_LINE else 0
    }

    /** Height the [layout] needs at least. */
    fun minHeight(layout: ControlLayout): Int = when (layout) {
        ControlLayout.Row -> rowHeight
        ControlLayout.Small -> smallHeight
        ControlLayout.Large -> largeHeight
        ControlLayout.LargeFavorites -> favoritesHeight(0)
    }

    /** The largest layout that fits [width] × [height] dp, or the one-line layout when none does. */
    fun layoutFor(width: Float, height: Float): ControlLayout {
        val wide = width >= p.LARGE_MIN_WIDTH
        return when {
            wide && favoriteRows > 0 && height >= favoritesHeight(0) -> ControlLayout.LargeFavorites
            wide && height >= largeHeight -> ControlLayout.Large
            height >= smallHeight -> ControlLayout.Small
            else -> ControlLayout.Row
        }
    }

    /**
     * The size map for a widget the launcher [reported] at: fixed stages first (every layout at its
     * minimum height, in the narrowest width, [ControlWidgetParts.LARGE_MIN_WIDTH] and the two widest
     * reported widths; at most 14 entries), then the reported sizes, then more heights of the favorites layout so the number of
     * favorites follows the real height. At most [ControlWidgetParts.MAX_SIZES] entries; the stages are
     * never cut, the reported sizes and extra favorite heights share what is left.
     */
    fun entries(reported: List<WidgetSize>): List<SizedLayout> {
        // Two reported widths at most (portrait and landscape), so the stages stay within the limit
        val reportedWidths = reported.map { it.width.coerceAtLeast(p.MIN_WIDTH) }.distinct().sortedDescending().take(2)
        val widths = (reportedWidths + p.MIN_WIDTH + p.LARGE_MIN_WIDTH).distinct().sortedDescending()
        fun stage(w: Float, height: Int, layout: ControlLayout) = SizedLayout(w, height + p.HOST_ROUNDING, layout)
        val stages = widths.flatMap { w ->
            listOfNotNull(
                stage(w, rowHeight, ControlLayout.Row),
                stage(w, smallHeight, ControlLayout.Small),
                if (w >= p.LARGE_MIN_WIDTH) stage(w, largeHeight, ControlLayout.Large) else null,
                if (w >= p.LARGE_MIN_WIDTH && favoriteRows > 0) stage(w, favoritesHeight(0), ControlLayout.LargeFavorites) else null,
            )
        }
        // The narrowest one-line stage is the smallest entry, so the host falls back to it when nothing fits
        val result = distinctSizes(stages.sortedBy { it.width * it.height }.take(1) + stages).toMutableList()
        val own = distinctSizes(reported.map { SizedLayout(it.width, it.height, layoutFor(it.width, it.height)) })
            .filter { r -> result.none { it.width == r.width && it.height == r.height } }
        // More heights for the favorites: row by row, in every wide width
        val largeWidths = widths.filter { it >= p.LARGE_MIN_WIDTH }
        val steps = (1..favoriteRows).flatMap { rows ->
            largeWidths.map { w -> stage(w, favoritesHeight(rows), ControlLayout.LargeFavorites) }
        }.filter { s -> result.none { it.width == s.width && it.height == s.height } }
        val stepRoom = (p.MAX_SIZES - result.size - own.size).coerceAtLeast(0)
        result += steps.take(stepRoom)
        result += own
        result += steps.drop(stepRoom)
        return distinctSizes(result).take(p.MAX_SIZES)
    }

    private fun distinctSizes(list: List<SizedLayout>) = list.distinctBy { it.width to it.height }
}

/**
 * The entry Android's widget host (12+) shows in a view of [width] × [height] dp: of the entries that
 * fit, the one closest to the view size; when none fits, the smallest (as `RemoteViews` does it with
 * a size map).
 */
fun hostPick(entries: List<SizedLayout>, width: Float, height: Float): SizedLayout {
    require(entries.isNotEmpty())
    if (entries.size == 1)
        return entries.first()
    val epsilon = 0.01f
    val fitting = entries.filter { ceil(width + epsilon) >= it.width && ceil(height + epsilon) >= it.height }
    if (fitting.isEmpty())
        return entries.minBy { it.width * it.height }
    return fitting.minBy { (width - it.width) * (width - it.width) + (height - it.height) * (height - it.height) }
}

/** The temperatures in four lengths: [full] "182 °C  →  185 °C", [short] "182 → 185 °C", [current] "182 °C", [bare] "182°". */
data class TemperatureTexts(val full: String, val short: String, val current: String, val bare: String) {
    /** From longest to shortest. */
    val forms: List<String> get() = listOf(full, short, current, bare)
}

/** [current] and [target] (°C, null = unknown) in the lengths of [TemperatureTexts], in [unit]. */
fun temperatureTexts(s: Strings, current: Double?, target: Double?, unit: TempUnit): TemperatureTexts {
    fun number(c: Double?) = c?.let { s.degreesNumber(it, unit) } ?: "–"
    return TemperatureTexts(
        full = s.degreesOrDash(current, unit) + "  →  " + s.degreesOrDash(target, unit),
        short = number(current) + " → " + withUnit(number(target), unit.symbol),
        current = s.degreesOrDash(current, unit),
        bare = number(current) + "°",
    )
}

/** Estimated width in dp of [text] at [sp] and font scale [fontScale] (rather too wide than too narrow). */
fun estimateTextWidth(text: String, sp: Float, fontScale: Float): Float =
    text.length * sp * fontScale * ControlWidgetParts.CHAR_WIDTH_EM

/** Rounding of the text sizes in dp, far below what can be seen. */
private const val ROUNDING = 0.01f

/** A widget text that fits its place, with its text size [dp] (not sp: the system font size is already in it). */
data class FittedText(val text: String, val dp: Float)

/**
 * The form of a text (longest first) to show in [roomDp], and how large (inbox/vapo-app#148). A widget line cannot
 * scroll and "No devi…" or "18…" says nothing, so it takes the longest form that fits
 * 1. in the size [sp] with the system font scale [fontScale],
 * 2. else at least in the size [sp] of the normal font scale (with a large font a short form stays large),
 * 3. else shrunk down to [ControlWidgetParts.MIN_TEXT].
 *
 * Null = no form fits. [maxDp] limits the size where the line has no more height.
 */
fun fitText(forms: List<String>, roomDp: Float, sp: Float, fontScale: Float, maxDp: Float = Float.MAX_VALUE): FittedText? {
    val largest = minOf(sp * fontScale, maxDp)
    return listOf(largest, minOf(sp, largest), ControlWidgetParts.MIN_TEXT).firstNotNullOfOrNull { least ->
        forms.map { FittedText(it, minOf(largest, roomDp / estimateTextWidth(it, 1f, 1f))) }.firstOrNull { it.dp >= least - ROUNDING }
    }
}

/** Like [fitText], but the last form in the smallest size when nothing fits: for names, which may end in "…". */
fun fitOrCut(forms: List<String>, roomDp: Float, sp: Float, fontScale: Float, maxDp: Float = Float.MAX_VALUE): FittedText =
    fitText(forms, roomDp, sp, fontScale, maxDp) ?: FittedText(forms.last(), ControlWidgetParts.MIN_TEXT)

/** Room in dp beside the button of the small layout [width] dp wide with [padding] on each side. */
fun smallTextRoom(width: Float, padding: Int): Float = width - 2 * padding - ControlWidgetParts.SMALL_BUTTON_WIDTH

/** What an unbound widget says: its [text], and whether the button is shown beside it. */
data class UnboundText(val text: FittedText, val button: Boolean)

/**
 * The text of an unbound widget: one of [forms] beside the button, or, when that is too narrow to read, [action] alone
 * over the full width ([roomAlone]) without the button; the whole widget opens the device choice anyway.
 */
fun unboundText(
    forms: List<String>,
    action: String,
    roomBesideButton: Float,
    roomAlone: Float,
    sp: Float,
    fontScale: Float,
    maxDp: Float = Float.MAX_VALUE,
): UnboundText {
    val beside = fitText(forms, roomBesideButton, sp, fontScale, maxDp)
    if (beside != null && beside.dp >= minOf(ControlWidgetParts.MIN_TEXT * fontScale, maxDp))
        return UnboundText(beside, button = true)
    return UnboundText(fitOrCut(listOf(action), roomAlone, sp, fontScale, maxDp), button = false)
}

/** The first of [texts] (longest first) that fits [roomDp] at [sp], or the last one when none does. */
fun firstFitting(texts: List<String>, roomDp: Float, sp: Float, fontScale: Float): String =
    texts.firstOrNull { estimateTextWidth(it, sp, fontScale) <= roomDp } ?: texts.last()

/** Temperature text of the small layout [width] dp wide with [padding] on each side: full, short or only the current one. */
fun smallTemperature(texts: TemperatureTexts, width: Float, padding: Int, fontScale: Float): FittedText =
    fitOrCut(texts.forms, smallTextRoom(width, padding), ControlWidgetParts.SMALL_TEMPS_SP, fontScale)

/**
 * What the one-line layout shows: [text] in front, whether the button shows its [buttonLabel] next to the
 * icon, and the device [name] dimmed behind the text (null = no room for it).
 */
data class RowContent(val text: String, val buttonLabel: Boolean, val name: String? = null)

/** Separator between the temperatures and the device name in the one-line layout. */
const val ROW_NAME_SEPARATOR = " · "

/** Width in dp of the one-line button with or without its [label]. */
private fun rowButtonWidth(label: String?, fontScale: Float): Float {
    val p = ControlWidgetParts
    val base = p.ROW_BUTTON_MARGIN + 2 * p.ROW_BUTTON_PADDING + p.ROW_ICON
    return base + (label?.let { p.ROW_LABEL_GAP + estimateTextWidth(it, p.ROW_LABEL_SP, fontScale) } ?: 0f)
}

/** Room in dp for the text of a one-line widget [width] dp wide, next to the dot and the button. */
internal fun rowTextRoom(width: Float, fontScale: Float, label: String?): Float =
    width - 2 * ControlWidgetParts.ROW_PADDING_HORIZONTAL - ControlWidgetParts.ROW_DOT * fontScale - rowButtonWidth(label, fontScale)

/**
 * One line with temperatures: the short form "182 → 185 °C", or only the current temperature when
 * that does not fit; the button keeps its [label] only while the short form fits next to it. The device
 * [name] follows as "182 → 185 °C · Volcano" only when it fits whole with the short form and the label.
 */
fun rowTemperature(texts: TemperatureTexts, width: Float, fontScale: Float, label: String, name: String? = null): RowContent {
    val sp = ControlWidgetParts.ROW_TEXT_SP
    val room = rowTextRoom(width, fontScale, label)
    if (estimateTextWidth(texts.short, sp, fontScale) <= room) {
        // The name only when it fits whole behind the temperatures, never at their cost (inbox/vapo-app#104)
        val withName = name?.takeIf { it.isNotBlank() && estimateTextWidth(texts.short + ROW_NAME_SEPARATOR + it, sp, fontScale) <= room }
        return RowContent(texts.short, buttonLabel = true, name = withName)
    }
    return RowContent(firstFitting(listOf(texts.short, texts.current), rowTextRoom(width, fontScale, null), sp, fontScale), buttonLabel = false)
}

/** The first of [forms] that fits beside the button of a one-line widget ([label] = shown in the button, null = only its icon). */
fun rowText(forms: List<String>, width: Float, fontScale: Float, label: String?): FittedText =
    fitOrCut(forms, rowTextRoom(width, fontScale, label), ControlWidgetParts.ROW_TEXT_SP, fontScale, ControlWidgetParts.ROW_MAX_TEXT)

/** Text size in dp of the label in the button of a one-line widget. */
fun rowLabelDp(fontScale: Float): Float = minOf(ControlWidgetParts.ROW_LABEL_SP * fontScale, ControlWidgetParts.ROW_MAX_TEXT)

/** An unbound one-line widget: [title] beside "[action]", or only [action] when it is too narrow for that. */
fun unboundRow(title: String, action: String, width: Float, fontScale: Float): UnboundText {
    val p = ControlWidgetParts
    val label = action.takeIf { rowName(title, width, fontScale, action).buttonLabel }
    return unboundText(listOf(title), action, rowTextRoom(width, fontScale, label), width - 2 * p.ROW_PADDING_HORIZONTAL, p.ROW_TEXT_SP, fontScale, p.ROW_MAX_TEXT)
}

/** One line with a [name] (cut with "…" when long): the button keeps its [label] while the name keeps some room. */
fun rowName(name: String, width: Float, fontScale: Float, label: String): RowContent =
    RowContent(name, buttonLabel = rowTextRoom(width, fontScale, label) >= ControlWidgetParts.ROW_MIN_NAME)
