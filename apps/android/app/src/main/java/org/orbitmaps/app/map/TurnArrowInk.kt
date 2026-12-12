package org.orbitmaps.app.map

import kotlin.math.pow

/**
 * The turn arrow's colours (0xRRGGBB), all from the route's own (map/RouteInk), so the arrow
 * reads as the route's own maneuver glyph laid on it:
 *
 *  - [fill]: a light tint of the route's colour, solid along the arrow: [DAY_LIGHT] of the way
 *    to white by day (the indigo goes to a soft periwinkle, near the night route colour), paler
 *    at night ([NIGHT_LIGHT]: a pale lavender on the lighter night indigo). Never so light that
 *    it fades into its rim: the tint is eased back until the fill keeps [MIN_RIM_CONTRAST] on
 *    it, so a world's own route colour (Blueprint's magenta, the neon styles' lime) is tinted
 *    the same way and stays clear;
 *  - [rim]: the route's own rim ([RouteInk.casing]): white by day, the night route casing at
 *    night, so the arrow's edge is the route's edge;
 *  - [shadow] at [shadowOpacity]: the soft dark edge under Orbit's route chevrons
 *    (RouteExtras.chevron draws 0x4d000000 under its white stroke), blurred, for depth;
 *  - [glow] at [glowOpacity]: a soft halo in the route's colour, plain at night where it makes
 *    the arrow carry, faint by day. Battery saver drops it (a blurred line).
 *
 * Pure, unit-tested (TurnArrowInkTest checks the contrasts on every style and world).
 */
data class TurnArrowInk(
    val fill: Int,
    val rim: Int,
    val shadow: Int,
    val shadowOpacity: Float,
    val glow: Int,
    val glowOpacity: Float,
) {
    companion object {
        /** The fill is this share of the way from the route colour to white: by day, at night. */
        const val DAY_LIGHT = 0.35
        const val NIGHT_LIGHT = 0.65

        /** The fill keeps at least this contrast on its rim (WCAG ratio). */
        const val MIN_RIM_CONTRAST = 3.1

        /** The chevrons' shadow: black at 0x4d. */
        const val SHADOW = 0x000000
        const val SHADOW_OPACITY = 0x4d / 255f

        /** The glow's opacity at night and by day. */
        const val GLOW_NIGHT = 0.42f
        const val GLOW_DAY = 0.16f

        /** The arrow on a route drawn in [route] (0xRRGGBB) in [theme], with the route's rim there. */
        fun of(route: Int, theme: MapTheme): TurnArrowInk {
            val night = theme == MapTheme.NIGHT
            val r = route and 0xFFFFFF
            val rim = RouteInk.casing(theme)
            return TurnArrowInk(
                fill = tint(r, rim, if (night) NIGHT_LIGHT else DAY_LIGHT),
                rim = rim,
                shadow = SHADOW,
                shadowOpacity = SHADOW_OPACITY,
                glow = r,
                glowOpacity = if (night) GLOW_NIGHT else GLOW_DAY,
            )
        }

        /**
         * [route] tinted up to [light] of the way to white, eased back (in steps of a hundredth)
         * until it keeps [MIN_RIM_CONTRAST] on [rim]; a route colour already too close to its rim
         * is deepened towards black instead, as little as that takes.
         */
        fun tint(route: Int, rim: Int, light: Double): Int {
            var k = (light * 100).toInt()
            while (k >= 0) {
                val c = mix(route, 0xFFFFFF, k / 100.0)
                if (contrast(c, rim) >= MIN_RIM_CONTRAST) return c
                k--
            }
            for (d in 1..100) {
                val c = mix(route, 0x000000, d / 100.0)
                if (contrast(c, rim) >= MIN_RIM_CONTRAST) return c
            }
            return route
        }

        /** [a] blended [t] (0…1) of the way to [b], per sRGB channel. */
        fun mix(a: Int, b: Int, t: Double): Int {
            fun ch(shift: Int): Int {
                val x = a shr shift and 0xFF
                val y = b shr shift and 0xFF
                return (x + (y - x) * t + 0.5).toInt().coerceIn(0, 255)
            }
            return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }

        /** WCAG relative luminance of [rgb]. */
        fun luminance(rgb: Int): Double {
            fun lin(c: Int): Double {
                val s = c / 255.0
                return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
            }
            return 0.2126 * lin(rgb shr 16 and 0xFF) + 0.7152 * lin(rgb shr 8 and 0xFF) + 0.0722 * lin(rgb and 0xFF)
        }

        /** WCAG contrast ratio of two colours (1…21). */
        fun contrast(a: Int, b: Int): Double {
            val x = luminance(a)
            val y = luminance(b)
            return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
        }

        /** #rrggbb. */
        fun hex(rgb: Int): String {
            val s = Integer.toHexString(rgb and 0xFFFFFF)
            return "#" + "0".repeat(6 - s.length) + s
        }
    }
}
