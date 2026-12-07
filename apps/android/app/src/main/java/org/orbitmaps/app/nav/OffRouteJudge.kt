package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import kotlin.math.abs

/**
 * Whether a fix Ferrostar found off the route really is, before it counts towards a reroute
 * (nav/RerouteGate).
 *
 * Ferrostar decides "off the route" on the position it was given one fix earlier, against its
 * mode's distance (50 m by car), for any fix with at most 25 m accuracy. Here the latest fix is
 * checked against every step still ahead, with a corridor that is never narrower than that
 * distance and grows with the fix's accuracy ([corridorM]). A car moving the way the nearest
 * stretch of the route goes (dual carriageways, service roads beside an expressway, a GPS that
 * drifts sideways along a straight road) gets half as much again ([ALIGNED_WIDEN]) before it is
 * off. Inside the corridor the fix never counts, so nothing reroutes a car that is on its route.
 */
object OffRouteJudge {
    /** Course and route within this of each other (degrees): the car follows the road the route takes. */
    const val ALIGNED_DEG = 30.0

    /** Below this speed the course over ground says nothing. */
    const val MIN_COURSE_SPEED_MPS = 4.0

    /** The corridor's growth when the car moves along the nearest stretch of the route. */
    const val ALIGNED_WIDEN = 1.5

    /** A nearest point this close to either end of its step is at a maneuver point, not beside the road. */
    private const val STEP_END_SLACK_M = 2.0

    /** The corridor for a fix with [accuracyM]: [thresholdM], or 15 m + 1.5 × accuracy when that is wider. */
    fun corridorM(thresholdM: Double, accuracyM: Double): Double = maxOf(thresholdM, 15.0 + 1.5 * accuracyM)

    /**
     * True when [fix] lies outside the corridor of every step in [steps] (the current step first).
     * No steps or no geometry: not off (nothing to measure against).
     */
    fun isOff(steps: List<List<LngLat>>, fix: StepCatchUp.Probe, thresholdM: Double): Boolean {
        var nearest: StepCatchUp.StepProjection? = null
        for (s in steps) {
            val p = StepCatchUp.project(s, fix.position) ?: continue
            if (nearest == null || p.offset < nearest.offset) nearest = p
        }
        if (nearest == null) return false
        var corridor = corridorM(thresholdM, fix.accuracyM?.takeIf { it > 0 } ?: 0.0)
        val course = fix.courseDeg?.takeIf { (fix.speedMps ?: 0.0) >= MIN_COURSE_SPEED_MPS }
        // Beside the route, not beyond a maneuver point: a car that drove straight past its exit is
        // nearest to the exit itself and gets no extra room.
        val beside = nearest.along > STEP_END_SLACK_M && nearest.along < nearest.length - STEP_END_SLACK_M
        if (course != null && beside && abs(angleDelta(nearest.bearing, course)) <= ALIGNED_DEG) corridor *= ALIGNED_WIDEN
        return nearest.offset > corridor
    }
}
