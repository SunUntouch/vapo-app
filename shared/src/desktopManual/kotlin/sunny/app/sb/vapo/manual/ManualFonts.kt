package sunny.app.sb.vapo.manual

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.GenericFontFamily
import org.jetbrains.skia.Data
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.paragraph.TypefaceFontProvider

/*
 * Roboto for the manual screenshots (inbox/vapo-app#70, decision 16.12.2026).
 *
 * The app sets no font family anywhere: every text uses the platform's sans-serif font. On Android
 * that is Roboto, but Compose Desktop maps sans-serif to a fixed, OS-dependent list of system fonts
 * ("Segoe UI" on Windows, "Noto Sans"/"DejaVu Sans" on Linux), so the pictures looked different on
 * every computer and not like the phone. Here the bundled Roboto weights are registered under exactly
 * those names in a font cache of our own; Skia's font collection asks this provider before the
 * system font manager, so every text that would get the system sans-serif gets Roboto instead.
 * Glyphs Roboto lacks (arrows, check marks, stars, emoji) still fall back to the system fonts, as
 * they do on Android.
 *
 * Compose has no public way to add a font under a system font's name: its FontCache is internal
 * in Kotlin (public in the bytecode), so it is created and its Skia font provider read by
 * reflection. When a Compose update renames any of it, the render task stops with a message
 * instead of quietly drawing with the system font again.
 *
 * The weights are static instances of Roboto v3.016 (googlefonts/roboto-3-classic, "web" variable
 * font, SIL OFL 1.1, see resources/fonts/roboto/OFL.txt), made with fontTools varLib.instancer at
 * wdth=100, ital=0 and the weights the app uses (300, 400, 500, 600, 650, 700, 750).
 *
 * Only the manual renderer uses this; the app itself is unchanged.
 */

/** The Roboto weights bundled under resources/fonts/roboto/ (file Roboto-w<weight>.ttf). */
private val ROBOTO_WEIGHTS = listOf(300, 400, 500, 600, 650, 700, 750)

/**
 * A font family resolver whose sans-serif (and default) font is the bundled Roboto, on every OS.
 * Built once per JVM: the typefaces are immutable and the cache only grows by what the shots use.
 */
val robotoFontFamilyResolver: FontFamily.Resolver by lazy {
    val cache = ComposeInternals.newFontCache()
    val provider = ComposeInternals.assetFontProvider(cache)
    val names = ComposeInternals.systemNamesOf(FontFamily.SansSerif)
    for (weight in ROBOTO_WEIGHTS)
    {
        val path = "/fonts/roboto/Roboto-w$weight.ttf"
        val bytes = object {}.javaClass.getResourceAsStream(path)?.use { it.readBytes() }
            ?: error("font resource $path missing")
        val typeface = FontMgr.default.makeFromData(Data.makeFromBytes(bytes))
            ?: error("font resource $path is no font Skia can read")
        for (name in names)
            provider.registerTypeface(typeface, name)
    }
    ComposeInternals.resolverFor(cache)
}

/** Reflective access to the internal font cache of Compose Desktop (checked: Compose 1.12.2). */
private object ComposeInternals {
    private const val FONT_CACHE = "androidx.compose.ui.text.platform.FontCache"
    private const val RESOLVER_FACTORY = "androidx.compose.ui.text.font.FontFamilyResolver_sikioKt"
    private const val PLATFORM_FONT = "androidx.compose.ui.text.platform.PlatformFont_skikoKt"

    private val fontCacheClass: Class<*> by lazy { load(FONT_CACHE) }

    /** A new, empty font cache (the same kind every Compose scene creates for itself). */
    fun newFontCache(): Any = guard("FontCache()") {
        fontCacheClass.getDeclaredConstructor().newInstance()
    }

    /** The provider [cache] hands to Skia as its asset font manager, searched before the system fonts. */
    fun assetFontProvider(cache: Any): TypefaceFontProvider = guard("FontCache.fontProvider") {
        val field = fontCacheClass.getDeclaredField("fontProvider")
        field.isAccessible = true
        field.get(cache) as TypefaceFontProvider
    }

    /** The system font names Compose tries for [family] on this OS, e.g. "Segoe UI", "Arial" on Windows. */
    @Suppress("UNCHECKED_CAST")
    fun systemNamesOf(family: GenericFontFamily): List<String> = guard("GenericFontFamily.aliases") {
        load(PLATFORM_FONT).getMethod("getAliases", GenericFontFamily::class.java).invoke(null, family)
            as List<String>
    }

    /** The public resolver factory of Compose, fed with [cache]. */
    fun resolverFor(cache: Any): FontFamily.Resolver = guard("createFontFamilyResolver(FontCache)") {
        load(RESOLVER_FACTORY).getMethod("createFontFamilyResolver", fontCacheClass).invoke(null, cache)
            as FontFamily.Resolver
    }

    private fun load(name: String): Class<*> = guard(name) { Class.forName(name) }

    private inline fun <T> guard(what: String, block: () -> T): T =
        runCatching(block).getOrElse {
            error(
                "Compose internals changed ($what: $it): the manual screenshots would use the system " +
                    "font instead of Roboto. Adapt ManualFonts.kt to the new Compose version."
            )
        }
}
