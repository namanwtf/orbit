package org.orbitmaps.app.map

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The geometry of the signboard's background sprite ([LaneLayers.SIGN]), in
 * bitmap pixels for one screen density (pure, JVM-tested; LaneLayers draws it).
 *
 * The sprite is a nine-slice: MapLibre stretches its middle band ([stretch],
 * the same across and down) to fit the text (`icon-text-fit`), and draws the
 * text inside its [content] box. From the outside in:
 *
 *  - [margin]: a transparent band that holds the panel's soft shadow;
 *  - the panel (sign colour) with [radius] corners and a darker hairline edge;
 *  - a band of sign colour, then the keyline (the sign's border colour) of
 *    [keylineWidth], inset from the edge as on a real direction sign;
 *  - a small gap, then the [content] box, where MapLibre puts the text plus
 *    `icon-text-fit-padding` ([TEXT_PADDING_DP]).
 *
 * The stretch band starts past the corners and the shadow's blur, so corners,
 * keyline arcs and shadow are drawn at their real size whatever the text.
 * Widths that read as lines are whole pixels, so they stay crisp at every
 * density. MapLibre takes the sprite's pixel ratio from the bitmap's density
 * ([densityDpi] / 160), set to the screen's, so one sprite pixel is one screen pixel.
 */
class SignPanel private constructor(val density: Float) {
    /** A rectangle in sprite pixels. */
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        fun inset(d: Float) = Box(left + d, top + d, right - d, bottom - d)
    }

    /** The bitmap's density (what MapLibre divides by 160 for the pixel ratio). */
    val densityDpi: Int = (density * 160).roundToInt()

    /** The pixel ratio MapLibre will use: sprite pixels per dp. */
    val pixelRatio: Float = densityDpi / 160f

    val shadowBlur: Float = SHADOW_BLUR_DP * pixelRatio
    val shadowDy: Float = SHADOW_DY_DP * pixelRatio
    val margin: Int = ceil((SHADOW_BLUR_DP + SHADOW_DY_DP) * pixelRatio).toInt().coerceAtLeast(2)
    val radius: Float = (RADIUS_DP * pixelRatio).roundToInt().coerceAtLeast(3).toFloat()
    val edgeWidth: Float = (EDGE_DP * pixelRatio).roundToInt().coerceAtLeast(1).toFloat()
    val keylineInset: Float = (KEYLINE_INSET_DP * pixelRatio).roundToInt().coerceAtLeast(1).toFloat()
    val keylineWidth: Float = (KEYLINE_DP * pixelRatio).roundToInt().coerceAtLeast(1).toFloat()
    private val gap: Float = (CONTENT_GAP_DP * pixelRatio).roundToInt().coerceAtLeast(1).toFloat()

    /** Fixed (never stretched) pixels on each side: shadow band, corner and the shadow's blur around it. */
    val fixed: Int = margin + radius.toInt() + ceil(shadowBlur).toInt()

    /** The square bitmap's side. */
    val size: Int = 2 * fixed + max(2, (CENTRE_DP * pixelRatio).roundToInt())

    /** The panel's outer edge. */
    val panel: Box = Box(margin.toFloat(), margin.toFloat(), (size - margin).toFloat(), (size - margin).toFloat())

    /** The keyline's stroke centre line and its corner radius (same corner centres as the panel). */
    val keyline: Box = panel.inset(keylineInset + keylineWidth / 2)
    val keylineRadius: Float = radius - keylineInset - keylineWidth / 2

    /** Inside the keyline: where the text may go. */
    val keylineInner: Box = panel.inset(keylineInset + keylineWidth)
    val keylineInnerRadius: Float = (radius - keylineInset - keylineWidth).coerceAtLeast(0f)

    /** The stretchable band (sprite pixels from the left, and from the top). */
    val stretch: Pair<Float, Float> = fixed.toFloat() to (size - fixed).toFloat()

    /** Where MapLibre puts the text box (plus [TEXT_PADDING_DP]). */
    val content: Box = keylineInner.inset(gap)

    /**
     * True when [x], [y] (sprite pixels) lies inside the keyline's inner
     * rounded rectangle: the text box's corners must, so no glyph meets the keyline.
     */
    fun insideKeyline(x: Float, y: Float): Boolean {
        val b = keylineInner
        if (x < b.left || x > b.right || y < b.top || y > b.bottom) return false
        val r = keylineInnerRadius
        val cx = x.coerceIn(b.left + r, b.right - r)
        val cy = y.coerceIn(b.top + r, b.bottom - r)
        val dx = x - cx
        val dy = y - cy
        return dx * dx + dy * dy <= r * r
    }

    companion object {
        /** The soft shadow: blur radius and how far down it falls. */
        const val SHADOW_BLUR_DP = 2f
        const val SHADOW_DY_DP = 0.75f

        /** The panel's corner radius: softly rounded, as a modern sign. */
        const val RADIUS_DP = 6f

        /** The darker hairline at the panel's edge, so it reads crisply on a light map. */
        const val EDGE_DP = 0.5f

        /** Panel edge to the keyline, and the keyline's width: a thin line set in from the edge. */
        const val KEYLINE_INSET_DP = 2f
        const val KEYLINE_DP = 1.25f

        /** The keyline's inner edge to the content box. */
        const val CONTENT_GAP_DP = 1.5f

        /** The stretchable middle band. */
        const val CENTRE_DP = 2f

        /**
         * `icon-text-fit-padding` (top, right, bottom, left), dp: the content box
         * to the text box. MapLibre's line box already leaves about 3 dp above
         * the ascenders and below the baseline at 14 px, so less goes on top and bottom.
         */
        val TEXT_PADDING_DP: List<Double> = listOf(2.0, 4.5, 2.0, 4.5)

        /** The shadow's colour (ARGB): a soft dark shadow, enough to lift the panel off a light or dark map. */
        const val SHADOW_ARGB: Long = 0x73000000

        /** The edge hairline: the sign colour darkened by this factor. */
        const val EDGE_SHADE = 0.7

        private val cache = HashMap<Float, SignPanel>()

        fun of(density: Float): SignPanel = synchronized(cache) { cache.getOrPut(density) { SignPanel(density) } }

        /** [argb] darkened by [EDGE_SHADE], opaque. */
        fun edgeColor(argb: Long): Long {
            fun ch(shift: Int) = ((((argb shr shift) and 0xFF) * EDGE_SHADE).roundToInt().toLong() and 0xFF) shl shift
            return 0xFF000000L or ch(16) or ch(8) or ch(0)
        }
    }
}
