package sunny.app.sb.vapo.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import sunny.app.sb.vapo.i18n.TempUnit
import sunny.app.sb.vapo.settings.WidgetListMode
import sunny.app.sb.vapo.settings.WidgetSpacing
import sunny.app.sb.vapo.util.UNIT_SPACE

/** Layout choice and text lengths of the control widget by its real size (inbox/vapo-app#90). */
class WidgetSizingTest {

    private val normal = WidgetSpacing.Normal.metrics()

    /** Real view sizes measured on a Xiaomi with Microsoft Launcher, plus the smallest allowed one. */
    private val realSizes = listOf(371f to 156f, 371f to 99f, 226f to 41f, 110f to 40f)

    /** The layout the host shows in a view of [w] × [h] dp when the launcher [reported] these sizes. */
    private fun shown(sizing: ControlWidgetSizing, reported: List<WidgetSize>, w: Float, h: Float) =
        hostPick(sizing.entries(reported), w, h)

    @Test
    fun microsoftLauncherSizesGetAFittingLayout() {
        // The launcher reports more height than it gives
        val sizing = ControlWidgetSizing(normal, fontScale = 1f, favorites = 0)
        val reported = listOf(WidgetSize(371f, 170f), WidgetSize(371f, 110f), WidgetSize(226f, 60f))
        assertEquals(ControlLayout.Large, shown(sizing, reported, 371f, 156f).layout)
        assertEquals(ControlLayout.Small, shown(sizing, reported, 371f, 99f).layout)
        assertEquals(ControlLayout.Row, shown(sizing, reported, 226f, 41f).layout)
        assertEquals(ControlLayout.Row, shown(sizing, reported, 110f, 40f).layout)
    }

    @Test
    fun minimumHeightsComeFromTheParts() {
        val sizing = ControlWidgetSizing(normal, fontScale = 1f, favorites = 3)
        // 2 × 4 padding + 32 button
        assertEquals(40, sizing.rowHeight)
        // 2 × 12 padding + 22 lock + 46 button
        assertEquals(92, sizing.smallHeight)
        // 2 × 12 padding + 26 lock + 34 temperatures + 6 gap + 44 controls
        assertEquals(134, sizing.largeHeight)
        // + 6 gap + 22 "+N more"
        assertEquals(162, sizing.minHeight(ControlLayout.LargeFavorites))
        // One row of 40 and the "+N more" line, then all three rows without it
        assertEquals(140 + 40 + 22, sizing.favoritesHeight(1))
        assertEquals(140 + 3 * 46 - 6, sizing.favoritesHeight(3))
        // Larger fonts make the text lines taller
        assertTrue(ControlWidgetSizing(normal, 2f, 0).smallHeight > sizing.smallHeight)
    }

    @Test
    fun aRowFitsTheSmallestHeightAtNormalFontSizes() {
        WidgetSpacing.entries.forEach { spacing ->
            listOf(1f, 1.3f).forEach { scale ->
                assertTrue(ControlWidgetSizing(spacing.metrics(), scale, 0).rowHeight <= 40, "$spacing $scale")
            }
        }
    }

    @Test
    fun theShownLayoutNeverNeedsMoreThanTheRealHeight() {
        val reportedSets = listOf(
            emptyList(),
            // As reported, a bit more, much more (Microsoft Launcher), portrait and landscape
            realSizes.map { (w, h) -> WidgetSize(w, h) },
            realSizes.map { (w, h) -> WidgetSize(w + 4f, h + 11f) },
            listOf(WidgetSize(400f, 250f)),
            listOf(WidgetSize(371f, 170f), WidgetSize(620f, 110f)),
        )
        val sizings = WidgetSpacing.entries.flatMap { spacing ->
            listOf(1f, 1.3f, 2f).flatMap { scale ->
                listOf(0, 1, 12).flatMap { favorites ->
                    WidgetListMode.entries.map { mode -> "$spacing font $scale favorites $favorites $mode" to ControlWidgetSizing(spacing.metrics(), scale, favorites, mode) }
                }
            }
        }
        for ((name, sizing) in sizings) {
            for (reported in reportedSets) {
                val entries = sizing.entries(reported)
                assertTrue(entries.size <= ControlWidgetParts.MAX_SIZES)
                for ((w, h) in realSizes)
                    checkPick(sizing, entries, w, h, "$name reported $reported view $w × $h")
            }
        }
    }

    /** The host shows the largest layout that fits [w] × [h], or the one-line layout when none fits. */
    private fun checkPick(sizing: ControlWidgetSizing, entries: List<SizedLayout>, w: Float, h: Float, case: String) {
        val pick = hostPick(entries, w, h)
        if (sizing.minHeight(pick.layout) > h) {
            // Only when no layout fits: then the smallest one
            assertEquals(ControlLayout.Row, pick.layout, case)
            assertTrue(sizing.rowHeight > h, case)
        } else {
            assertEquals(sizing.layoutFor(w, h), pick.layout, case)
        }
    }

    @Test
    fun theFavoritesFollowTheRealHeight() {
        val sizing = ControlWidgetSizing(normal, fontScale = 1f, favorites = 3)
        // Reported much too high: the stages still give the rows that fit the real height
        val reported = listOf(WidgetSize(371f, 400f))
        assertEquals(ControlLayout.Large, shown(sizing, reported, 371f, 156f).layout)
        assertEquals(sizing.favoritesHeight(0) + ControlWidgetParts.HOST_ROUNDING, shown(sizing, reported, 371f, 170f).height)
        assertEquals(sizing.favoritesHeight(1) + ControlWidgetParts.HOST_ROUNDING, shown(sizing, reported, 371f, 210f).height)
        assertEquals(sizing.favoritesHeight(3) + ControlWidgetParts.HOST_ROUNDING, shown(sizing, reported, 371f, 300f).height)
    }

