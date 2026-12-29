package sunny.app.sb.vapo.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import sunny.app.sb.vapo.settings.COLOR_PRESETS
import sunny.app.sb.vapo.settings.SettingsRepository
import sunny.app.sb.vapo.settings.ThemeMode
import sunny.app.sb.vapo.settings.ThemeSettings
import sunny.app.sb.vapo.ui.theme.Hsl
import sunny.app.sb.vapo.ui.theme.parseHexColor
import sunny.app.sb.vapo.ui.theme.toColor
import sunny.app.sb.vapo.ui.theme.toHex
import sunny.app.sb.vapo.ui.theme.toHsl

/**
 * Customization of the look: mode, color palettes, own colors
 * (hue/saturation per role), corner radius and font size. Every change applies immediately (live
 * preview = the app itself) and is saved automatically. How the app behaves (quick temperatures,
 * notifications, …) lives on the app settings page ([AppSettingsScreen]).
 */
@Composable
fun DesignScreen(repo: SettingsRepository, dynamicAvailable: Boolean, onBack: () -> Unit) {
    val s = strings
    val settings by repo.settings.collectAsState()
    val t = settings.theme
    fun theme(block: (ThemeSettings) -> ThemeSettings) = repo.updateTheme(block)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        VapoTopBar(s.design, Modifier.bleed(16.dp), onBack = onBack)

        SectionCard(s.appearance) {
            ChoiceGroup(
                listOf(ThemeMode.System to s.modeSystem, ThemeMode.Light to s.modeLight, ThemeMode.Dark to s.modeDark),
                t.mode,
                { m -> theme { it.copy(mode = m) } },
            )
            SwitchRow(s.pureBlack, t.pureBlack, { v -> theme { it.copy(pureBlack = v) } }, s.pureBlackHint)
            val systemColors = t.dynamicColor && dynamicAvailable
            SwitchRow(
                s.highContrast,
                t.highContrast && !systemColors,
                { v -> theme { it.copy(highContrast = v) } },
                s.highContrastFixed.takeIf { systemColors },
                enabled = !systemColors,
            )
            if (!LocalOnPc.current) SwitchRow(
                "Material You",
                systemColors,
                { v -> theme { it.copy(dynamicColor = v) } },
                if (dynamicAvailable) s.materialYouHint else s.notAvailable,
                enabled = dynamicAvailable,
            )
            // An app setting, not part of the theme: "reset design" leaves it alone
            SwitchRow(s.steamOnControl, settings.steamOnControl, { v -> repo.update { it.copy(steamOnControl = v) } }, s.steamOnControlHint)
            // Steam over the app while the remote control is open (moved here from the old app menu, #38)
            SwitchRow(s.steamAnimation, settings.steamAnimation, { v -> repo.update { it.copy(steamAnimation = v) } }, s.steamAnimationHint)
            if (settings.steamOnControl || settings.steamAnimation)
                SteamStrength(settings.steamStrength) { v -> repo.update { it.copy(steamStrength = v) } }
        }

        SectionCard(s.palettes) {
            // All palettes at a glance, wrapped into rows
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                COLOR_PRESETS.forEach { p ->
                    val selected = t.primary == p.primary && t.secondary == p.secondary && t.tertiary == p.tertiary
                    Column(
                        Modifier.heightIn(min = MIN_TOUCH_TARGET).selectable(selected, role = Role.RadioButton) {
                            theme { it.copy(primary = p.primary, secondary = p.secondary, tertiary = p.tertiary, dynamicColor = false) }
                        },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(
                            Modifier.border(
                                width = if (selected) 2.dp else 0.dp,
                                color = if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                                shape = MaterialTheme.shapes.small,
                            ).padding(6.dp),
                        ) {
                            listOf(p.primary, p.secondary, p.tertiary).forEach { Swatch(parseHexColor(it), 18) }
                        }
                        Text(s.presetName(p.id), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        SectionCard(s.ownColors) {
            ColorEditor(s.roleAccent, t.primary) { hex -> theme { it.copy(primary = hex, dynamicColor = false) } }
            ColorEditor(s.roleSelection, t.secondary) { hex -> theme { it.copy(secondary = hex, dynamicColor = false) } }
            ColorEditor(s.roleExtra, t.tertiary) { hex -> theme { it.copy(tertiary = hex, dynamicColor = false) } }
        }

        SectionCard(s.shapeAndFont) {
            Text(s.corners(t.cornerRadius))
            StepSlider(
                value = t.cornerRadius.toFloat(),
                onValueChange = { v -> theme { it.copy(cornerRadius = v.roundToInt()) } },
                valueRange = 0f..32f,
                step = 1f,
                modifier = Modifier.sliderText(s.corners(t.cornerRadius)),
            )
            Text(s.fontSize((t.fontScale * 100).roundToInt()))
            StepSlider(
                value = t.fontScale,
                onValueChange = { v -> theme { it.copy(fontScale = (v * 20).roundToInt() / 20f) } },
                valueRange = 0.8f..1.4f,
                step = 0.05f,
                modifier = Modifier.sliderText(s.fontSize((t.fontScale * 100).roundToInt())),
            )
        }

        SectionCard(s.preview) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {}) { Text(s.previewHeat) }
                FilledTonalButton(onClick = {}) { Text(s.previewTonal) }
                OutlinedButton(onClick = {}) { Text(s.previewOutlined) }
            }
            // The device states keep their colors in every palette
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusSentence("${s.temp(185.0, LocalTempUnit.current)} · ${s.previewReady}", StatusTone.Ready)
                StatusSentence(s.previewPump, StatusTone.Air)
            }
        }

        OutlinedButton(onClick = { repo.update { it.copy(theme = ThemeSettings()) } }) { Text(s.resetDesign) }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Swatch(color: Color, sizeDp: Int) {
    Box(Modifier.size(sizeDp.dp).background(color, CircleShape))
}

/**
 * Color choice via hue and saturation sliders (the theme derives the lightness itself, so every
 * color stays readable) plus a hex field for exact values.
 */
@Composable
private fun ColorEditor(label: String, hex: String, onChange: (String) -> Unit) {
    val s = strings
    val color = parseHexColor(hex)
    // Grey, black and white have no hue: read back from the color, the slider would jump to red and bringing the
    // saturation back up would make everything red. So the sliders keep what was set as long as the color is theirs.
    var set by remember { mutableStateOf<Hsl?>(null) }
    val hsl = set?.takeIf { it.toColor().toHex() == hex } ?: color.toHsl()
    fun choose(h: Float, saturation: Float) {
        val chosen = Hsl(h, saturation, 0.5f)
        set = chosen
        onChange(chosen.toColor().toHex())
    }
    var hexInput by remember(hex) { mutableStateOf(hex) }

    Column(Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Swatch(color, 28)
            Text(label, Modifier.weight(1f).padding(start = 12.dp))
            OutlinedTextField(
                value = hexInput,
                onValueChange = {
                    hexInput = it
                    if (Regex("^#?[0-9a-fA-F]{6}$").matches(it)) onChange(parseHexColor(it).toHex())
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(0.45f),
            )
        }
        Text(s.hue, style = MaterialTheme.typography.labelSmall)
        HueSlider(hsl.h, label) { choose(it, hsl.s.coerceAtLeast(0.3f)) }
        Text(s.saturation, style = MaterialTheme.typography.labelSmall)
        Slider(
            value = hsl.s,
            onValueChange = { choose(hsl.h, it) },
            valueRange = 0f..1f,
            modifier = Modifier.sliderText("${(hsl.s * 100).roundToInt()} %", "$label: ${s.saturation}"),
        )
    }
}

/** Hues the track of [HueSlider] runs through: red, yellow, green, cyan, blue, magenta, red. */
private val HUE_TRACK: List<Color> = (0..6).map { Hsl(it * 60f % 360f, 0.85f, 0.5f).toColor() }

/**
 * The hue slider with the rainbow as its track (concept #14, finding C8), so the position already
 * shows the color it leads to. The slider's own track is made transparent and the gradient is drawn
 * behind it, as a rounded band of the track's height. [label] = whose color it is, for screen readers.
 */
@Composable
private fun HueSlider(hue: Float, label: String, onChange: (Float) -> Unit) {
    val name = "$label: ${strings.hue}"
    Slider(
        value = hue,
        onValueChange = onChange,
        valueRange = 0f..359f,
        colors = androidx.compose.material3.SliderDefaults.colors(
            activeTrackColor = Color.Transparent,
            inactiveTrackColor = Color.Transparent,
            activeTickColor = Color.Transparent,
            inactiveTickColor = Color.Transparent,
        ),
        modifier = Modifier.sliderText("${hue.roundToInt()}°", name).drawBehind {
            val band = HUE_TRACK_HEIGHT.toPx()
            drawRoundRect(
                brush = Brush.horizontalGradient(HUE_TRACK),
                topLeft = Offset(0f, (size.height - band) / 2),
                size = Size(size.width, band),
                cornerRadius = CornerRadius(band / 2),
            )
        },
    )
}

/** Height of the rainbow band, as tall as the Material 3 slider track. */
private val HUE_TRACK_HEIGHT = 16.dp

/**
 * "Steam strength" slider with a small live preview: a strip of the page with steam at the chosen
 * strength, so the effect shows in the current mode (light or dark) while dragging. Steps of
 * [STEAM_STRENGTH_STEP] are snapped by hand (no tick dots on the track).
 */
@Composable
private fun SteamStrength(percent: Int, onChange: (Int) -> Unit) {
    val s = strings
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(s.steamStrengthValue(percent), style = MaterialTheme.typography.bodyLarge)
        Text(s.steamStrengthHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        StepSlider(
            value = percent.toFloat(),
            onValueChange = { v ->
                val snapped = (v / STEAM_STRENGTH_STEP).roundToInt() * STEAM_STRENGTH_STEP
                if (snapped != percent)
                    onChange(snapped.coerceIn(STEAM_STRENGTH_MIN, STEAM_STRENGTH_MAX))
            },
            valueRange = STEAM_STRENGTH_MIN.toFloat()..STEAM_STRENGTH_MAX.toFloat(),
            step = STEAM_STRENGTH_STEP.toFloat(),
            modifier = Modifier.sliderText(s.steamStrengthValue(percent)),
        )
        // Preview on the page color (the steam is drawn behind the page content in the app as well)
        Box(
            Modifier.fillMaxWidth().height(96.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surface)
                .steam(true, strengthPercent = percent),
        )
    }
}
