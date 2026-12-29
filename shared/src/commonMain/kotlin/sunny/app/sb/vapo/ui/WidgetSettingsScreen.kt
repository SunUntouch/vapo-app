package sunny.app.sb.vapo.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import sunny.app.sb.vapo.ui.theme.connectedShape
import sunny.app.sb.vapo.settings.WidgetFunctionColors
import sunny.app.sb.vapo.settings.WidgetSpacing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.settings.WidgetListMode
import sunny.app.sb.vapo.settings.WidgetStyle
import sunny.app.sb.vapo.ui.theme.visibleOn
import sunny.app.sb.vapo.workflow.WorkflowRepository

/**
 * Colors of a home screen widget as ARGB ints (background without the opacity). The platform
 * computes them (Material You needs the system colors); the preview here and the real widgets use
 * the same values.
 */
data class WidgetColors(
    val background: Int,
    val text: Int,
    val button: Int,
    val accent: Int,
    /** Text and icons on [button]. */
    val onButton: Int = text,
    /** Text and icons on [accent]; the accent is the user's own color in most styles. */
    val onAccent: Int = readableOn(accent),
) {
    companion object {
        /** Text and button colors that stay readable on the [background] the user chose. */
        fun forBackground(background: Int, accent: Int): WidgetColors {
            val r = (background shr 16) and 0xFF
            val g = (background shr 8) and 0xFF
            val b = background and 0xFF
            val text = readableOn(background or (0xFF shl 24))
            // Buttons: the background a bit darker on light colors, a bit lighter on dark ones
            fun mix(c: Int, to: Int) = (c + (to - c) * 0.16).roundToInt()
            val to = if (text == BLACK) 0 else 255
            val button = (0xFF shl 24) or (mix(r, to) shl 16) or (mix(g, to) shl 8) or mix(b, to)
            return WidgetColors(
                background = background or (0xFF shl 24),
                text = text,
                button = button,
                accent = accent,
                // The button is not the background: on a middle tone the other one can be the better
                onButton = readableOn(button),
            )
        }

        /** The "like the app" look: fixed warm dark tones and the [accent] of the user's palette. */
        fun likeApp(accent: Int) = WidgetColors(0xFF1E1916.toInt(), 0xFFF2E6DC.toInt(), 0xFF3B322D.toInt(), accent)

        /** Fallback when the platform gives no colors. */
        val Default = likeApp(0xFFE0632B.toInt())

        private const val BLACK = 0xFF shl 24
    }
}

/** Background colors to pick for the "own color" style. */
private val WIDGET_COLORS = listOf("#1E1916", "#000000", "#263238", "#1A237E", "#1B5E20", "#4A148C", "#B71C1C", "#F5F0EB")

/**
 * Look of the home screen widgets, like the clock widget settings of Smart Sunrise: a preview of
 * both widgets on top (over a sample wallpaper, so the opacity is visible), the settings below.
 * Every change is saved right away; the placed widgets follow by themselves.
 *
 * @param colorsFor colors of a widget style on this platform (Material You needs the system).
 * @param pinWidget places a widget (true = favorites widget); null = not supported.
 */
