package org.orbitmaps.app.ui

import kotlin.math.abs

/**
 * Camera padding for the route overview (and "show this place" on the road
 * ahead): the route is fitted into the map area the HUD really leaves free
 * ([HudFrame.free]: under the turn card, above the trip sheet, left of the
 * rail), however tall those panels are. Each side used to be capped at 40 %
 * of the map, so a tall turn card with the taller overview sheet under it
 * framed part of the route underneath them.
 *
 * Only when the panels leave less than [minSpan] along an axis is the window
 * grown to that span, taking the room from both panels' sides in proportion
 * to their size, so the camera always has a sane area to fit into.
 *
 * Plain math, computed when the overview is asked for and again when the
 * panels' free area moves by more than [MOVE_DP] (and has settled for
 * [SETTLE_MS]); never per frame.
 */
object OverviewPadding {
    /** The least share of the map's width or height the route is fitted into. */
    const val MIN_SHARE = 0.15f

    /** And never less than this (dp), on any phone. */
    const val MIN_DP = 96f

    /** A change of the free area smaller than this on every edge (dp) is not worth a new fit. */
    const val MOVE_DP = 8f

    /** The free area is fitted again once it has stayed put this long (a panel springing open). */
    const val SETTLE_MS = 300L

    /** The least span (px) along an axis of [dim] px, with [dp] px per dp. */
    fun minSpan(dim: Float, dp: Float): Float = maxOf(MIN_DP * dp, dim * MIN_SHARE).coerceAtMost(dim.coerceAtLeast(0f))

    /**
     * Padding (left, top, right, bottom px) for a map of [mapW] x [mapH] px that keeps the camera
     * inside [free] (in the HUD's coordinates, whose origin is at [originX], [originY] on the map),
     * [inset] px in from its edges. Without a laid-out HUD ([free] null): the old fixed bands.
     */
    fun of(free: Slot?, originX: Float, originY: Float, mapW: Float, mapH: Float, inset: Float, dp: Float): IntArray {
        if (free == null) return intArrayOf(inset.toInt(), (mapH * 0.3f).toInt(), inset.toInt(), (mapH * 0.2f).toInt())
        val (l, r) = axis(originX + free.x + inset, mapW - (originX + free.right) + inset, mapW, minSpan(mapW, dp))
        val (t, b) = axis(originY + free.y + inset, mapH - (originY + free.bottom) + inset, mapH, minSpan(mapH, dp))
        return intArrayOf(l.toInt(), t.toInt(), r.toInt(), b.toInt())
    }

    /**
     * The two paddings [lo] and [hi] of an axis of [dim] px, each at least 0, cut back in proportion
     * to their size where they would leave less than [min] px between them.
     */
    fun axis(lo: Float, hi: Float, dim: Float, min: Float): Pair<Float, Float> {
        val a = lo.coerceAtLeast(0f)
        val b = hi.coerceAtLeast(0f)
        val total = a + b
        val short = min - (dim - total)
        if (short <= 0f || total <= 0f) return a to b
        val keep = ((total - short) / total).coerceIn(0f, 1f)
        return a * keep to b * keep
    }

    /** Whether the free area moved enough ([MOVE_DP]) since [fitted] to fit the overview again. */
    fun moved(fitted: Slot?, now: Slot?, dp: Float): Boolean {
        if (fitted == null || now == null) return fitted != now
        val m = MOVE_DP * dp
        return abs(fitted.x - now.x) > m || abs(fitted.y - now.y) > m || abs(fitted.right - now.right) > m || abs(fitted.bottom - now.bottom) > m
    }
}
