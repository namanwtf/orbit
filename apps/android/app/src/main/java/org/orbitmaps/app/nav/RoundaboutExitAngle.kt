package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.haversine
import uniffi.ferrostar.RouteStep

/**
 * The real angle of a roundabout's exit, from the route's own line: the heading the car arrives
 * with (the last [WINDOW_M] of the step driving up to the roundabout) against the heading it
 * leaves with (the first [WINDOW_M] of the step that starts at the exit taken). The router's
 * modifier only says "slight right" or "left"; the line says where the exit really is, so the
 * turn card draws the exit at its angle.
 */
object RoundaboutExitAngle {
    /** How much of each line is read. */
    const val WINDOW_M = 25.0

    /** Shorter than this, a line does not give a heading. */
    const val MIN_M = 5.0

    /**
     * The exit's angle from straight on, in degrees (-180..180, right positive), or null when either
     * line is too short. [before] ends at the roundabout's entry, [after] starts at its exit.
     */
    fun angle(before: List<LngLat>, after: List<LngLat>): Double? {
        val inHeading = heading(before.asReversed(), reverse = true) ?: return null
        val outHeading = heading(after, reverse = false) ?: return null
        return angleDelta(inHeading, outHeading)
    }

    /** The exit's angle for the steps around a roundabout (see [angle]); null when one is missing. */
    fun of(current: RouteStep?, afterExit: RouteStep?): Double? {
        if (current == null || afterExit == null) return null
        return angle(current.geometry.map { LngLat(it.lng, it.lat) }, afterExit.geometry.map { LngLat(it.lng, it.lat) })
    }

    /**
     * The heading over the first [WINDOW_M] of [pts] from its first point; when [reverse], [pts] runs
     * backwards from the end of a line, and the heading is the one driven towards that end.
     */
    private fun heading(pts: List<LngLat>, reverse: Boolean): Double? {
        if (pts.size < 2) return null
        val start = pts.first()
        var run = 0.0
        var far = start
        for (k in 1 until pts.size) {
            run += haversine(pts[k - 1], pts[k])
            far = pts[k]
            if (run >= WINDOW_M) break
        }
        if (run < MIN_M) return null
        return if (reverse) bearing(far, start) else bearing(start, far)
    }
}
