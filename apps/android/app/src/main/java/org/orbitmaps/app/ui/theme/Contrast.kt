package org.orbitmaps.app.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * WCAG 2.2 contrast between theme colours, including translucent ones: a
 * frosted panel is its fill composited over whatever is behind it, and text
 * with alpha is composited over the panel. Used by the theme's contrast test.
 */
object Contrast {
    /** Normal text (WCAG 1.4.3 AA). */
    const val TEXT = 4.5

    /** Large text: at least 24 sp, or 18.66 sp bold (WCAG 1.4.3 AA). */
    const val LARGE_TEXT = 3.0

    /** Icons and other graphics needed to understand the screen (WCAG 1.4.11 AA). */
    const val GRAPHIC = 3.0

    /** [top] painted over [bottom] (source-over), as an opaque colour when [bottom] is opaque. */
    fun over(top: Color, bottom: Color): Color {
        val a = top.alpha
        val outA = a + bottom.alpha * (1 - a)
        if (outA <= 0f) return Color.Transparent
        fun ch(t: Float, b: Float) = (t * a + b * bottom.alpha * (1 - a)) / outA
        return Color(ch(top.red, bottom.red), ch(top.green, bottom.green), ch(top.blue, bottom.blue), outA)
    }

    /** Layers painted bottom first: the first one should be opaque (the map, a page). */
    fun stack(layers: List<Color>): Color = layers.reduce { acc, c -> over(c, acc) }

    /** Relative luminance of an sRGB colour (alpha ignored). */
    fun luminance(c: Color): Double {
        fun lin(v: Float): Double = if (v <= 0.04045f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
    }

    /** Contrast ratio of two opaque colours, 1 to 21. */
    fun ratio(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** Contrast of [fg] (may be translucent) drawn on the opaque [bg]. */
    fun of(fg: Color, bg: Color): Double = ratio(over(fg, bg), bg)
}
