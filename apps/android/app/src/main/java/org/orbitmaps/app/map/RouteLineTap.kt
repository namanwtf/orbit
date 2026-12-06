package org.orbitmaps.app.map

import kotlin.math.hypot

/**
 * Which route line a tap on the route preview map hit (pure, unit-tested).
 * The routes' lines come projected to screen pixels; the one whose nearest
 * segment lies within [tolerancePx] px of the finger wins. A tap where two
 * lines run together (a shared stretch of road) goes to the selected route,
 * which is drawn on top there, so it never switches the choice by surprise.
 * The glue in [MapController] projects the lines and only acts when an
 * alternative (not the selected route) is hit; a tap off every line falls
 * through to the place tap.
 */
object RouteLineTap {
    /** How close (dp) to a line a finger counts as on it: generous, the alternatives are thin. */
    const val TOLERANCE_DP = 24f

    /** Two lines nearer to each other than this (px) under the finger are the same road. */
    const val SAME_ROAD_PX = 3f

    /**
     * The index of the route hit at ([x], [y]), or null when no line is within
     * [tolerancePx] px. [lines] are the routes' points in screen px as
     * alternating x, y values, in route order; [selected] wins a tie.
     */
    fun pick(lines: List<FloatArray>, selected: Int, x: Float, y: Float, tolerancePx: Float): Int? {
        var best: Int? = null
        var bestD = Float.MAX_VALUE
        lines.forEachIndexed { i, pts ->
            val d = distance(pts, x, y)
            if (d > tolerancePx) return@forEachIndexed
            if (best == null || d < bestD) {
                best = i
                bestD = d
            }
        }
        val b = best ?: return null
        // The selected line runs along the hit one under the finger: the same road, the selected route.
        val sel = lines.getOrNull(selected)
        if (b != selected && sel != null && distance(sel, x, y) <= bestD + SAME_ROAD_PX) return selected
        return b
    }

    /** Distance (px) from ([x], [y]) to the polyline [pts] (x0, y0, x1, y1, …); infinite when it has no point. */
    fun distance(pts: FloatArray, x: Float, y: Float): Float {
        val n = pts.size / 2
        if (n == 0) return Float.POSITIVE_INFINITY
        if (n == 1) return hypot(pts[0] - x, pts[1] - y)
        var best = Float.POSITIVE_INFINITY
        for (k in 0 until n - 1) {
            val ax = pts[2 * k]
            val ay = pts[2 * k + 1]
            val bx = pts[2 * k + 2]
            val by = pts[2 * k + 3]
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 <= 0f) 0f else (((x - ax) * dx + (y - ay) * dy) / len2).coerceIn(0f, 1f)
            val d = hypot(ax + t * dx - x, ay + t * dy - y)
            if (d < best) best = d
        }
        return best
    }
}
