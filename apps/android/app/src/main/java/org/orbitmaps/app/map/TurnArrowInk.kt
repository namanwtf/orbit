package org.orbitmaps.app.map

import kotlin.math.pow

/**
 * The turn arrow's colours (0xRRGGBB) and glow, all from the route's own colour (map/RouteInk),
 * so the arrow reads as a lit-up piece of the route:
 *
 *  - [core]: the arrow's body and head, a near-white tint of the route's colour, [NIGHT_LIGHT]
 *    of the way to white at night (a pale lavender on the night indigo), a touch deeper by day
 *    ([DAY_LIGHT]) so it holds on a light map;
 *  - [edge]: a thin line just outside the core in the route's own colour, deepened only as much
 *    as it takes for the core to keep [MIN_EDGE_CONTRAST] on it (a world's light route colour,
 *    the neon styles' lime, goes a little darker), so the core never melts into its edge;
 *  - [glow] at [glowOpacity]: a soft blurred halo in the route's colour round the whole arrow,
 *    [glowShare] of the route's width across, feathered over [glowBlurShare] of it: wide and
 *    plain at night, narrow and faint by day. Battery saver drops it (a blurred line);
 *  - [flare]: the route's colour lightened, the halo of the light sweep that runs along the
 *    arrow when it shows (map/TurnArrowSweep), with a white [shine] down the core;
 *  - [shadow] at [shadowOpacity]: the soft dark edge under Orbit's route chevrons
 *    (RouteExtras.chevron draws 0x4d000000 under its white stroke), blurred, for lift.
 *
 * Pure, unit-tested (TurnArrowInkTest checks the contrasts on every style and world).
 */
data class TurnArrowInk(
    val core: Int,
    val edge: Int,
    val glow: Int,
    val glowOpacity: Float,
    val glowShare: Double,
    val glowBlurShare: Double,
    val flare: Int,
    val shine: Int,
    val shadow: Int,
    val shadowOpacity: Float,
) {
    companion object {
        /** The core is this share of the way from the route colour to white: by day, at night. */
        const val DAY_LIGHT = 0.80
        const val NIGHT_LIGHT = 0.88

        /** The core keeps at least this contrast on its edge (WCAG ratio). */
        const val MIN_EDGE_CONTRAST = 3.0

        /** The glow at night: opacity, width and feather as shares of the route line's width. */
        const val GLOW_NIGHT = 0.85f
        const val GLOW_NIGHT_SHARE = 3.6
        const val GLOW_NIGHT_BLUR = 2.2

        /** The glow by day: subtle. */
        const val GLOW_DAY = 0.35f
        const val GLOW_DAY_SHARE = 2.6
        const val GLOW_DAY_BLUR = 1.1

        /** The sweep's halo is the route colour this share of the way to white. */
        const val FLARE_LIGHT = 0.3

        /** The chevrons' shadow: black at 0x4d. */
        const val SHADOW = 0x000000
        const val SHADOW_OPACITY = 0x4d / 255f

        /** The arrow on a route drawn in [route] (0xRRGGBB) in [theme]. */
        fun of(route: Int, theme: MapTheme): TurnArrowInk {
            val night = theme == MapTheme.NIGHT
            val r = route and 0xFFFFFF
            val core = mix(r, 0xFFFFFF, if (night) NIGHT_LIGHT else DAY_LIGHT)
            return TurnArrowInk(
                core = core,
                edge = edge(r, core),
                glow = r,
                glowOpacity = if (night) GLOW_NIGHT else GLOW_DAY,
                glowShare = if (night) GLOW_NIGHT_SHARE else GLOW_DAY_SHARE,
                glowBlurShare = if (night) GLOW_NIGHT_BLUR else GLOW_DAY_BLUR,
                flare = mix(r, 0xFFFFFF, FLARE_LIGHT),
                shine = 0xFFFFFF,
                shadow = SHADOW,
                shadowOpacity = SHADOW_OPACITY,
            )
        }

        /**
         * The edge round [core]: [route] itself, deepened towards black (in steps of a hundredth)
         * only until the core keeps [MIN_EDGE_CONTRAST] on it.
         */
        fun edge(route: Int, core: Int): Int {
            for (d in 0..100) {
                val c = mix(route, 0x000000, d / 100.0)
                if (contrast(core, c) >= MIN_EDGE_CONTRAST) return c
            }
            return 0x000000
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
