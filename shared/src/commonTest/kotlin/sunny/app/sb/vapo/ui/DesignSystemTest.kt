package sunny.app.sb.vapo.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.settings.DESIGN_VERSION
import sunny.app.sb.vapo.settings.ThemeSettings
import sunny.app.sb.vapo.settings.migrateDesign
import sunny.app.sb.vapo.ui.theme.SELECTION_SATURATION_DARK
import sunny.app.sb.vapo.ui.theme.SELECTION_SATURATION_LIGHT
import sunny.app.sb.vapo.ui.theme.VapoShapes
import sunny.app.sb.vapo.ui.theme.buildColorScheme
import sunny.app.sb.vapo.ui.theme.buildStatusColors
import sunny.app.sb.vapo.ui.theme.cappedSp
import sunny.app.sb.vapo.ui.theme.harmonize
import sunny.app.sb.vapo.ui.theme.parseHexColor
import sunny.app.sb.vapo.ui.theme.toHex
import sunny.app.sb.vapo.ui.theme.toHsl

/** Tokens and building blocks of the design system. */
class DesignSystemTest {

    private fun hueDistance(a: Color, b: Color): Float = abs(((b.toHsl().h - a.toHsl().h + 540f) % 360f) - 180f)

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05
        val lb = b.luminance() + 0.05
        return max(la, lb).toDouble() / min(la, lb)
    }

    @Test
    fun harmonizeTurnsAtMostFifteenDegreesTowardsThePalette() {
        val green = parseHexColor("#2E6B30")
        for (target in listOf("#E0632B", "#1E88E5", "#7E57C2", "#D81B60").map { parseHexColor(it) }) {
            val turned = harmonize(green, target)
            assertTrue(hueDistance(green, turned) <= 15.5f, turned.toHex())
            assertTrue(hueDistance(turned, target) < hueDistance(green, target), "closer to the palette")
        }
        // Same hue, or no hue at all: nothing to do
        assertEquals(green.toHex(), harmonize(green, green).toHex())
        assertEquals(green.toHex(), harmonize(green, Color.Gray).toHex())
        assertEquals("#FFFFFF", harmonize(Color.White, green).toHex())
    }

    @Test
    fun statusTextsStayReadableInEveryPalette() {
        for (seed in listOf("#E0632B", "#1E88E5", "#2E7D32", "#7E57C2", "#FFFF00")) {
            for (dark in listOf(false, true)) for (highContrast in listOf(false, true)) {
                val s = buildStatusColors(parseHexColor(seed), dark, highContrast)
                for (role in listOf(s.heat, s.ready, s.air, s.warn)) {
                    val label = "$seed dark=$dark hc=$highContrast ${role.color.toHex()}"
                    assertTrue(contrast(role.color, role.onColor) >= 4.5, "color $label")
                    assertTrue(contrast(role.container, role.onContainer) >= 4.5, "container $label")
                }
            }
        }
    }

    @Test
    fun selectionColorIsMuted() {
        // A strongly saturated second color must not become a loud selection
        val theme = ThemeSettings(secondary = "#00FF00")
        assertTrue(buildColorScheme(theme, dark = true).secondaryContainer.toHsl().s <= SELECTION_SATURATION_DARK + 0.02f)
        assertTrue(buildColorScheme(theme, dark = false).secondaryContainer.toHsl().s <= SELECTION_SATURATION_LIGHT + 0.02f)
    }

    @Test
    fun oldEmberLosesItsGreenOnce() {
        val old = AppSettings(theme = ThemeSettings(primary = "#E0632B", secondary = "#4E8A5A", tertiary = "#3A7BD5"))
        val migrated = old.migrateDesign()
        assertEquals("#8C7361", migrated.theme.secondary)
        assertEquals(DESIGN_VERSION, migrated.designVersion)
        // Chosen again afterwards: the user's choice stays
        val chosenAgain = migrated.copy(theme = old.theme)
        assertEquals("#4E8A5A", chosenAgain.migrateDesign().theme.secondary)
    }

    @Test
    fun ownPalettesAreNotMigrated() {
        val own = AppSettings(theme = ThemeSettings(primary = "#1E88E5", secondary = "#4E8A5A", tertiary = "#3A7BD5"))
        assertEquals(own.theme, own.migrateDesign().theme)
    }

    @Test
    fun groupCornersFollowTheCornerSetting() {
        assertEquals(20.dp, VapoShapes(16).groupOuter)
        assertEquals(40.dp, VapoShapes(32).groupOuter)
        assertEquals(6.dp, VapoShapes(32).groupInner)
        assertEquals(0.dp, VapoShapes(0).groupOuter)
        assertEquals(0.dp, VapoShapes(0).groupInner)
    }

    @Test
    fun bigNumberStopsGrowing() {
        assertEquals(56f, cappedSp(56f, 76f, 1f).value)
        // 38 sp at a font scale of 2 is as large as 76 sp
        assertEquals(38f, cappedSp(56f, 76f, 2f).value)
    }

    @Test
    fun dialLooksFollowTheDeviceState() {
        assertEquals(DialLook(DialRole.Off, wave = false, glow = false, pulse = false), dialLook(false, false, false))
        assertEquals(DialLook(DialRole.Heat, wave = true, glow = true, pulse = false), dialLook(true, false, false))
        // Ready stays orange: smooth ring, pulsing glow
        assertEquals(DialLook(DialRole.Heat, wave = false, glow = true, pulse = true), dialLook(true, false, true))
        assertEquals(DialLook(DialRole.Air, wave = true, glow = false, pulse = false), dialLook(false, true, false))
        assertEquals(DialLook(DialRole.Mix, wave = true, glow = true, pulse = false), dialLook(true, true, true))
        assertEquals(StatusTone.Ready, dialLook(true, false, true).tone(ready = true))
        assertEquals(StatusTone.Mix, dialLook(true, true, true).tone(ready = true))
    }

    @Test
    fun toggleIsPendingUntilTheDeviceConfirms() {
        val heater = LiveState(false)
        heater.set(true)
        assertTrue(heater.value && heater.isPending)
        assertTrue(heater.claim(true))
        heater.report(true)
        assertFalse(heater.isPending)
        assertTrue(heater.reported)
    }

    /** Off again before the device answered the "on": the "off" must still be sent. */
    @Test
    fun takingBackAToggleIsSent() {
        val heater = LiveState(false)
        heater.set(true)
        assertTrue(heater.claim(true))
        heater.set(false)
        assertTrue(heater.claim(false))
    }

    @Test
    fun unconfirmedValueExpires() {
        val heater = LiveState(false)
        heater.set(true)
        heater.claim(true)
        heater.expire(true)
        assertFalse(heater.value)
        assertFalse(heater.isPending)
        // Nothing in flight any more: switching on is sent again
        heater.set(true)
        assertTrue(heater.claim(true))
    }

    @Test
    fun sortKeyFlipsOnSecondTap() {
        val start = SortChoice("name", descending = false)
        assertEquals(SortChoice("name", true), start.tapped("name"))
        assertEquals(SortChoice("recent", true), start.tapped("recent") { it == "recent" })
    }

    @Test
    fun theGlowIsVividAndBrighterWhenHotter() {
        val pale = Color(0xFFFFB59B)
        val light = glowColor(pale)
        assertEquals(pale.toHsl().h, light.toHsl().h, 1f)
        assertTrue(light.toHsl().l < pale.toHsl().l)
        assertTrue(glowStrength(0.9f) > glowStrength(0.1f))
        assertTrue(glowStrength(5f) <= 1f)
    }
}
