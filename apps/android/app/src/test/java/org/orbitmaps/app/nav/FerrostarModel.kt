package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import kotlin.math.PI
import kotlin.math.cos

/**
 * A plain Kotlin model of Ferrostar 0.59's navigation controller, for replaying GPS traces in
 * unit tests (its Rust core does not load on the JVM). It follows
 * `navigation_controller/mod.rs`, `step_advance/conditions.rs` and `deviation_detection.rs`:
 *
 *  - a fix is snapped to the current step only; the distance to the maneuver is the distance
 *    along that step from the snapped point to the step's end;
 *  - the deviation is checked on the state *before* the fix (the previous position against the
 *    steps then), `StaticThreshold(25 m accuracy, threshold)`: on the current step, else on a
 *    later step (off the step, on the route), else off the route;
 *  - step advance (`DistanceEntryAndExit` or `DistanceEntryAndSnappedExit`, 30 m / 5 m / 32 m):
 *    a fix within 30 m (straight line) of the step's last point arms it; then a fix more than
 *    5 m from the step line (raw), or snapped onto this step and the next 5 m past it (snapped),
 *    advances; one fix may pass several steps;
 *  - with two steps or fewer left, `DistanceToEndOfStep(25 m, 32 m)`.
 */
class FerrostarModel(steps: List<List<LngLat>>, private val snappedExit: Boolean = true, private val thresholdM: Double = 50.0) {
    sealed class Deviation {
        object None : Deviation()
        data class OffStep(val m: Double) : Deviation()
        data class OffRoute(val m: Double) : Deviation()
    }

    var steps: List<List<LngLat>> = steps
        private set
    var location: StepCatchUp.Probe? = null
        private set
    var snapped: LngLat? = null
        private set
    var deviation: Deviation = Deviation.None
        private set
    var toNextM: Double = 0.0
        private set
    var complete = false
        private set

    /** Steps passed so far on this route. */
    var passed = 0
        private set
    private var armed = false

    /** `get_initial_state`: the session starts (or a new route replaces the old one) at [at]. */
    fun start(at: StepCatchUp.Probe) {
        location = at
        snap(at)
        deviation = check(at, steps)
    }

    /** `advance_to_next_step` (FerrostarCore.advanceToNextStep): the deviation carries over. */
    fun advance() {
        if (steps.size <= 1) {
            complete = true
            steps = emptyList()
            return
        }
        steps = steps.drop(1)
        passed++
        armed = false
        location?.let { snap(it) }
    }

    /** `update_user_location`. */
    fun update(fix: StepCatchUp.Probe) {
        if (complete) return
        var guard = 0
        while (guard++ < 100) {
            if (steps.isEmpty()) {
                complete = true
                return
            }
            // On the state before this fix (Rust passes `state.trip_state()`).
            val prev = location
            val dev = if (prev != null) check(prev, steps) else Deviation.None
            location = fix
            deviation = dev
            snap(fix)
            val arriving = steps.size <= 2
            val advance = if (arriving) endOfStep(fix, 25.0) else stepCondition(fix)
            if (!advance) return
            advance()
            if (arriving || complete) return
        }
    }

    private fun stepCondition(fix: StepCatchUp.Probe): Boolean {
        val acc = fix.accuracyM ?: 0.0
        if (!armed) {
            armed = endOfStep(fix, 30.0)
            return false
        }
        if (acc > 32) return false
        return if (snappedExit) {
            val combined = ArrayList(steps[0])
            var accumulated = 0.0
            var i = 1
            while (i < steps.size) {
                combined.addAll(steps[i])
                accumulated += length(steps[i])
                i++
                if (accumulated >= 10.0) break
            }
            val p = nearestPoint(combined, fix.position)
            val d = StepCatchUp.project(steps[0], p)?.offset ?: 0.0
            d >= minOf(5.0, accumulated)
        } else {
            if (deviation is Deviation.OffRoute) return false
            (StepCatchUp.project(steps[0], fix.position)?.offset ?: 0.0) > 5.0
        }
    }

    private fun endOfStep(fix: StepCatchUp.Probe, within: Double): Boolean {
        if ((fix.accuracyM ?: 0.0) > 32) return false
        return haversine(fix.position, steps[0].last()) <= within
    }

    private fun check(at: StepCatchUp.Probe, s: List<List<LngLat>>): Deviation {
        if ((at.accuracyM ?: 0.0) > 25) return Deviation.None
        if (s.isEmpty()) return Deviation.None
        val d0 = StepCatchUp.project(s[0], at.position)?.offset ?: 0.0
        if (d0 <= thresholdM) return Deviation.None
        for (k in 1 until s.size) {
            val d = StepCatchUp.project(s[k], at.position)?.offset ?: Double.MAX_VALUE
            if (d <= thresholdM) return Deviation.OffStep(d0)
        }
        return Deviation.OffRoute(d0)
    }

    private fun snap(at: StepCatchUp.Probe) {
        val step = steps.firstOrNull() ?: return
        val p = StepCatchUp.project(step, at.position) ?: return
        snapped = nearestPoint(step, at.position)
        toNextM = (p.length - p.along).coerceAtLeast(0.0)
    }

    companion object {
        /** The nearest point of [line] to [p] (local flat metres). */
        fun nearestPoint(line: List<LngLat>, p: LngLat): LngLat {
            val kx = 111_320.0 * cos(p.lat * PI / 180)
            val ky = 110_540.0
            var best = line.first()
            var bestD = Double.MAX_VALUE
            for (i in 0 until line.size - 1) {
                val a = line[i]
                val b = line[i + 1]
                val ax = (a.lon - p.lon) * kx
                val ay = (a.lat - p.lat) * ky
                val dx = (b.lon - a.lon) * kx
                val dy = (b.lat - a.lat) * ky
                val len2 = dx * dx + dy * dy
                val t = if (len2 > 0) (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0) else 0.0
                val ex = ax + t * dx
                val ey = ay + t * dy
                val d = ex * ex + ey * ey
                if (d < bestD) {
                    bestD = d
                    best = LngLat(a.lon + (b.lon - a.lon) * t, a.lat + (b.lat - a.lat) * t)
                }
            }
            return best
        }

        fun length(line: List<LngLat>): Double = (1 until line.size).sumOf { haversine(line[it - 1], line[it]) }
    }
}
