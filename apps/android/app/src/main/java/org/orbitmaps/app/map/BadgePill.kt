package org.orbitmaps.app.map

import kotlin.math.roundToInt

/**
 * The geometry of the route preview's time badge ([RouteBadges], drawn by
 * [RouteExtras.badge]), in bitmap pixels for one screen density (pure,
 * JVM-tested).
 *
 * The sprite is a square: a transparent [margin], then the pill's [body]
 * with corners of [radius] and a thin [rim] just inside its edge. Its flat
 * middle ([stretch], the same across and down) is the only part MapLibre
 * stretches; the round ends and the rim's arcs are always drawn at their
 * real size.
 *
 * The badge layer fits the icon to the text's width only
 * ([TEXT_FIT] = `width`): the pill keeps its own height, so its ends stay
 * round whatever the text. With that fit MapLibre maps the [content] box's
 * height onto the icon's own height, so the content box spans the whole
 * height (nothing stretches up or down); across, it is the flat middle, so
 * the text (plus [TEXT_PADDING_DP]) never runs into a round end. The text
 * is centred on the same point as the pill, so it sits in the middle of
 * the pill, with the same room on the left and the right.
 *
 * Lengths are whole pixels, so the rim stays crisp at every density.
 * MapLibre takes the sprite's pixel ratio from the bitmap's density
 * ([densityDpi] / 160), set to the screen's: one sprite pixel is one screen pixel.
 */
class BadgePill private constructor(val density: Float) {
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

    /** Transparent band round the pill, so its anti-aliased edge is never cut. */
    val margin: Float = (MARGIN_DP * pixelRatio).roundToInt().coerceAtLeast(1).toFloat()

    /** The round ends' radius. */
    val radius: Float = (RADIUS_DP * pixelRatio).roundToInt().coerceAtLeast(4).toFloat()

    /** The rim's width, inside the pill's edge. */
    val rim: Float = (RIM_DP * pixelRatio).roundToInt().coerceAtLeast(1).toFloat()

    /** The flat middle's width (and height): what MapLibre stretches. */
    val centre: Int = (CENTRE_DP * pixelRatio).roundToInt().coerceAtLeast(2)

    /** The square bitmap's side: 2 × [radius] + 4 dp. */
    val size: Int = 2 * (margin.toInt() + radius.toInt()) + centre

    /** The pill's outer edge (corner radius [radius]). */
    val body: Box = Box(margin, margin, size - margin, size - margin)

    /** The rim's stroke centre line and its corner radius (same corner centres as [body]). */
    val rimLine: Box = body.inset(rim / 2)
    val rimRadius: Float = radius - rim / 2

    /** Inside the rim: the pill's fill. */
    val inner: Box = body.inset(rim)
    val innerRadius: Float = radius - rim

    /** The stretchable band, sprite pixels from the left (and from the top): the flat middle, past both round ends. */
    val stretch: Pair<Float, Float> = (margin + radius) to (size - margin - radius)

    /** Where MapLibre puts the text box (plus [TEXT_PADDING_DP]): the flat middle across, the whole height down. */
    val content: Box = Box(stretch.first, 0f, stretch.second, size.toFloat())

    /** The pill's height on screen, dp. */
    val heightDp: Float get() = size / pixelRatio

    /**
     * True when [x], [y] (sprite pixels) lies on the pill (inside [body]'s rounded
     * outline): false in the cut-off corners and in the margin.
     */
    fun onPill(x: Float, y: Float): Boolean = inRounded(body, radius, x, y)

    /** True when [x], [y] lies inside the rim (the fill). */
    fun insideRim(x: Float, y: Float): Boolean = inRounded(inner, innerRadius, x, y)

    private fun inRounded(b: Box, r: Float, x: Float, y: Float): Boolean {
        if (x < b.left || x > b.right || y < b.top || y > b.bottom) return false
        val cx = x.coerceIn(b.left + r, b.right - r)
        val cy = y.coerceIn(b.top + r, b.bottom - r)
        val dx = x - cx
        val dy = y - cy
        return dx * dx + dy * dy <= r * r
    }

    companion object {
        const val MARGIN_DP = 1f
        const val RADIUS_DP = 10f
        const val RIM_DP = 1f
        const val CENTRE_DP = 2f

        /** `icon-text-fit`: the width only, so the pill keeps its height and its round ends. */
        const val TEXT_FIT = "width"

        /**
         * `icon-text-fit-padding` (top, right, bottom, left), dp: the same on the left and
         * the right (top and bottom do not apply to a width fit). The round ends give the
         * text its room at the sides; this keeps a hair more before they start.
         */
        val TEXT_PADDING_DP: List<Float> = listOf(0f, 1f, 0f, 1f)

        /** The badge's text size (px) and MapLibre's line box for it (1.2 em, the default line height). */
        const val TEXT_SIZE = 13f
        const val LINE_BOX_DP = TEXT_SIZE * 1.2f

        /** Fill and rim colours (ARGB): white by day with a faint dark rim, dark at night with a faint light one. */
        const val DAY_FILL = 0xF7FFFFFF
        const val DAY_RIM = 0x26000000L
        const val NIGHT_FILL = 0xF21F2937
        const val NIGHT_RIM = 0x33FFFFFFL

        private val cache = HashMap<Float, BadgePill>()

        fun of(density: Float): BadgePill = synchronized(cache) { cache.getOrPut(density) { BadgePill(density) } }
    }
}
