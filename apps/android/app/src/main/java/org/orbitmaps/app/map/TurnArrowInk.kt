package org.orbitmaps.app.map

import kotlin.math.pow

/**
 * The turn arrow's colours (0xRRGGBB): drawn in the route's own ink, brighter, so it reads as
 * part of the route and still stands out at the turn.
 *
 *  - [tail]…[head]: the body runs from the route's own colour at its tail (map/RouteInk: indigo
 *    by day, the lighter indigo at night, a world's own route colour) to a pale tint of it at the
 *    head (lavender, near white, for the indigo: [HEAD_LIGHT] of the way to white), so the way
 *    the turn goes is felt before the head is seen; the head is in [head];
 *  - [casing]: a deep navy indigo rim, darker than the route's own rim, so the arrow separates
 *    from the line under it;
 *  - [glow]: a soft halo in the route's colour round the arrow, at [glowOpacity]: plain at night,
 *    where it makes the arrow carry, faint by day so it does not smear over the light map. Battery
 *    saver drops it (it is a blurred line).
 *
 * Pure, unit-tested (TurnArrowInkTest checks the contrasts on every route colour).
 */
data class TurnArrowInk(val tail: Int, val head: Int, val casing: Int, val glow: Int, val glowOpacity: Float) {
    companion object {
        /** The head colour is this share of the way from the route colour to white. */
        const val HEAD_LIGHT = 0.88

        /** Deep navy indigo rims: by day (the route's own rim is white then) and at night (darker than its near-black rim). */
        const val CASING_DAY = 0x1A1456
        const val CASING_NIGHT = 0x05041A

        /** The glow's opacity at night and by day. */
        const val GLOW_NIGHT = 0.42f
        const val GLOW_DAY = 0.16f

        /** The arrow on a route drawn in [fill] (0xRRGGBB) in [theme]. */
        fun of(fill: Int, theme: MapTheme): TurnArrowInk {
            val night = theme == MapTheme.NIGHT
            val f = fill and 0xFFFFFF
            return TurnArrowInk(
                tail = f,
                head = mix(f, 0xFFFFFF, HEAD_LIGHT),
                casing = if (night) CASING_NIGHT else CASING_DAY,
                glow = f,
                glowOpacity = if (night) GLOW_NIGHT else GLOW_DAY,
            )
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
