package org.orbitmaps.app.nav

/**
 * How much of the whole trip is driven, for the trip rail, across every route the trip has had.
 *
 * A reroute, a new leg after a stop or a replan (a stop added or skipped, a new destination)
 * replaces the route, and a route only knows its own length: measured on it alone the rail
 * would start again from the bottom each time. The metres driven on the trip's earlier routes
 * ([before]) are kept and added to the current route's, so the rail shows
 * (before + driven here) / (before + this route's length): the same distance left reads the
 * same however many times the route changed. A new trip starts again from 0.
 *
 * All distances are Ferrostar's metres (`RouteInfo.length`, `HudState.remainingM`), as the
 * rail's speed runs are. Anything negative, NaN or infinite counts as 0.
 */
object TripProgress {
    /** Metres driven on this route: its length less what is left, within 0..length. */
    fun driven(length: Double, remainingM: Double): Double {
        val l = safe(length)
        return (l - safe(remainingM)).coerceIn(0.0, l)
    }

    /**
     * The metres driven on the trip's earlier routes once the current one (of [length], with
     * [remainingM] left at its last fix) is replaced. No fix on it yet ([remainingM] null): nothing added.
     */
    fun carried(before: Double, length: Double, remainingM: Double?): Double =
        safe(before) + if (remainingM == null) 0.0 else driven(length, remainingM)

    /**
     * The fraction of the trip driven, 0..1. No fix on this route yet ([remainingM] null: a new leg,
     * a skipped stop or a new destination just started) counts nothing driven on it, so the
     * earlier routes' metres still show.
     */
    fun fraction(before: Double, length: Double, remainingM: Double?): Float {
        val b = safe(before)
        val total = b + safe(length)
        if (total <= 0.0) return 0f
        return ((b + if (remainingM == null) 0.0 else driven(length, remainingM)) / total).toFloat().coerceIn(0f, 1f)
    }

    /** The rail's whole height in metres: the earlier routes, then this one. */
    fun total(before: Double, length: Double): Double = safe(before) + safe(length)

    /** Whole per cent for TalkBack ("62 percent of the trip driven"). */
    fun percent(fraction: Float): Int = if (fraction.isNaN()) 0 else (fraction.coerceIn(0f, 1f) * 100).toInt()

    private fun safe(m: Double): Double = if (m.isFinite() && m > 0.0) m else 0.0
}
