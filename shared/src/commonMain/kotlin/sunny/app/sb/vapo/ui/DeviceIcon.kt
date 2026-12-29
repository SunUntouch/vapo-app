package sunny.app.sb.vapo.ui

import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.settings.BadgeIcon
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.ui.theme.parseHexColor
import sunny.app.sb.vapo.ui.theme.readableOn

/** Background colors to pick for a device badge (besides the theme's default). */
val BADGE_COLORS = listOf("#C2410C", "#B91C1C", "#7C3AED", "#2563EB", "#0F766E", "#15803D", "#A16207", "#475569")

/** The symbol a badge shows: an explicit choice, or for "auto" the symbol of the device type. */
fun BadgeIcon.resolve(model: DeviceModel): BadgeIcon = if (this != BadgeIcon.Auto) this else when (model) {
    DeviceModel.VolcanoHybrid -> BadgeIcon.Desktop
    DeviceModel.Venty -> BadgeIcon.Portable
    else -> BadgeIcon.Letters
}

/** Letters for the "letters" symbol: the initial of an own name, otherwise a short model sign. */
fun KnownDevice.badgeLetters(s: sunny.app.sb.vapo.i18n.Strings): String = when {
    !customName.isNullOrBlank() -> displayName(s).take(1).uppercase()
    model == DeviceModel.VolcanoHybrid -> "VH"
    model == DeviceModel.Venty -> "VY"
    else -> name.take(1).uppercase()
}

/**
 * The round badge of a device: its symbol and color (own choice or the theme's default).
 * Connected: the default badge is filled with the primary color, an own color gets a ring instead.
 */
