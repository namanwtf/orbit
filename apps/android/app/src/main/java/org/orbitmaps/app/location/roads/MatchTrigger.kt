package org.orbitmaps.app.location.roads

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.location.fusion.Fix
import kotlin.math.abs

/**
 * When to ask the on-device map matching ([MatchedRoads]) for the road under
 * the car: only while the position is ambiguous ([Suspicion]), never on every
 * fix. One request at a time, at most one every [minGapMs] and only after the
 * car moved [minMoveM]; once an answer agreed with the road already chosen,
 * the next waits longer ([settledGapMs], [settledMoveM]). Driven by the fixes
 * themselves: no timer, no polling loop; standing still asks nothing.
 *
 * Pure, one instance per stream.
 */
class MatchTrigger(
    private val minGapMs: Long = MIN_GAP_MS,
    private val minMoveM: Double = MIN_MOVE_M,
    private val settledGapMs: Long = SETTLED_GAP_MS,
    private val settledMoveM: Double = SETTLED_MOVE_M,
) {
    private var lastAt: Long? = null
    private var lastPos: LngLat? = null
    private var settled = false

    /** A request is out and not answered yet. */
    var inFlight: Boolean = false
        private set

    fun reset() {
        lastAt = null
        lastPos = null
        settled = false
        inFlight = false
    }

    /** Should a match be asked for now ([nowMs]) at [at], the position being [wanted] (ambiguous)? */
    fun due(nowMs: Long, at: LngLat, wanted: Boolean): Boolean {
        if (!wanted || inFlight) return false
        val t = lastAt ?: return true
        val p = lastPos ?: return true
        val gap = if (settled) settledGapMs else minGapMs
        val move = if (settled) settledMoveM else minMoveM
        return nowMs - t >= gap && haversine(p, at) >= move
    }

    /** A match was asked for at [at]. */
    fun asked(nowMs: Long, at: LngLat) {
        inFlight = true
        lastAt = nowMs
        lastPos = at
    }

    /** The answer came: [agrees] it found the road already chosen (or nothing to go on), so the next can wait. */
    fun answered(agrees: Boolean) {
        inFlight = false
        settled = agrees
    }

    companion object {
        const val MIN_GAP_MS = 4_000L
        const val MIN_MOVE_M = 25.0
        const val SETTLED_GAP_MS = 12_000L
        const val SETTLED_MOVE_M = 120.0
    }
}

/**
 * Is the car's road in doubt, so that a match is worth asking ([MatchTrigger])?
 *
 * Navigating, the route alone raises the doubt, before any other road is known:
 * the fixes sit beside the route (the smoothed sideways offset at least
 * [OFFSET_M]: a service road 10–30 m away, the far lanes of a wide road), or
 * the course leaves the route's bearing by [TURN_DEG] or more on two moving
 * fixes in a row (a slip road, a ramp up a flyover or down beside it). Once
 * known, another road within [RoadJudge.AMBIGUOUS_M] keeps it in doubt, and a
 * car judged off the route is followed until the new route comes. Without a
 * route (a free drive) any ambiguity does.
 *
 * Pure, one instance per stream.
 */
class Suspicion {
    private var smooth: Double? = null
    private var turning = 0

    fun reset() {
        smooth = null
        turning = 0
    }

    /** One fix and the judge's verdict on it; true when the road under the car is in doubt. */
    fun update(v: RoadJudge.Verdict?, fix: Fix): Boolean {
        if (v == null) return false
        val r = v.route
        if (r == null) {
            reset()
            return v.ambiguous
        }
        val s = smooth?.let { it + WEIGHT * (r.signedM - it) } ?: r.signedM
        smooth = s
        val course = fix.courseDeg
        val moving = (fix.speedMps ?: 0.0) >= TURN_MIN_SPEED_MPS && (fix.courseAccuracyDeg ?: 0.0) <= TURN_MAX_COURSE_ACC_DEG
        turning = if (course != null && moving && abs(angleDelta(r.bearing, course)) >= TURN_DEG) turning + 1 else 0
        return !v.onRoute || v.ambiguous || abs(s) >= OFFSET_M || turning >= TURN_FIXES
    }

    companion object {
        /** The fixes' smoothed offset from the route that raises the doubt (m). */
        const val OFFSET_M = 7.0

        /** Each fix's share of the smoothed offset (about the last three). */
        const val WEIGHT = 0.35

        /** A course this far from the route's bearing (degrees)... */
        const val TURN_DEG = 10.0

        /** ...on this many moving fixes in a row. */
        const val TURN_FIXES = 2
        const val TURN_MIN_SPEED_MPS = 5.0
        const val TURN_MAX_COURSE_ACC_DEG = 20.0
    }
}
