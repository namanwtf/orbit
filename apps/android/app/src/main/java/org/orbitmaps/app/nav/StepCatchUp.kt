package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.haversine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Moves guidance on to the step the car is really on when Ferrostar's own step advance missed it.
 *
 * Ferrostar advances a step only after a fix has come within 30 m (straight line) of the step's
 * last point, the maneuver point. When no fix comes that close the step is never left: the route
 * geometry runs on a service road or the other carriageway 20–40 m from the one driven (dual
 * carriageways with service roads either side), a reroute was answered from where the car was a
 * second or two earlier and the car is already past the new route's first turn, or the turn was
 * driven without a good fix near it (a tunnel exit). Guidance then sits at "Turn left 0 m" (the
 * position snapped to the end of the passed step) while the car drives on along the route, and
 * every fix after that is "off the step but on the route", which shows "Rerouting…" and, once it
 * lasts, asks for a new route from a car that is on its route.
 *
 * Here each fix, before Ferrostar sees it, is compared with the next few steps. When it lies on a
 * later step, past that step's start, clearly closer to it than to the current step, within a
 * corridor tied to its accuracy, and (moving) heading the way that step goes, for
 * [requiredFixes] fixes in a row, the steps before it are passed (FerrostarCore.advanceToNextStep).
 * A fix that is still on the current step, or ambiguous between two passes of the same road (a
 * U-turn route back along the other carriageway), never moves guidance on.
 *
 * Not thread-safe: called from Ferrostar's location coroutine only.
 */
class StepCatchUp(
    /** Fixes with a worse accuracy say nothing (Ferrostar's own step advance limit). */
    private val maxAccuracyM: Double = 32.0,
    /** How far past the start of a later step the fix must project. */
    private val pastStartM: Double = 8.0,
    /** Later steps starting farther than this beyond the current step's end are not looked at. */
    private val lookAheadM: Double = 1_000.0,
    private val maxSteps: Int = 8,
    /** Fixes in a row on a later step before guidance moves on. */
    private val requiredFixes: Int = 2,
) {
    /** One position as the GPS gave it. */
    data class Probe(val position: LngLat, val accuracyM: Double?, val courseDeg: Double?, val speedMps: Double?)

    private var streak = 0
    private var stepsSeen = -1

    fun reset() {
        streak = 0
        stepsSeen = -1
    }

    /**
     * How many steps to pass before Ferrostar processes [fix], 0 for none.
     *
     * @param steps the remaining steps' geometries, the current step first.
     */
    fun onFix(steps: List<List<LngLat>>, fix: Probe): Int {
        // Ferrostar moved on by itself (or a new route): the count starts again.
        if (steps.size != stepsSeen) {
            streak = 0
            stepsSeen = steps.size
        }
        val target = laterStep(steps, fix)
        if (target == null) {
            streak = 0
            return 0
        }
        streak++
        if (streak < requiredFixes) return 0
        streak = 0
        stepsSeen = steps.size - target
        return target
    }

    /** The index (≥ 1) of the later step [fix] lies on, or null when it is on the current step or unclear. */
    fun laterStep(steps: List<List<LngLat>>, fix: Probe): Int? {
        if (steps.size < 2 || steps[0].size < 2) return null
        val acc = fix.accuracyM?.takeIf { it > 0 } ?: 0.0
        if (acc > maxAccuracyM) return null
        val current = project(steps[0], fix.position) ?: return null
        val corridor = corridorM(acc)
        val margin = marginM(acc)
        val heading = fix.courseDeg?.takeIf { (fix.speedMps ?: 0.0) >= MIN_HEADING_SPEED_MPS }
        var best: Int? = null
        var bestOffset = Double.POSITIVE_INFINITY
        var ahead = 0.0
        for (j in 1 until minOf(steps.size, maxSteps + 1)) {
            if (ahead > lookAheadM) break
            val geometry = steps[j]
            val p = project(geometry, fix.position)
            if (p != null) {
                val past = p.along >= minOf(pastStartM, p.length / 2)
                // Without a course (crawling, standing), a later step running back against the current one
                // (the way back after a U-turn through a median gap) is never taken from the position alone:
                // a fix pulled across the median would skip the U-turn before the car has made it.
                val aligned = if (heading != null) {
                    abs(angleDelta(p.bearing, heading)) <= MAX_HEADING_DIFF_DEG
                } else {
                    abs(angleDelta(p.bearing, current.bearing)) <= MAX_BACK_DIFF_DEG
                }
                if (past && aligned && p.offset <= corridor && current.offset - p.offset >= margin && p.offset < bestOffset) {
                    best = j
                    bestOffset = p.offset
                }
            }
            ahead += p?.length ?: 0.0
        }
        return best
    }

    /** Nearest point of a step to a position: how far along the step, how far off it, the step's bearing there. */
    data class StepProjection(val along: Double, val offset: Double, val bearing: Double, val length: Double)

    companion object {
        /** Below this speed the course over ground is not trusted. */
        const val MIN_HEADING_SPEED_MPS = 3.0

        /** A later step whose direction is farther than this from the course is not the one driven. */
        const val MAX_HEADING_DIFF_DEG = 50.0

        /** Without a course, a later step turned farther than this from the current one runs back along it. */
        const val MAX_BACK_DIFF_DEG = 120.0

        /** How far off a later step a fix may be and still be on it: 10 m + the accuracy, at least 15 m. */
        fun corridorM(accuracyM: Double): Double = maxOf(15.0, 10.0 + accuracyM)

        /** How much closer to the later step than to the current one the fix must be: at least 8 m, half the accuracy. */
        fun marginM(accuracyM: Double): Double = maxOf(8.0, accuracyM / 2)

        /** Nearest point of [line] to [p] (local flat metres, fine over a step's few hundred metres). */
        fun project(line: List<LngLat>, p: LngLat): StepProjection? {
            if (line.size < 2) return null
            val kx = 111_320.0 * cos(p.lat * PI / 180)
            val ky = 110_540.0
            var bestOff = Double.POSITIVE_INFINITY
            var bestAlong = 0.0
            var bestBearing = 0.0
            var acc = 0.0
            for (i in 0 until line.size - 1) {
                val a = line[i]
                val b = line[i + 1]
                val ax = (a.lon - p.lon) * kx
                val ay = (a.lat - p.lat) * ky
                val dx = (b.lon - a.lon) * kx
                val dy = (b.lat - a.lat) * ky
                val len2 = dx * dx + dy * dy
                val seg = haversine(a, b)
                val t = if (len2 > 0) (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0) else 0.0
                val off = hypot(ax + t * dx, ay + t * dy)
                if (off < bestOff && seg > 0) {
                    bestOff = off
                    bestAlong = acc + t * seg
                    bestBearing = bearing(a, b)
                }
                acc += seg
            }
            if (!bestOff.isFinite()) return null
            return StepProjection(bestAlong, bestOff, bestBearing, acc)
        }
    }
}
