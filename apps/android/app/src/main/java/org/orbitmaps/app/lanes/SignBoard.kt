package org.orbitmaps.app.lanes

import org.orbitmaps.guidance.signs.GuideSignStyle
import org.orbitmaps.guidance.signs.GuideSigns
import org.orbitmaps.guidance.signs.SignRoad

/**
 * Which characters the map can draw with the glyphs it has. The APK bundles
 * Noto Sans for Latin, Latin Extended, Greek, Cyrillic and general
 * punctuation (assets/glyphs); MapLibre draws CJK Unified Ideographs and
 * Hangul syllables with the phone's own font (`localIdeographFontFamily`,
 * on by default). Everything else (kana, Arabic, Devanagari, Thai…) needs
 * the online glyph server, which is only asked while the online map is in
 * the view ([org.orbitmaps.app.map.MapHttp.onlineGlyphs]) or a glyph URL is
 * set; offline those characters would be left out of a label.
 */
object GlyphSupport {
    /** Code point ranges in assets/glyphs (one file per 256-code-point range). */
    private val BUNDLED = listOf(0..511, 768..1279, 8192..8447)

    fun bundled(cp: Int): Boolean = BUNDLED.any { cp in it }

    /** Drawn on the phone by MapLibre's local ideograph rasterizer. */
    fun localIdeograph(cp: Int): Boolean = cp in 0x4E00..0x9FFF || cp in 0xAC00..0xD7AF

    /** Can every character of [text] be drawn, with [online] glyph ranges available or not? */
    fun drawable(text: String, online: Boolean): Boolean {
        if (online) return true
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (!Character.isWhitespace(cp) && !bundled(cp) && !localIdeograph(cp)) return false
            i += Character.charCount(cp)
        }
        return true
    }
}

/** A signboard ready to draw: its lines (top to bottom) and colours. */
data class SignText(val lines: List<String>, val style: GuideSignStyle) {
    val text: String get() = lines.joinToString("\n")
}

/**
 * The text and colours of the direction signboard the map draws at a
 * junction: exit number, route numbers, then up to [MAX_PLACES] places, as
 * real guide signs order them. Only text the map can draw is kept
 * ([GlyphSupport]); a sign left with nothing to say is not drawn and the
 * turn card (which uses the phone's fonts) still shows everything.
 */
object SignBoard {
    const val MAX_PLACES = 3

    fun road(fast: Boolean): SignRoad = if (fast) SignRoad.MOTORWAY else SignRoad.OTHER

    fun text(sign: SignPost, country: String?, fast: Boolean, onlineGlyphs: Boolean): SignText? {
        val lines = ArrayList<String>()
        sign.exitNumber?.let { lines.add("Exit $it") }
        sign.refs.joinToString("  ").takeIf { it.isNotEmpty() && GlyphSupport.drawable(it, onlineGlyphs) }?.let(lines::add)
        val places = sign.toward.filter { GlyphSupport.drawable(it, onlineGlyphs) }.take(MAX_PLACES)
        lines.addAll(places)
        // An exit number alone is a sign; refs alone too. Nothing at all is not.
        if (lines.isEmpty()) return null
        return SignText(lines, GuideSigns.style(country, road(fast)))
    }
}