    @Test
    fun stagesStayWhenTheLimitIsReached() {
        val sizing = ControlWidgetSizing(normal, fontScale = 1f, favorites = 40)
        val reported = (0 until 16).map { WidgetSize(200f + it * 20f, 100f + it * 30f) }
        val entries = sizing.entries(reported)
        assertEquals(ControlWidgetParts.MAX_SIZES, entries.size)
        listOf(ControlWidgetParts.MIN_WIDTH, ControlWidgetParts.LARGE_MIN_WIDTH).forEach { w ->
            assertTrue(entries.any { it.width == w && it.layout == ControlLayout.Row })
            assertTrue(entries.any { it.width == w && it.layout == ControlLayout.Small })
        }
        assertTrue(entries.any { it.width == ControlWidgetParts.LARGE_MIN_WIDTH && it.layout == ControlLayout.LargeFavorites })
        // The fallback when nothing fits is the one-line layout
        assertEquals(ControlLayout.Row, hostPick(entries, 50f, 20f).layout)
    }

    @Test
    fun hostPicksTheClosestFittingOrTheSmallest() {
        val entries = listOf(
            SizedLayout(110f, 40f, ControlLayout.Row),
            SizedLayout(371f, 92f, ControlLayout.Small),
            SizedLayout(371f, 134f, ControlLayout.Large),
        )
        assertEquals(ControlLayout.Small, hostPick(entries, 371f, 99f).layout)
        assertEquals(ControlLayout.Large, hostPick(entries, 371f, 134f).layout)
        assertEquals(ControlLayout.Row, hostPick(entries, 100f, 30f).layout)
    }

    @Test
    fun temperatureTextsInThreeLengths() {
        val sp = UNIT_SPACE
        val c = temperatureTexts(En, 182.0, 185.0, TempUnit.Celsius)
        assertEquals("182$sp°C  →  185$sp°C", c.full)
        assertEquals("182 → 185$sp°C", c.short)
        assertEquals("182$sp°C", c.current)
        val f = temperatureTexts(En, 180.0, 185.0, TempUnit.Fahrenheit)
        assertEquals("356 → 365$sp°F", f.short)
        assertEquals("356$sp°F", f.current)
        val unknown = temperatureTexts(En, null, null, TempUnit.Celsius)
        assertEquals("– → –$sp°C", unknown.short)
        assertEquals("–$sp°C", unknown.current)
        assertEquals("182,5 → 185$sp°C", temperatureTexts(De, 182.5, 185.0, TempUnit.Celsius).short)
    }

    @Test
    fun narrowWidgetsShortenTheTemperatures() {
        val texts = temperatureTexts(En, 182.0, 185.0, TempUnit.Celsius)
        // Small layout: full when wide, short when narrow, only the current one below ~180 dp
        assertEquals(FittedText(texts.full, 20f), smallTemperature(texts, 371f, normal.padding, 1f))
        assertEquals(FittedText(texts.short, 20f), smallTemperature(texts, 226f, normal.padding, 1f))
        assertEquals(FittedText(texts.current, 20f), smallTemperature(texts, 170f, normal.padding, 1f))
        // One line: the short form with the button label, without it when narrower, then only the current one
        assertEquals(RowContent(texts.short, buttonLabel = true), rowTemperature(texts, 371f, 1f, "Heat"))
        assertEquals(RowContent(texts.short, buttonLabel = true), rowTemperature(texts, 226f, 1f, "Heat"))
        assertEquals(RowContent(texts.short, buttonLabel = false), rowTemperature(texts, 226f, 1f, "Heizen"))
        assertEquals(RowContent(texts.short, buttonLabel = false), rowTemperature(texts, 200f, 1f, "Heat"))
        assertEquals(RowContent(texts.current, buttonLabel = false), rowTemperature(texts, 110f, 1f, "Heat"))
        // A larger font shortens earlier
        assertEquals(texts.current, rowTemperature(texts, 226f, 2f, "Heat").text)
    }

    @Test
    fun aWideRowShowsTheDeviceNameBehindTheTemperatures() {
        val texts = temperatureTexts(En, 182.0, 185.0, TempUnit.Celsius)
        // Wide: short form, label and the name
        assertEquals(RowContent(texts.short, buttonLabel = true, name = "Volcano"), rowTemperature(texts, 371f, 1f, "Heat", "Volcano"))
        // Threshold: the narrowest width with the name, and just below it without, temperatures unchanged
        val threshold = (100..400).first { rowTemperature(texts, it.toFloat(), 1f, "Heat", "Volcano").name != null }
        assertEquals(RowContent(texts.short, buttonLabel = true), rowTemperature(texts, threshold - 1f, 1f, "Heat", "Volcano"))
        assertTrue(threshold > 226)
        // Narrow: as without a name
        assertEquals(RowContent(texts.short, buttonLabel = false), rowTemperature(texts, 200f, 1f, "Heat", "Volcano"))
        assertEquals(RowContent(texts.current, buttonLabel = false), rowTemperature(texts, 110f, 1f, "Heat", "Volcano"))
        // 200 % font: the name goes earlier
        assertEquals(null, rowTemperature(texts, 371f, 2f, "Heat", "Volcano").name)
        // A long name is not cut but left out
        assertEquals(RowContent(texts.short, buttonLabel = true), rowTemperature(texts, 371f, 1f, "Heat", "Volcano Hybrid of the living room"))
    }

    @Test
    fun aNameRowKeepsTheButtonLabelWhileTheNameHasRoom() {
        assertTrue(rowName("Volcano", 371f, 1f, "Connect").buttonLabel)
        assertEquals(false, rowName("Volcano", 110f, 1f, "Connect").buttonLabel)
    }
}