@Composable
fun WidgetSettingsScreen(
    repo: SettingsRepository,
    workflows: WorkflowRepository,
    colorsFor: ((AppSettings) -> WidgetColors)?,
    pinWidget: ((favorites: Boolean, address: String?) -> Unit)?,
    onBack: () -> Unit,
) {
    val s = strings
    val settings by repo.settings.collectAsState()
    val all by workflows.workflows.collectAsState()
    val colors = colorsFor?.invoke(settings) ?: WidgetColors.Default
    // The real favorites, or (without any) a few workflow names, so the preview is never empty
    val names = all.filter { it.favorite }.map { it.name }.ifEmpty { all.take(4).map { it.name } }
    /** Function whose color is being picked, null = none. */
    var picking by rememberSaveable { mutableStateOf<WidgetFunction?>(null) }
    picking?.let { f ->
        val fc = settings.widgetFunctionColors
        val current = when (f) {
            WidgetFunction.Temperature -> fc.temperature
            WidgetFunction.Heater -> fc.heater
            WidgetFunction.Pump -> fc.pump
            WidgetFunction.Connect -> fc.connect
            WidgetFunction.Favorite -> fc.favorites
        }
        ColorPickerDialog(
            initial = parseRgbOr(current, colors.button),
            onPick = { argb ->
                val hex = argbToHex(argb)
                repo.update {
                    val c = it.widgetFunctionColors
                    it.copy(
                        widgetFunctionColors = when (f) {
                            WidgetFunction.Temperature -> c.copy(temperature = hex)
                            WidgetFunction.Heater -> c.copy(heater = hex)
                            WidgetFunction.Pump -> c.copy(pump = hex)
                            WidgetFunction.Connect -> c.copy(connect = hex)
                            WidgetFunction.Favorite -> c.copy(favorites = hex)
                        },
                    )
                }
                picking = null
            },
            onDismiss = { picking = null },
        )
    }

    Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        VapoTopBar(s.widgets, Modifier.bleed(16.dp), onBack = onBack)
        // The preview stays in sight while settings change: above them (portrait) or beside them (landscape)
        val wide = isWideLayout()
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (wide)
            Column(Modifier.weight(1f).padding(top = 12.dp).verticalScroll(rememberScrollState())) { WidgetPreview(colors, settings, names) }
        Column(Modifier.weight(1f)) {
        if (!wide)
            WidgetPreview(colors, settings, names)
        Column(
            Modifier.weight(1f).padding(top = 12.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(s.widgetColorTitle) {
                ChoiceGroup(
                    listOf(WidgetStyle.App to s.widgetStyleApp, WidgetStyle.MaterialYou to "Material You", WidgetStyle.Custom to s.widgetStyleCustom),
                    settings.widgetStyle,
                    { v -> repo.update { it.copy(widgetStyle = v) } },
                )
                if (settings.widgetStyle == WidgetStyle.Custom) {
                    Row(Modifier.padding(top = 2.dp).horizontalScroll(rememberScrollState()).selectableGroup()) {
                        WIDGET_COLORS.forEach { hex ->
                            val selected = settings.widgetColor.equals(hex, ignoreCase = true)
                            PictureChoice(selected, s.colorName(hex), { repo.update { it.copy(widgetColor = hex) } }) {
                                Box(
                                    Modifier.size(36.dp).clip(CircleShape)
                                        .background(Color(parseRgbOr(hex, colors.background)))
                                        .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape),
                                )
                            }
                        }
                    }
                }
                Text(s.widgetOpacity + ": ${settings.widgetOpacity} %", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                StepSlider(
                    value = settings.widgetOpacity.toFloat(),
                    onValueChange = { v -> repo.update { it.copy(widgetOpacity = (v / 5).roundToInt() * 5) } },
                    valueRange = 0f..100f,
                    step = 5f,
                    modifier = Modifier.sliderText("${settings.widgetOpacity} %", s.widgetOpacity),
                )
            }
            SectionCard(s.widgetLayoutTitle) {
                SwitchRow(s.widgetShowFavorites, settings.widgetShowFavorites, { v -> repo.update { it.copy(widgetShowFavorites = v) } }, s.widgetShowFavoritesHint)
                SubHeader(s.widgetSpacing)
                ChoiceGroup(
                    listOf(WidgetSpacing.Compact to s.spacingCompact, WidgetSpacing.Normal to s.spacingNormal, WidgetSpacing.Airy to s.spacingAiry),
                    settings.widgetSpacing,
                    { v -> repo.update { it.copy(widgetSpacing = v) } },
                )
            }
            SectionCard(s.functionColorsTitle) {
                SwitchRow(s.widgetColorByFunction, settings.widgetColorByFunction, { v -> repo.update { it.copy(widgetColorByFunction = v) } }, s.widgetColorByFunctionHint)
                if (settings.widgetColorByFunction) {
                    val fc = settings.widgetFunctionColors
                    listOf(
                        WidgetFunction.Temperature to (s.fnTemperature to fc.temperature),
                        WidgetFunction.Heater to (s.fnHeater to fc.heater),
                        WidgetFunction.Pump to (s.fnPump to fc.pump),
                        WidgetFunction.Connect to (s.fnConnect to fc.connect),
                        WidgetFunction.Favorite to (s.fnFavorites to fc.favorites),
                    ).forEach { (f, pair) ->
                        val (label, hex) = pair
                        // A swatch and the name; a tap opens the color wheel
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button, onClickLabel = s.chooseColor) { picking = f }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).background(Color(parseRgbOr(hex, colors.button)))
                                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                            )
                            Text(label, Modifier.padding(start = 12.dp))
                        }
                    }
                    TextButton(onClick = { repo.update { it.copy(widgetFunctionColors = WidgetFunctionColors()) } }) {
                        IconLabel(VapoIcons.RestartAlt, s.resetColors)
                    }
                }
            }
            SectionCard(s.widgetManyEntries) {
                Text(s.widgetManyEntriesHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChoiceGroup(
                    listOf(WidgetListMode.List to s.widgetModeList, WidgetListMode.Grid to s.widgetModeGrid, WidgetListMode.Compact to s.widgetModeCompact),
                    settings.widgetListMode,
                    { v -> repo.update { it.copy(widgetListMode = v) } },
                    Modifier.padding(top = 6.dp),
                )
            }
            if (pinWidget != null) {
                SectionCard(s.widgetAddTitle) {
                    Text(s.widgetsHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // The two kinds; the control widget then offers "choose device" itself
                    Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { pinWidget(false, null) }) { Text(s.widgetAddControl) }
                        OutlinedButton(onClick = { pinWidget(true, null) }) { Text(s.widgetAddFavorites) }
                    }
                }
            }
        }
        }
        }
    }
}

/**
 * Both widgets drawn with Compose over a sample wallpaper: the large control widget, and below it
 * the favorites widget next to the small control widget.
 */
