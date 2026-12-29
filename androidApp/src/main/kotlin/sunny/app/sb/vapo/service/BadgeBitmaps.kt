package sunny.app.sb.vapo.service

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.settings.BadgeIcon
import sunny.app.sb.vapo.settings.KnownDevice
import sunny.app.sb.vapo.ui.drawBadgeGlyph
import sunny.app.sb.vapo.ui.resolve

/**
 * The device's badge symbol as a bitmap, for places outside Compose: the quick settings tile, the
 * status bar icon of the control notification and the picture of the HyperOS island.
 */
internal object BadgeBitmaps {

    /** Rendered bitmaps per symbol, color and size (they only change when the user picks another symbol). */
    private val cache = mutableMapOf<Triple<BadgeIcon, Int, Int>, Bitmap>()

    /**
     * The symbol shown for [known] (the one chosen in the app, else the one of the device type
     * [model]). Letters cannot be drawn as a single-color icon, so they fall back to the symbol of
     * the device type; null when there is none (unknown device type).
     */
    fun glyphOf(known: KnownDevice?, model: DeviceModel?): BadgeIcon? {
        val type = model ?: known?.model ?: return null
        val chosen = (known?.badgeIcon ?: BadgeIcon.Auto).resolve(type)
        val glyph = if (chosen == BadgeIcon.Letters) BadgeIcon.Auto.resolve(type) else chosen
        return glyph.takeIf { it != BadgeIcon.Letters }
    }

    /**
     * [glyph] drawn in [color] with transparent cut-outs on a transparent square of [size] pixels.
     * White suits places that Android tints itself (tile, status bar).
     */
    @Synchronized
    fun bitmap(glyph: BadgeIcon, color: Int = android.graphics.Color.WHITE, size: Int = DEFAULT_SIZE): Bitmap =
        cache.getOrPut(Triple(glyph, color, size)) {
            val image = ImageBitmap(size, size)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(size.toFloat(), size.toFloat())) {
                drawBadgeGlyph(glyph, Color(color), Color.Black, BlendMode.Clear)
            }
            image.asAndroidBitmap()
        }

    private const val DEFAULT_SIZE = 96
}
