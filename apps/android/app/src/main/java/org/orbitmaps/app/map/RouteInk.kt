package org.orbitmaps.app.map

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The route's colours while a trip is on: one colour for the whole line
 * ([fill], 0xRRGGBB) and its rim ([casing]), so the route never reads as a
 * main road. The expected-speed colours (nav/SpeedRun) stay, as a thinner
 * band down its middle ([speedBand]); the route preview draws the whole line
 * in them, as before.
 *
 * [fill] null keeps the route's own colours: walking and cycling routes are
 * drawn in their plain colour already (SpeedRun.PLAIN), and keep it.
 *
 * The colour is one no road class of the map style uses ([looksLike]),
 * checked for every built-in style and world by RouteInkTest: indigo by day
 * ([DAY]), a lighter indigo on the dark styles ([NIGHT], for contrast on a
 * dark ground), and a world's own colour where its roads are drawn in
 * indigo-like or violet colours ([OWN]). Pure, unit-tested.
 */
data class RouteInk(val fill: Int?, val casing: Int) {
    /**
     * The expected-speed colours still show, as a band down the middle of the one colour
     * (map/RouteExtras.SPEED_BAND): on a route drawn in [fill]. A walking or cycling route
     * keeps its own plain colour, which never had speed colours.
     */
    val speedBand: Boolean get() = fill != null

    companion object {
        /** Indigo: the route by day. */
        const val DAY = 0x4A3AFF

        /** A lighter indigo for dark styles: at least 4:1 on every dark ground. */
        const val NIGHT = 0x8F86FF

        /** A white rim by day: the route lifts off every road under it. */
        const val CASING_DAY = 0xFFFFFF

        /**
         * Styles whose roads share the indigo's family get their own route colour,
         * still one none of their roads uses and none of the preview's speed
         * colours: Blueprint draws every road in pale drafting blues (a magenta
         * route), the two neon styles draw their streets in dim violet next to
         * magenta highways (an electric lime-yellow route).
         */
        val OWN: Map<String, Int> = mapOf(
            "blueprint" to 0xFF4FD8,
            "neon-night" to 0xE6FF3B,
            "neon-grid" to 0xE6FF3B,
        )

        /** The route's colours while navigating on [look] in [theme]; [motorised] false keeps a walking or cycling route's own colour. */
        fun driving(look: MapLook, theme: MapTheme, motorised: Boolean): RouteInk {
            return RouteInk(if (motorised) fill(look, theme) else null, casing(theme))
        }

        /** The route's rim while navigating in [theme]: white by day, the night route casing at night. */
        fun casing(theme: MapTheme): Int =
            if (theme == MapTheme.NIGHT) OrbitStyle.routeCasing(MapTheme.NIGHT).removePrefix("#").toInt(16) else CASING_DAY

        /** The one route colour on [look] in [theme]. */
        fun fill(look: MapLook, theme: MapTheme): Int = OWN[look.id] ?: if (theme == MapTheme.NIGHT) NIGHT else DAY

        /** The palette [look] draws in [theme]: a look with the template's own colours follows the theme. */
        fun palette(look: MapLook, theme: MapTheme): LookPalette = when {
            !look.ownColours -> look.palette
            theme == MapTheme.NIGHT -> MapLooks.NIGHT_PALETTE
            else -> MapLooks.DAY_PALETTE
        }

        /** Every colour [look] draws a road in (fills, edges, paths, a world's glows, centre lines, kerbs and edges). */
        fun roadColours(look: MapLook, theme: MapTheme): Map<String, Int> {
            val p = palette(look, theme)
            val out = linkedMapOf(
                "motorway" to p.motorway, "trunk" to p.trunk, "primary" to p.primary, "secondary" to p.secondary,
                "minor" to p.minor, "service" to p.service, "path" to p.path,
                "minor edge" to p.casing, "main edge" to p.casingMajor, "motorway edge" to p.casingHighway,
            )
            look.world?.let { w ->
                w.glow?.let { out["highway glow"] = it.highway; out["main road glow"] = it.major }
                w.centre?.let { out["highway centre line"] = it.highway; out["main road centre line"] = it.major }
                w.kerb?.let { out["kerb"] = it }
                w.edges?.let { out["painted edge"] = it.colour }
            }
            return out
        }

        /**
         * Could a road drawn in [road] be taken for the route in [route] (both
         * 0xRRGGBB)? Close colours (CIE ΔE under [MIN_DELTA_E]), or two
         * colourful ones of nearly the same hue and lightness.
         */
        fun looksLike(route: Int, road: Int): Boolean {
            val a = lch(route)
            val b = lch(road)
            if (deltaE(route, road) < MIN_DELTA_E) return true
            if (a[1] < CHROMATIC || b[1] < CHROMATIC) return false
            val dh = abs(a[2] - b[2]).let { if (it > 180) 360 - it else it }
            return dh < SAME_HUE_DEG && abs(a[0] - b[0]) < SAME_LIGHTNESS
        }

        /** Colours closer than this (CIE76 ΔE) look alike. */
        const val MIN_DELTA_E = 40.0

        /** Below this chroma a colour is a grey: it has no hue to share. */
        const val CHROMATIC = 15.0

        /** Hues closer than this, at lightness closer than [SAME_LIGHTNESS], read as one colour. */
        const val SAME_HUE_DEG = 30.0
        const val SAME_LIGHTNESS = 20.0

        /** CIE76 colour difference of two 0xRRGGBB colours. */
        fun deltaE(a: Int, b: Int): Double {
            val p = lab(a)
            val q = lab(b)
            return sqrt((p[0] - q[0]).pow(2) + (p[1] - q[1]).pow(2) + (p[2] - q[2]).pow(2))
        }

        /** CIE L*a*b* of an sRGB colour (D65). */
        fun lab(rgb: Int): DoubleArray {
            fun lin(v: Int): Double = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
            val r = lin(rgb shr 16 and 0xFF)
            val g = lin(rgb shr 8 and 0xFF)
            val b = lin(rgb and 0xFF)
            val x = (0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.95047
            val y = 0.2126 * r + 0.7152 * g + 0.0722 * b
            val z = (0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.08883
            fun f(t: Double) = if (t > 0.008856) cbrt(t) else 7.787 * t + 16.0 / 116
            return doubleArrayOf(116 * f(y) - 16, 500 * (f(x) - f(y)), 200 * (f(y) - f(z)))
        }

        /** Lightness, chroma and hue (degrees) of an sRGB colour. */
        fun lch(rgb: Int): DoubleArray {
            val (l, a, b) = lab(rgb).let { Triple(it[0], it[1], it[2]) }
            val h = Math.toDegrees(atan2(b, a)).let { if (it < 0) it + 360 else it }
            return doubleArrayOf(l, hypot(a, b), h)
        }
    }
}