@Composable
private fun WidgetPreview(c: WidgetColors, settings: AppSettings, names: List<String>) {
    val mode = settings.widgetListMode
    val m = settings.widgetSpacing.metrics()
    val wallpaper = Brush.linearGradient(listOf(Color(0xFF5B3A8C), Color(0xFF1E6F78), Color(0xFFD08A3C)))
    val background = Color(c.background).copy(alpha = settings.widgetOpacity.coerceIn(0, 100) / 100f)
    // Sizes of the spacing level, scaled down to the preview
    val gap = (m.gap * 0.7f).dp
    val buttonHeight = (m.button * 0.75f).toInt()
    val itemHeight = ((if (mode == WidgetListMode.Compact) m.compactItem else m.item) * 0.75f).toInt()
    @Composable
    fun box(modifier: Modifier = Modifier, content: @Composable () -> Unit) = WidgetBox(background, modifier, (m.padding * 0.8f).dp, gap, content)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(wallpaper).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Large control widget
        box {
            Text("Volcano Hybrid", color = Color(c.text), fontSize = 12.sp, style = MaterialTheme.typography.titleSmall)
            Text("182 °C  →  185 °C", color = Color(c.text), fontSize = 22.sp)
            // Without favorites the controls fill the widget (taller buttons)
            val controls = if (settings.widgetShowFavorites) buttonHeight else buttonHeight * 2
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                // − and + as a connected pair, like in the widget
                val temperature = c.button(WidgetFunction.Temperature, settings)
                Row(Modifier.weight(2f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    PreviewButton(VapoIcons.Remove, temperature, Modifier.weight(1f), controls, connectedShape(0, 2, 16.dp, 6.dp))
                    PreviewButton(VapoIcons.Add, temperature, Modifier.weight(1f), controls, connectedShape(1, 2, 16.dp, 6.dp))
                }
                PreviewButton(VapoIcons.LocalFireDepartmentFilled, c.button(WidgetFunction.Heater, settings, highlighted = true), Modifier.weight(1f), controls)
                PreviewButton(VapoIcons.Air, c.button(WidgetFunction.Pump, settings), Modifier.weight(1f), controls)
            }
            if (settings.widgetShowFavorites)
                PreviewFavorites(names.take(if (mode == WidgetListMode.Grid) 4 else 2), c.button(WidgetFunction.Favorite, settings), mode, itemHeight, gap)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Favorites widget
            box(Modifier.weight(1f)) {
                VIcon(VapoIcons.StarFilled, size = 14.dp, tint = FAVORITE_COLOR.visibleOn(Color(c.background)))
                PreviewFavorites(names.take(3), c.button(WidgetFunction.Favorite, settings), mode, itemHeight, gap)
            }
            // Small control widget
            box(Modifier.weight(1f)) {
                Text("Venty", color = Color(c.text), fontSize = 11.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("190 °C", color = Color(c.text), fontSize = 18.sp, modifier = Modifier.weight(1f))
                    PreviewButton(VapoIcons.LocalFireDepartmentFilled, c.button(WidgetFunction.Heater, settings), Modifier.width(44.dp), buttonHeight)
                }
            }
        }
    }
}

@Composable
private fun WidgetBox(
    background: Color,
    modifier: Modifier = Modifier,
    padding: androidx.compose.ui.unit.Dp = 10.dp,
    gap: androidx.compose.ui.unit.Dp = 6.dp,
    content: @Composable () -> Unit,
) {
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(background).padding(padding),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) { content() }
}

@Composable
private fun PreviewButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    colors: ButtonColors,
    modifier: Modifier = Modifier,
    height: Int = 32,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(50),
) {
    Box(
        modifier.height(height.dp).clip(shape).background(Color(colors.background)).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        VIcon(icon, size = 18.dp, tint = Color(colors.content))
    }
}

/** The favorites as the widget shows them: one column, two columns, or one column of small rows. */
@Composable
private fun PreviewFavorites(names: List<String>, colors: ButtonColors, mode: WidgetListMode, height: Int, gap: androidx.compose.ui.unit.Dp) {
    if (mode == WidgetListMode.Grid) {
        names.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                pair.forEach { PreviewFavorite(it, colors, height, Modifier.weight(1f)) }
                if (pair.size == 1)
                    Box(Modifier.weight(1f))
            }
        }
    } else {
        names.forEach { PreviewFavorite(it, colors, height, Modifier.fillMaxWidth()) }
    }
}

/** One favorite like in the widget: the name, and the play symbol on the right. */
@Composable
private fun PreviewFavorite(name: String, colors: ButtonColors, height: Int, modifier: Modifier = Modifier) {
    Row(
        modifier.height(height.dp).clip(RoundedCornerShape(50)).background(Color(colors.background)).padding(start = 10.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, color = Color(colors.content), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        VIcon(VapoIcons.PlayArrowFilled, size = 16.dp, tint = Color(colors.content))
    }
}