@Composable
fun DeviceBadge(
    model: DeviceModel,
    icon: BadgeIcon,
    colorHex: String?,
    letters: String,
    connected: Boolean,
    size: Dp = 46.dp,
) {
    val colors = MaterialTheme.colorScheme
    val own = colorHex?.let { parseHexColor(it, Color.Unspecified) }?.takeIf { it.isSpecified }
    val background = own ?: if (connected) colors.primary else colors.primaryContainer
    val foreground = when {
        own != null -> readableOn(own)
        connected -> colors.onPrimary
        else -> colors.onPrimaryContainer
    }
    Box(
        Modifier.size(size).clip(CircleShape).background(background)
            .then(if (own != null && connected) Modifier.border(3.dp, colors.secondary, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        BadgeGlyph(icon.resolve(model), letters, foreground, background, size * 0.68f)
    }
}

/** A badge for a remembered device, with its stored symbol and color. */
@Composable
fun DeviceBadge(known: KnownDevice, connected: Boolean, size: Dp = 46.dp) =
    DeviceBadge(known.model, known.badgeIcon, known.badgeColor, known.badgeLetters(strings), connected, size)

/**
 * One badge symbol, drawn for this app (generic shapes, no manufacturer artwork) on a 24 × 24
 * grid. [hole] is the color of cut-outs (dial, light, leaf vein, crescent), the badge background.
 */
@Composable
fun BadgeGlyph(icon: BadgeIcon, letters: String, color: Color, hole: Color, size: Dp) {
    if (icon == BadgeIcon.Letters) {
        // The badge keeps its size whatever the font, so its letters do too: at 200 % they were cut off
        CappedFontScale(1f) {
            Text(letters, color = color, fontSize = (size.value * 0.55f).sp, style = MaterialTheme.typography.titleLarge, maxLines = 1, softWrap = false)
        }
        return
    }
    Canvas(Modifier.size(size)) { drawBadgeGlyph(icon, color, hole) }
}

/**
 * Draws a badge symbol into this DrawScope (also used offscreen, e.g. for the quick settings tile).
 * Cut-outs use [hole]; with [BlendMode.Clear] they become transparent instead (for icon masks).
 */
fun DrawScope.drawBadgeGlyph(icon: BadgeIcon, color: Color, hole: Color, holeBlend: BlendMode = BlendMode.SrcOver) {
    run {
        val pen = GlyphPen(this.size.width / 24f, color, hole, holeBlend)
        when (icon) {
            BadgeIcon.Desktop -> drawDesktopGlyph(pen)
            BadgeIcon.Portable -> drawPortableGlyph(pen)
            BadgeIcon.Flame -> drawFlameGlyph(pen)
            BadgeIcon.Leaf -> drawLeafGlyph(pen)
            BadgeIcon.Cloud -> drawCloudGlyph(pen)
            BadgeIcon.Star -> drawStarGlyph(pen)
            BadgeIcon.Moon -> drawMoonGlyph(pen)
            BadgeIcon.Hemp -> drawHempGlyph(pen)
            BadgeIcon.Peace -> drawPeaceGlyph(pen)
            BadgeIcon.Balloon -> drawBalloonGlyph(pen)
            BadgeIcon.Drop -> drawDropGlyph(pen)
            BadgeIcon.Sun -> drawSunGlyph(pen)
            BadgeIcon.Heart -> drawHeartGlyph(pen)
            BadgeIcon.Bolt -> drawBoltGlyph(pen)
            BadgeIcon.Mountain -> drawMountainGlyph(pen)
            BadgeIcon.Snowflake -> drawSnowflakeGlyph(pen)
            BadgeIcon.Music -> drawMusicGlyph(pen)
            BadgeIcon.Diamond -> drawDiamondGlyph(pen)
            BadgeIcon.Clover -> drawCloverGlyph(pen)
            else -> drawCircle(color, 8f * pen.u, pen.p(12f, 12f), style = Stroke(2f * pen.u))
        }
    }
}

/**
 * What every badge symbol draws with: [u] is one unit of the 24 × 24 grid in pixels, [color] the
 * symbol, [hole] the color of cut-outs drawn with [holeBlend] (see [drawBadgeGlyph]).
 */
private class GlyphPen(val u: Float, val color: Color, val hole: Color, val holeBlend: BlendMode) {
    /** The grid point ([x], [y]) in pixels. */
    fun p(x: Float, y: Float) = Offset(x * u, y * u)
}

/** The desktop badge symbol. */
private fun DrawScope.drawDesktopGlyph(pen: GlyphPen): Unit = with(pen) {
        // Base plate, a flat cone, the filling chamber on top and a dial
        drawRoundRect(color, p(3.5f, 18.6f), Size(17f * u, 3f * u), CornerRadius(1.5f * u))
        drawPath(Path().apply {
            moveTo(6.5f * u, 18.6f * u); lineTo(9.6f * u, 7.4f * u); lineTo(14.4f * u, 7.4f * u); lineTo(17.5f * u, 18.6f * u); close()
        }, color)
        drawRoundRect(color, p(9.2f, 2.6f), Size(5.6f * u, 3.8f * u), CornerRadius(1.2f * u))
        drawCircle(hole, radius = 1.9f * u, center = p(12f, 13.6f), blendMode = holeBlend)
}

/** The portable badge symbol. */
private fun DrawScope.drawPortableGlyph(pen: GlyphPen): Unit = with(pen) {
        // Mouthpiece, a small gap, the body and a status light
        drawRoundRect(color, p(10f, 2f), Size(4f * u, 4.2f * u), CornerRadius(1.6f * u))
        drawRoundRect(color, p(7.5f, 7f), Size(9f * u, 15f * u), CornerRadius(3.2f * u))
        drawCircle(hole, radius = 1.4f * u, center = p(12f, 16.5f), blendMode = holeBlend)
}

/** The flame badge symbol. */
private fun DrawScope.drawFlameGlyph(pen: GlyphPen): Unit = with(pen) {
    drawPath(Path().apply {
        moveTo(12f * u, 22f * u)
        cubicTo(8f * u, 22f * u, 5.5f * u, 19f * u, 5.8f * u, 15.6f * u)
        cubicTo(6.1f * u, 12.5f * u, 8.4f * u, 10.9f * u, 9f * u, 8.3f * u)
        cubicTo(10.6f * u, 9.9f * u, 10.9f * u, 11.8f * u, 10.6f * u, 13f * u)
        cubicTo(11.9f * u, 11.6f * u, 12.6f * u, 9.6f * u, 12.3f * u, 6.6f * u)
        cubicTo(15.8f * u, 8.6f * u, 18.4f * u, 12f * u, 18.4f * u, 15.8f * u)
        cubicTo(18.4f * u, 19.4f * u, 15.8f * u, 22f * u, 12f * u, 22f * u)
        close()
    }, color)
}

/** The leaf badge symbol. */
private fun DrawScope.drawLeafGlyph(pen: GlyphPen): Unit = with(pen) {
        drawPath(Path().apply {
            moveTo(4.5f * u, 19.5f * u)
            cubicTo(4.5f * u, 10f * u, 10.5f * u, 4f * u, 20f * u, 4f * u)
            cubicTo(20f * u, 13.5f * u, 14f * u, 19.5f * u, 4.5f * u, 19.5f * u)
            close()
        }, color)
        drawLine(hole, p(6f, 18f), p(15.5f, 8.5f), strokeWidth = 1.4f * u, cap = StrokeCap.Round, blendMode = holeBlend)
}

/** The cloud badge symbol. */
private fun DrawScope.drawCloudGlyph(pen: GlyphPen): Unit = with(pen) {
        drawCircle(color, 4.2f * u, p(8f, 14.5f))
        drawCircle(color, 5.2f * u, p(12.8f, 11.2f))
        drawCircle(color, 3.8f * u, p(17f, 14.8f))
        drawRoundRect(color, p(8f, 13f), Size(9f * u, 5.8f * u), CornerRadius(1f * u))
}

/** The star badge symbol. */
private fun DrawScope.drawStarGlyph(pen: GlyphPen): Unit = with(pen) {
    drawPath(Path().apply {
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) 9.5f else 4f
            val a = -PI / 2 + i * PI / 5
            val x = 12f + r * cos(a).toFloat()
            val y = 12.8f + r * sin(a).toFloat()
            if (i == 0) moveTo(x * u, y * u) else lineTo(x * u, y * u)
        }
        close()
    }, color)
}

