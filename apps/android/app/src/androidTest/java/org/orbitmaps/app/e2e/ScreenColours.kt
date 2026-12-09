package org.orbitmaps.app.e2e

import android.graphics.Bitmap
import android.graphics.Rect
import java.util.Locale
import kotlin.math.abs

/**
 * Colour figures of a part of the screen, so a map style that did not draw
 * (the old style left on screen, a fallback to the plain day or night map)
 * fails a check instead of only giving a different picture.
 *
 * Every figure is of the colour as shown: a screenshot pixel's alpha can be
 * under 255 where the map's surface is see-through, and the display then
 * shows the black behind it, so each pixel is taken over black
 * ([ScreenColours.shown]), never its stored colour alone.
 */
data class Patch(
    /** Mean luminance, 0 (black) to 1 (white), of gamma-encoded RGB (Rec. 709 weights). */
    val luminance: Double,
    /** Mean of each channel, 0 to 1. */
    val red: Double,
    val green: Double,
    val blue: Double,
    /** Mean |blue − red| per pixel: about 0 for greys, larger for a colour cast. */
    val cast: Double,
    /** Share of pixels that are yellow (warm, saturated, light): the High Contrast look's roads. */
    val yellow: Double,
    val pixels: Int,
) {
    fun describe(): String = String.format(
        Locale.ROOT, "luminance %.2f, rgb %.2f/%.2f/%.2f, cast %.3f, yellow %.2f%%, %d px",
        luminance, red, green, blue, cast, yellow * 100, pixels,
    )
}

object ScreenColours {
    /** The screen now, readable pixel by pixel; null when no screenshot could be taken. */
    fun grab(): Bitmap? {
        val raw = Device.instrumentation.uiAutomation.takeScreenshot() ?: return null
        // Pixels cannot be read from a hardware bitmap.
        if (raw.config != Bitmap.Config.HARDWARE) return raw
        return raw.copy(Bitmap.Config.ARGB_8888, false).also { raw.recycle() }
    }

    /**
     * A patch of map on the browse screen: left of the map buttons, below the
     * search bar and above the bottom panels (the patch the drive test reads
     * for its day and night checks).
     */
    fun mapPatch(w: Int, h: Int) = Rect((w * 0.1).toInt(), (h * 0.38).toInt(), (w * 0.6).toInt(), (h * 0.55).toInt())

    /** Most of the map on the browse screen: below the search bar, left of the buttons, above the bottom. */
    fun mapArea(w: Int, h: Int) = Rect((w * 0.05).toInt(), (h * 0.2).toInt(), (w * 0.78).toInt(), (h * 0.75).toInt())

    /** All of the map below the chips, edge to edge, down to just above the navigation bar: where the tiles end shows too. */
    fun wholeMap(w: Int, h: Int) = Rect(0, (h * 0.17).toInt(), w, (h * 0.94).toInt())

    /** The empty right part of the search bar (field bounds [bar]): the panel's own fill, no hint text or icon. */
    fun panelPart(bar: Rect) = Rect(bar.left + (bar.width() * 0.72).toInt(), bar.top + bar.height() / 4, bar.right - (bar.width() * 0.05).toInt(), bar.bottom - bar.height() / 4)

    /** Figures of [area] of [b], every [step]th pixel in both directions. */
    fun measure(b: Bitmap, area: Rect, step: Int = 2): Patch {
        val r = Rect(area)
        if (!r.intersect(0, 0, b.width, b.height) || r.isEmpty) return Patch(Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, 0)
        val row = IntArray(r.width())
        var n = 0
        var lum = 0.0
        var red = 0.0
        var green = 0.0
        var blue = 0.0
        var cast = 0.0
        var yellow = 0
        var y = r.top
        while (y < r.bottom) {
            b.getPixels(row, 0, r.width(), r.left, y, r.width(), 1)
            var i = 0
            while (i < row.size) {
                val p = shown(row[i])
                val rr = ((p shr 16) and 0xFF) / 255.0
                val gg = ((p shr 8) and 0xFF) / 255.0
                val bb = (p and 0xFF) / 255.0
                lum += 0.2126 * rr + 0.7152 * gg + 0.0722 * bb
                red += rr
                green += gg
                blue += bb
                cast += abs(bb - rr)
                if (isYellow(rr, gg, bb)) yellow++
                n++
                i += step
            }
            y += step
        }
        if (n == 0) return Patch(Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, 0)
        return Patch(lum / n, red / n, green / n, blue / n, cast / n, yellow.toDouble() / n, n)
    }

