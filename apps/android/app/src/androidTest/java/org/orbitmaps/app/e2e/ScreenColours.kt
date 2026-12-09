package org.orbitmaps.app.e2e

import android.graphics.Bitmap
import android.graphics.Rect
import java.util.Locale
import kotlin.math.abs

/**
 * Colour figures of a part of the screen, so a map style that did not draw
 * (the old style left on screen, a fallback to the plain day or night map)
 * fails a check instead of only giving a different picture.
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
                val p = row[i]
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