/** The moon badge symbol. */
private fun DrawScope.drawMoonGlyph(pen: GlyphPen): Unit = with(pen) {
        // A disc with a second disc of the background color cut out: a crescent
        drawCircle(color, 8.5f * u, p(12f, 12f))
        drawCircle(hole, 7f * u, p(16f, 9f), blendMode = holeBlend)
}

/** The hemp badge symbol. */
private fun DrawScope.drawHempGlyph(pen: GlyphPen): Unit = with(pen) {
        // Seven long, serrated leaflets fanning out from the stem, the middle one longest
        val base = p(12f, 18f)
        listOf(0f to 15.5f, -27f to 14f, 27f to 14f, -56f to 11.5f, 56f to 11.5f, -88f to 7.5f, 88f to 7.5f).forEach { (angle, length) ->
            rotate(angle, base) {
                drawPath(Path().apply {
                    val l = length * u
                    // Lance shape: widest a little below the middle, with saw teeth on both sides
                    fun width(t: Float) = 1.75f * u * sin(PI * t.coerceIn(0f, 1f)).toFloat().let { if (t < 0.45f) it else it * (1.1f - t * 0.2f) }
                    val teeth = 5
                    moveTo(base.x, base.y)
                    for (i in 1..teeth) {
                        val t = i / teeth.toFloat()
                        lineTo(base.x - width(t - 0.1f) * 1.3f, base.y - l * (t - 0.1f))
                        lineTo(base.x - width(t) * 0.55f, base.y - l * t)
                    }
                    for (i in teeth downTo 1) {
                        val t = i / teeth.toFloat()
                        lineTo(base.x + width(t) * 0.55f, base.y - l * t)
                        lineTo(base.x + width(t - 0.1f) * 1.3f, base.y - l * (t - 0.1f))
                    }
                    close()
                }, color)
            }
        }
        drawLine(color, base, p(12f, 23f), strokeWidth = 1.4f * u, cap = StrokeCap.Round)
}