    /**
     * Screenshot pixel [argb] as the display shows it: over black (what is
     * behind the map's surface), so a see-through pixel is as dark as it
     * looks, whatever colour it stores. Opaque RGB, alpha 255.
     */
    fun shown(argb: Int): Int {
        val a = (argb ushr 24) and 0xFF
        if (a == 0xFF) return argb
        fun ch(shift: Int) = ((((argb shr shift) and 0xFF) * a + 127) / 255) shl shift
        return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
    }

    /** Light, warm and saturated: #FFD400, #FFE866, #FFF3A8 are; white, greys, blues and greens are not. */
    fun isYellow(r: Double, g: Double, b: Double): Boolean = r >= 0.75 && g >= 0.65 && r - b >= 0.25

    /** [measure] of [mapPatch] and [mapArea] of the screen now; null when no screenshot could be taken. */
    fun mapNow(): Pair<Patch, Patch>? {
        val shot = grab() ?: return null
        return try {
            measure(shot, mapPatch(shot.width, shot.height)) to measure(shot, mapArea(shot.width, shot.height), step = 3)
        } finally {
            shot.recycle()
        }
    }
}

/**
 * How each look the styles scenario draws must read on the map, from the map
 * patch ([ScreenColours.mapPatch]) and most of the map ([ScreenColours.mapArea]).
 * Each rule also tells the look from the plain Orbit Day and Night maps a broken
 * look would fall back to: their land has a colour cast (warm by day, blue at
 * night) that Ink and Paper do not, the night map is not blue enough for
 * Blueprint, and neither has High Contrast's yellow roads.
 */
object LookOnScreen {
    class Want(val text: String, val ok: (patch: Patch, area: Patch) -> Boolean)

    val WANT: Map<String, Want> = linkedMapOf(
        "ink" to Want("dark (luminance ≤ 0.3) and grey (cast ≤ 0.025)") { p, _ -> p.luminance <= 0.3 && p.cast <= 0.025 },
        "paper" to Want("light (luminance ≥ 0.6) and grey (cast ≤ 0.025)") { p, _ -> p.luminance >= 0.6 && p.cast <= 0.025 },
        "blueprint" to Want("dark blue (luminance ≤ 0.4, blue − red ≥ 0.15)") { p, _ -> p.luminance <= 0.4 && p.blue - p.red >= 0.15 },
        "high-contrast" to Want("dark (luminance ≤ 0.4) with yellow roads (≥ 0.2 % of the map)") { p, a -> p.luminance <= 0.4 && a.yellow >= 0.002 },
    )
}

/**
 * Shares of the map's pixels (0 to 1) by kind, for the worlds' rules
 * ([WorldOnScreen]): each world draws something the plain maps never do.
 */