/** The peace badge symbol. */
private fun DrawScope.drawPeaceGlyph(pen: GlyphPen): Unit = with(pen) {
        // Ring, the vertical line and the two lines down to the lower ring
        val stroke = 2f * u
        drawCircle(color, 9f * u, p(12f, 12f), style = Stroke(stroke))
        drawLine(color, p(12f, 3f), p(12f, 21f), strokeWidth = stroke)
        drawLine(color, p(12f, 12f), p(12f - 6.36f, 12f + 6.36f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, p(12f, 12f), p(12f + 6.36f, 12f + 6.36f), strokeWidth = stroke, cap = StrokeCap.Round)
}

/** The balloon badge symbol. */
private fun DrawScope.drawBalloonGlyph(pen: GlyphPen): Unit = with(pen) {
        drawOval(color, p(5.5f, 2f), Size(13f * u, 14.5f * u))
        drawPath(Path().apply { moveTo(10.8f * u, 16f * u); lineTo(13.2f * u, 16f * u); lineTo(12f * u, 18f * u); close() }, color)
        drawLine(color, p(12f, 18f), p(12f, 22.5f), strokeWidth = 1.1f * u, cap = StrokeCap.Round)
}

/** The drop badge symbol. */
private fun DrawScope.drawDropGlyph(pen: GlyphPen): Unit = with(pen) {
    drawPath(Path().apply {
        moveTo(12f * u, 2.5f * u)
        cubicTo(12f * u, 2.5f * u, 5f * u, 11f * u, 5f * u, 15f * u)
        cubicTo(5f * u, 19f * u, 8.2f * u, 22f * u, 12f * u, 22f * u)
        cubicTo(15.8f * u, 22f * u, 19f * u, 19f * u, 19f * u, 15f * u)
        cubicTo(19f * u, 11f * u, 12f * u, 2.5f * u, 12f * u, 2.5f * u)
        close()
    }, color)
}

/** The sun badge symbol. */
private fun DrawScope.drawSunGlyph(pen: GlyphPen): Unit = with(pen) {
        drawCircle(color, 4.6f * u, p(12f, 12f))
        for (i in 0 until 8) {
            val a = i * PI / 4
            drawLine(
                color,
                p(12f + 7f * cos(a).toFloat(), 12f + 7f * sin(a).toFloat()),
                p(12f + 10f * cos(a).toFloat(), 12f + 10f * sin(a).toFloat()),
                strokeWidth = 1.8f * u,
                cap = StrokeCap.Round,
            )
        }
}

/** The heart badge symbol. */
private fun DrawScope.drawHeartGlyph(pen: GlyphPen): Unit = with(pen) {
    drawPath(Path().apply {
        moveTo(12f * u, 21f * u)
        cubicTo(5f * u, 15.5f * u, 2.5f * u, 12f * u, 2.5f * u, 8.5f * u)
        cubicTo(2.5f * u, 5.5f * u, 4.8f * u, 3.5f * u, 7.4f * u, 3.5f * u)
        cubicTo(9.4f * u, 3.5f * u, 11f * u, 4.7f * u, 12f * u, 6.4f * u)
        cubicTo(13f * u, 4.7f * u, 14.6f * u, 3.5f * u, 16.6f * u, 3.5f * u)
        cubicTo(19.2f * u, 3.5f * u, 21.5f * u, 5.5f * u, 21.5f * u, 8.5f * u)
        cubicTo(21.5f * u, 12f * u, 19f * u, 15.5f * u, 12f * u, 21f * u)
        close()
    }, color)
}

/** The bolt badge symbol. */
private fun DrawScope.drawBoltGlyph(pen: GlyphPen): Unit = with(pen) {
    drawPath(Path().apply {
        moveTo(13.5f * u, 2f * u); lineTo(5f * u, 13.5f * u); lineTo(11f * u, 13.5f * u)
        lineTo(9.5f * u, 22f * u); lineTo(19f * u, 9.5f * u); lineTo(13f * u, 9.5f * u); close()
    }, color)
}

/** The mountain badge symbol. */
private fun DrawScope.drawMountainGlyph(pen: GlyphPen): Unit = with(pen) {
        drawPath(Path().apply { moveTo(2f * u, 20f * u); lineTo(9.5f * u, 6f * u); lineTo(17f * u, 20f * u); close() }, color)
        drawPath(Path().apply { moveTo(11f * u, 20f * u); lineTo(16f * u, 11f * u); lineTo(22f * u, 20f * u); close() }, color)
        // Snow cap
        drawPath(Path().apply { moveTo(7.4f * u, 10f * u); lineTo(9.5f * u, 6f * u); lineTo(11.6f * u, 10f * u); close() }, hole, blendMode = holeBlend)
}

/** The snowflake badge symbol. */
private fun DrawScope.drawSnowflakeGlyph(pen: GlyphPen): Unit = with(pen) {
        // Three crossing lines with small branches at both ends
        for (i in 0 until 3) {
            rotate(i * 60f, p(12f, 12f)) {
                drawLine(color, p(12f, 2.5f), p(12f, 21.5f), strokeWidth = 1.8f * u, cap = StrokeCap.Round)
                listOf(5.5f, 18.5f).forEach { y ->
                    val dir = if (y < 12f) 1f else -1f
                    drawLine(color, p(12f, y), p(9.6f, y - 2.3f * dir), strokeWidth = 1.5f * u, cap = StrokeCap.Round)
                    drawLine(color, p(12f, y), p(14.4f, y - 2.3f * dir), strokeWidth = 1.5f * u, cap = StrokeCap.Round)
                }
            }
        }
}

/** The music badge symbol. */
private fun DrawScope.drawMusicGlyph(pen: GlyphPen): Unit = with(pen) {
        // Two eighth notes joined by a beam
        drawOval(color, p(4f, 15.5f), Size(6f * u, 4.6f * u))
        drawOval(color, p(13f, 13.5f), Size(6f * u, 4.6f * u))
        drawLine(color, p(9.4f, 17.5f), p(9.4f, 5f), strokeWidth = 1.8f * u)
        drawLine(color, p(18.4f, 15.5f), p(18.4f, 3f), strokeWidth = 1.8f * u)
        drawPath(Path().apply { moveTo(8.5f * u, 4.2f * u); lineTo(19.3f * u, 2.2f * u); lineTo(19.3f * u, 5f * u); lineTo(8.5f * u, 7f * u); close() }, color)
}

/** The diamond badge symbol. */
private fun DrawScope.drawDiamondGlyph(pen: GlyphPen): Unit = with(pen) {
        drawPath(Path().apply {
            moveTo(7f * u, 4f * u); lineTo(17f * u, 4f * u); lineTo(21.5f * u, 9.5f * u); lineTo(12f * u, 21.5f * u); lineTo(2.5f * u, 9.5f * u); close()
        }, color)
        // Facets as cut-out lines
        drawLine(hole, p(2.5f, 9.5f), p(21.5f, 9.5f), strokeWidth = 1f * u, blendMode = holeBlend)
        drawLine(hole, p(9f, 9.5f), p(12f, 21f), strokeWidth = 0.8f * u, blendMode = holeBlend)
        drawLine(hole, p(15f, 9.5f), p(12f, 21f), strokeWidth = 0.8f * u, blendMode = holeBlend)
}

/** The clover badge symbol. */
private fun DrawScope.drawCloverGlyph(pen: GlyphPen): Unit = with(pen) {
        // Four heart-shaped leaves (two discs each) around the middle, and a stem
        listOf(0f, 90f, 180f, 270f).forEach { angle ->
            rotate(angle, p(12f, 11f)) {
                drawCircle(color, 2.9f * u, p(10.2f, 6.4f))
                drawCircle(color, 2.9f * u, p(13.8f, 6.4f))
                drawPath(Path().apply { moveTo(7.6f * u, 7.4f * u); lineTo(16.4f * u, 7.4f * u); lineTo(12f * u, 11.5f * u); close() }, color)
            }
        }
        drawLine(color, p(12f, 12f), p(15f, 22f), strokeWidth = 1.5f * u, cap = StrokeCap.Round)
}