data class Shares(
    /** Navy ink (luminance under 0.3, blue over red by 0.08 or more): Cartoon's outlines, not grey text or the day map's casings. */
    val ink: Double,
    /** Saturated magenta or saturated cyan: neon lines. */
    val neon: Double,
    /** Green clearly over red and blue: phosphor lines and labels. */
    val green: Double,
    /** Within a few steps of one of Pixel Land's sixteen colours. */
    val palette: Double,
    /** Strong red or warm yellow: kerbs and lane paint. */
    val paint: Double,
    val pixels: Int,
    /** Pure black as shown (every channel at most 8 over black): where nothing was drawn, or the surface is see-through. */
    val black: Double = 0.0,
    /** See-through (alpha under 250 in the screenshot): the black behind the map's surface shows there. */
    val seeThrough: Double = 0.0,
) {
    fun describe(): String = String.format(
        Locale.ROOT, "navy ink %.2f%%, neon %.2f%%, green %.2f%%, sixteen colours %.1f%%, red/yellow paint %.3f%%, black %.2f%%, see-through %.2f%%, %d px",
        ink * 100, neon * 100, green * 100, palette * 100, paint * 100, black * 100, seeThrough * 100, pixels,
    )

    companion object {
        /** [Shares] of [area] of [b], every [step]th pixel; [palette] is a list of 0xRRGGBB colours. */
        fun measure(b: Bitmap, area: Rect, palette: List<Int>, step: Int = 3): Shares {
            val r = Rect(area)
            if (!r.intersect(0, 0, b.width, b.height) || r.isEmpty) return Shares(0.0, 0.0, 0.0, 0.0, 0.0, 0)
            val row = IntArray(r.width())
            var n = 0
            var ink = 0
            var neon = 0
            var green = 0
            var inPalette = 0
            var paint = 0
            var black = 0
            var clear = 0
            var y = r.top
            while (y < r.bottom) {
                b.getPixels(row, 0, r.width(), r.left, y, r.width(), 1)
                var i = 0
                while (i < row.size) {
                    if ((row[i] ushr 24) < 250) clear++
                    val p = ScreenColours.shown(row[i])
                    val ri = (p shr 16) and 0xFF
                    val gi = (p shr 8) and 0xFF
                    val bi = p and 0xFF
                    val rr = ri / 255.0
                    val gg = gi / 255.0
                    val bb = bi / 255.0
                    if (0.2126 * rr + 0.7152 * gg + 0.0722 * bb < 0.3 && bb - rr >= 0.08) ink++
                    if (isNeon(rr, gg, bb)) neon++
                    if (gg - maxOf(rr, bb) >= 0.15) green++
                    if (palette.any { c -> abs(((c shr 16) and 0xFF) - ri) <= 6 && abs(((c shr 8) and 0xFF) - gi) <= 6 && abs((c and 0xFF) - bi) <= 6 }) inPalette++
                    if (isPaint(rr, gg, bb)) paint++
                    if (ri <= 8 && gi <= 8 && bi <= 8) black++
                    n++
                    i += step
                }
                y += step
            }
            if (n == 0) return Shares(0.0, 0.0, 0.0, 0.0, 0.0, 0)
            val d = n.toDouble()
            return Shares(ink / d, neon / d, green / d, inPalette / d, paint / d, n, black / d, clear / d)
        }

        /** Saturated magenta (#FF2BD6) or cyan (#22E5F2); not the route's blue, not white. */
        fun isNeon(r: Double, g: Double, b: Double): Boolean =
            (r >= 0.6 && b >= 0.45 && g <= 0.35) || (g >= 0.6 && b >= 0.6 && r <= 0.35)

        /** A red kerb (#C8102E) or yellow lane paint (#F5C518). */
        fun isPaint(r: Double, g: Double, b: Double): Boolean =
            (r >= 0.6 && g <= 0.25 && b <= 0.3) || (r >= 0.85 && g >= 0.65 && b <= 0.3)
    }
}

/**
 * How each world must read on the map ([ScreenColours.mapPatch], most of the
 * map [ScreenColours.mapArea] and its [Shares]), at the city overview and on
 * the street. Each rule also fails the plain Orbit Day and Night maps a world
 * that did not apply would leave on screen (ScreenColoursTest).
 */
object WorldOnScreen {
    class Want(val text: String, val ok: (patch: Patch, area: Patch, shares: Shares) -> Boolean)

    val WANT: Map<String, Want> = linkedMapOf(
        "quest-map" to Want("light parchment (luminance ≥ 0.7, red − blue ≥ 0.07)") { p, _, _ ->
            p.luminance >= 0.7 && p.red - p.blue >= 0.07
        },
        "neon-grid" to Want("dark (luminance ≤ 0.25) with neon lines (≥ 0.1 % magenta or cyan)") { p, _, s ->
            p.luminance <= 0.25 && s.neon >= 0.001
        },
        "tactical" to Want("dark (luminance ≤ 0.25) and green (green − max(red, blue) ≥ 0.02, ≥ 0.5 % green pixels)") { p, a, s ->
            p.luminance <= 0.25 && a.green - maxOf(a.red, a.blue) >= 0.02 && s.green >= 0.005
        },
        "cartoon" to Want("light (luminance ≥ 0.6) with bold navy outlines (≥ 0.5 % navy ink)") { p, _, s ->
            p.luminance >= 0.6 && s.ink >= 0.005
        },
        "pixel-land" to Want("mostly its sixteen colours (≥ 50 % of the map)") { _, _, s -> s.palette >= 0.5 },
        "rally" to Want("dark grey asphalt (luminance ≤ 0.3, cast ≤ 0.06; the night map's blue land is 0.078) with red or yellow paint (≥ 0.02 %)") { p, _, s ->
            p.luminance <= 0.3 && p.cast <= 0.06 && s.paint >= 0.0002
        },
    )
}
