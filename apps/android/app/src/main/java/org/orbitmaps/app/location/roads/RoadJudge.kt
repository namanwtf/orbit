package org.orbitmaps.app.location.roads

import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.location.fusion.Fix
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

/**
 * Which of a few roads side by side the car is on: a main road or its service
 * road 10–30 m away, a flyover or the road under it. Weighs the evidence of the
 * last [maxFixes] fixes (at most [maxAgeMs]), never one fix alone:
 *
 *  - **distance** of each fix from each road, against its accuracy (at least
 *    [MIN_SIGMA_M], so an over-confident fix in a street canyon is not believed
 *    to the metre);
 *  - **course** against each road's bearing at the fix, when the car moves and
 *    the course is good: a slip road or a ramp leaves at an angle, a crossing
 *    road (under a flyover) runs across;
 *  - **speed**: a sustained 70 km/h and more does not happen on a service road
 *    or a residential street ([RoadPart.slow]);
 *  - **continuity**, which matters most. Each candidate is a connected path in
 *    the direction of travel ([RoadPath]): the route, or the road graph's own
 *    match of the last fixes. Two paths that were together where the window of
 *    fixes starts ([JOIN_M]) part at a real junction (a slip road, a ramp), and
 *    the car may have taken it: that needs [SWITCH_JOINED] more evidence than
 *    staying. Two paths apart all along can only be swapped by a jump sideways
 *    through the middle of a block, which a car cannot do: that needs
 *    [SWITCH_JUMP] and the fixes on average most of the way across
 *    ([JUMP_SHARE]), an overwhelming case (the junction long out of sight);
 *  - **lateral trend**: where two paths part within the window, the fixes must
 *    really have moved sideways towards the other road ([TREND_MIN_M], half the
 *    distance between the roads), not sat at the same offset all along. A GPS
 *    that puts the car between the roads for the whole way (the fixes biased
 *    10 m to one side before the junction as after it) is not the car taking
 *    the slip road.
 *
 * While navigating, leaving the route costs [leaveRoute] more: the driver is
 * taken to follow it unless the fixes say otherwise. GPS altitude is not used
 * at all: it is far too poor to tell a deck from the road below.
 *
 * A flyover over the route: the deck and the road under it lie on top of each
 * other on the map, so distance says nothing there; what decides is where the
 * paths parted (the ramp, by course and sideways move) and, for a crossing
 * road, the course. That evidence stays in the window while the car is on the
 * deck, and once it is gone the road already chosen is kept (the paths fit
 * the fixes alike).
 *
 * Cheap: per fix, one projection per candidate (at most [MAX_PATHS] besides
 * the route), the sums over the window are kept. Pure, one instance per
 * stream, not thread-safe.
 */
class RoadJudge(
    private val maxFixes: Int = WINDOW_FIXES,
    private val maxAgeMs: Long = WINDOW_MS,
    /** Extra evidence to leave the route for another road (navigating); 0 outside navigation. */
    private val leaveRoute: Double = LEAVE_ROUTE,
) {
    /**
     * The road the car is judged on after one fix.
     *
     * @property measure where the fix lies against [path].
     * @property fixes how many fixes in a row [path] has been chosen (1 on the fix that chose it).
     * @property sinceMs the time of the fix that chose it.
     * @property route the fix against the route, when there is one.
     * @property routeApartM how far the route lies from the car's point on [path] (0 on the route, null without one).
     * @property ambiguous another candidate lies within [AMBIGUOUS_M] of the fix: worth matching again.
     */
    data class Verdict(
        val path: RoadPath,
        val measure: Measure,
        val fixes: Int,
        val sinceMs: Long,
        val route: Measure?,
        val routeApartM: Double?,
        val ambiguous: Boolean,
        /** The route, when there is one. */
        val routePath: RoadPath? = null,
    ) {
        /** The part of the route beside the car, when there is a route and it describes one. */
        val routePart: RoadPart? get() = route?.let { routePath?.partAt(it.along) }

        val onRoute: Boolean get() = path.onRoute

        /** The part of the chosen road at the car (name, class, bridge), when known. */
        val part: RoadPart? get() = path.partAt(measure.along)
    }

    /** What an offered path turned out to be: the road already chosen ([agrees]), another known one, or a new one. */
    data class Offer(val id: String, val agrees: Boolean, val added: Boolean)

    private class Track(val id: String, val path: RoadPath) {
        val measures = ArrayDeque<Measure?>()
        val costs = ArrayDeque<Double>()
        var sum = 0.0
        var lastAlong: Double? = null

        fun push(m: Measure?, c: Double) {
            measures.addLast(m)
            costs.addLast(c)
            sum += c
            if (m != null) lastAlong = m.along
        }

        fun dropFirst() {
            measures.removeFirst()
            sum -= costs.removeFirst()
        }
    }

    private val fixes = ArrayDeque<Fix>()
    private val tracks = LinkedHashMap<String, Track>()
    private var chosen: String? = null
    private var chosenFixes = 0
    private var chosenSince = 0L
    private var seq = 0

    /** The route given to [setRoute], if any. */
    val route: RoadPath? get() = tracks[RoadPath.ROUTE_ID]?.path

    /** The fixes the evidence is weighed over, oldest first (what a match is asked for). */
    val window: List<Fix> get() = fixes.toList()

    /** The road chosen at the last fix (or the first offered, before any fix). */
    val chosenPath: RoadPath? get() = tracks[chosen]?.path

    /** The candidates besides the route. */
    val others: List<RoadPath> get() = tracks.values.filter { !it.path.onRoute }.map { it.path }

    fun reset() {
        fixes.clear()
        tracks.clear()
        chosen = null
        chosenFixes = 0
        chosenSince = 0L
    }

    /**
     * The route being navigated, null for none (a free drive). A different route (a reroute, a new
     * trip) starts afresh: what the fixes said against the old one says nothing about the new one.
     */
    fun setRoute(path: RoadPath?) {
        if (route === path) return
        reset()
        if (path != null) {
            require(path.onRoute) { "the route path must be marked onRoute" }
            tracks[RoadPath.ROUTE_ID] = Track(RoadPath.ROUTE_ID, path)
            chosen = RoadPath.ROUTE_ID
        }
    }

    /**
     * A path from the map matching. The same road as one already known (every point of it within
     * [SAME_M] of that one) refreshes it (the route never changes); else it is a new candidate.
     */
    fun offer(path: RoadPath): Offer {
        for ((id, t) in tracks) {
            if (!sameRoad(path, t)) continue
            // The route stays as it is; another road takes the newer, longer geometry.
            if (!t.path.onRoute && !path.onRoute) tracks[id] = rebuilt(id, path)
            return Offer(id, agrees = id == chosen, added = false)
        }
        val id = "m${++seq}"
        tracks[id] = rebuilt(id, if (path.onRoute) RoadPath(path.id, path.line, false, path.parts) else path)
        if (chosen == null) {
            chosen = id
            chosenFixes = 0
            chosenSince = fixes.lastOrNull()?.timeMs ?: 0L
        }
        trimPaths()
        return Offer(id, agrees = id == chosen, added = true)
    }

    /**
     * One fix: weighed against every candidate, the road chosen. [near] is where along the route
     * to look first (Ferrostar's progress) while the judge has no position on it yet. Null when
     * there is no candidate at all. A fix of a car standing still ([MIN_SPEED_MPS]) adds nothing:
     * its noise would pile up while nothing moves, so the last verdict is repeated.
     */
    fun onFix(fix: Fix, near: Double? = null): Verdict? {
        if (tracks.isEmpty()) return null
        val still = fix.speedMps?.let { it < MIN_SPEED_MPS } == true
        if (!still || fixes.isEmpty()) {
            fixes.addLast(fix)
            for (t in tracks.values) {
                val hint = t.lastAlong ?: if (t.path.onRoute) near else null
                val m = t.path.measure(fix.position, hint, WINDOW_M)
                t.push(m, cost(m, fix, m?.let { t.path.partAt(it.along) }))
            }
            while (fixes.size > maxFixes || (fixes.size > 1 && fix.timeMs - fixes.first().timeMs > maxAgeMs)) {
                fixes.removeFirst()
                for (t in tracks.values) t.dropFirst()
            }
            dropFarPaths()
            decide(fix)
        }
        return verdict()
    }

    private fun verdict(): Verdict? {
        val t = tracks[chosen] ?: return null
        val m = t.measures.lastOrNull() ?: return null
        val r = tracks[RoadPath.ROUTE_ID]?.measures?.lastOrNull()
        val apart = when {
            t.path.onRoute -> 0.0
            r != null -> haversine(m.point, r.point)
            else -> null
        }
        val ambiguous = tracks.values.any { o -> o !== t && (o.measures.lastOrNull()?.offsetM ?: Double.MAX_VALUE) <= AMBIGUOUS_M }
        return Verdict(t.path, m, chosenFixes, chosenSince, r, apart, ambiguous, route)
    }

    private fun score(t: Track): Double = t.sum + if (!t.path.onRoute && tracks.containsKey(RoadPath.ROUTE_ID)) leaveRoute else 0.0

    private fun decide(fix: Fix) {
        val cur = tracks[chosen] ?: tracks.values.first().also { choose(it, fix) }
        var best = cur
        for (t in tracks.values) if (score(t) < score(best)) best = t
        if (best !== cur && switches(best, cur)) choose(best, fix)
        chosenFixes++
    }

    private fun choose(t: Track, fix: Fix) {
        chosen = t.id
        chosenFixes = 0
        chosenSince = fix.timeMs
    }

    /** Does the evidence take the car from [cur] onto [best] (see the class comment)? */
    private fun switches(best: Track, cur: Track): Boolean {
        val lead = score(cur) - score(best)
        val start = firstShared(best, cur)
        val joined = start != null && start == firstMeasured(best, cur)
        if (lead <= if (joined) SWITCH_JOINED else SWITCH_JUMP) return false
        // The latest fix must not favour the road the car is leaving: a switch on old evidence only is none.
        if (best.costs.last() > cur.costs.last() + LATEST_SLACK) return false
        val bm = best.measures.last() ?: return false
        val cm = cur.measures.last() ?: return true
        val apart = haversine(bm.point, cm.point)
        if (apart < TREND_APART_M) return true
        if (!joined) return towards(cur, cm, bm) >= JUMP_SHARE * apart
        return trend(best, cur, cm, bm) >= max(TREND_MIN_M, TREND_SHARE * apart)
    }

    /** The fixes' mean offset from [cur] over the window towards the side [bm] lies on (m). */
    private fun towards(cur: Track, cm: Measure, bm: Measure): Double {
        val side = sign(RoadPath.lateral(cm.point, cm.bearing, bm.point))
        var sum = 0.0
        var n = 0
        for (m in cur.measures) {
            if (m == null) continue
            sum += m.signedM
            n++
        }
        return if (n == 0) 0.0 else sum / n * side
    }

    /**
     * How far the fixes moved sideways from [cur] towards [best] (m): the mean offset from [cur] of the last
     * [TREND_FIXES] fixes, less that of the fixes from the window's start while the two paths were together.
     */
    private fun trend(best: Track, cur: Track, cm: Measure, bm: Measure): Double {
        val side = sign(RoadPath.lateral(cm.point, cm.bearing, bm.point))
        if (side == 0.0) return 0.0
        val n = cur.measures.size
        var sharedSum = 0.0
        var sharedN = 0
        for (i in 0 until n) {
            val a = best.measures[i] ?: continue
            val b = cur.measures[i] ?: continue
            if (haversine(a.point, b.point) > JOIN_M) break
            sharedSum += b.signedM
            sharedN++
        }
        if (sharedN == 0) return 0.0
        var lateSum = 0.0
        var lateN = 0
        for (i in (n - TREND_FIXES).coerceAtLeast(sharedN) until n) {
            val b = cur.measures[i] ?: continue
            lateSum += b.signedM
            lateN++
        }
        if (lateN == 0) return 0.0
        return (lateSum / lateN - sharedSum / sharedN) * side
    }

    private fun firstMeasured(a: Track, b: Track): Int? = a.measures.indices.firstOrNull { a.measures[it] != null && b.measures[it] != null }

    /** The first fix in the window both paths place within [JOIN_M] of each other. */
    private fun firstShared(a: Track, b: Track): Int? = a.measures.indices.firstOrNull { i ->
        val x = a.measures[i]
        val y = b.measures[i]
        x != null && y != null && haversine(x.point, y.point) <= JOIN_M
    }

    /** Does [path] run along [t]'s road all the way: a point every [SAME_STEP_M] within [SAME_M] of it? */
    private fun sameRoad(path: RoadPath, t: Track): Boolean {
        val near = t.lastAlong
        var d = 0.0
        while (true) {
            val at = d.coerceAtMost(path.length)
            val m = t.path.measure(path.line.pointAt(at), near, SAME_WINDOW_M) ?: return false
            if (m.offsetM > SAME_M) return false
            if (at >= path.length) return true
            d += SAME_STEP_M
        }
    }

    /** A candidate (not the route, not the chosen road) the car is now far from is dropped. */
    private fun dropFarPaths() {
        val it = tracks.entries.iterator()
        while (it.hasNext()) {
            val (id, t) = it.next()
            if (t.path.onRoute || id == chosen) continue
            val m = t.measures.lastOrNull()
            if (m == null || m.offsetM > DROP_M) it.remove()
        }
    }

    /** At most [MAX_PATHS] candidates besides the route: the worst-fitting one not chosen goes. */
    private fun trimPaths() {
        while (tracks.values.count { !it.path.onRoute } > MAX_PATHS) {
            val worst = tracks.entries.filter { !it.value.path.onRoute && it.key != chosen }.maxByOrNull { it.value.sum } ?: return
            tracks.remove(worst.key)
        }
    }

    /** A track for [path] with the window's fixes weighed against it. */
    private fun rebuilt(id: String, path: RoadPath): Track {
        val t = Track(id, path)
        for (f in fixes) {
            val m = path.measure(f.position, t.lastAlong, WINDOW_M)
            t.push(m, cost(m, f, m?.let { path.partAt(it.along) }))
        }
        return t
    }

    companion object {
        /** The fixes weighed: at most this many (a fix a second: half a minute)... */
        const val WINDOW_FIXES = 30

        /** ...over at most this long. */
        const val WINDOW_MS = 45_000L

        /** Leaving the route needs this much more evidence while navigating (a log-likelihood, about 1 in 7). */
        const val LEAVE_ROUTE = 2.0

        /** Evidence (log-likelihood) to take a road that parted from the current one within the window. */
        const val SWITCH_JOINED = 3.0

        /** Evidence to take a road never together with the current one in the window: a jump sideways... */
        const val SWITCH_JUMP = 16.0

        /** ...with the fixes, on average over the window, this share of the way across to it (clearly on it, not between). */
        const val JUMP_SHARE = 0.75

        /** Two paths this close at a fix are the same road there. */
        const val JOIN_M = 8.0

        /** The lateral trend is asked only of roads at least this far apart (not a deck over its road). */
        const val TREND_APART_M = 8.0

        /** The fixes must have moved at least this far towards the other road... */
        const val TREND_MIN_M = 6.0

        /** ...and at least this share of the distance between the roads. */
        const val TREND_SHARE = 0.5

        /** The last fixes whose offset gives where the car is now, for the trend. */
        const val TREND_FIXES = 3

        /** The latest fix may favour the road being left by at most this much. */
        const val LATEST_SLACK = 0.5

        /** Another road within this of the fix makes the position ambiguous. */
        const val AMBIGUOUS_M = 40.0

        /** A candidate this far from the latest fix is dropped. */
        const val DROP_M = 80.0

        /** Candidates besides the route. */
        const val MAX_PATHS = 3

        /** An offered path with every point (one every [SAME_STEP_M]) within this of a known one is that road. */
        const val SAME_M = 6.0
        const val SAME_STEP_M = 20.0
        private const val SAME_WINDOW_M = 1_000.0

        /** Below this (m/s, Doppler) the car stands still: the fix adds no evidence. */
        const val MIN_SPEED_MPS = 1.0

        /** The distance evidence uses the fix's accuracy, but at least this (m) and at most [MAX_SIGMA_M]. */
        const val MIN_SIGMA_M = 8.0
        const val MAX_SIGMA_M = 25.0
        const val DEFAULT_ACCURACY_M = 15.0

        /** No fix weighs more than this against a road by distance, or by course: one stray fix never decides. */
        const val DISTANCE_CAP = 12.0
        const val COURSE_CAP = 8.0

        /** The course is evidence from this speed, with at most this course accuracy. */
        const val COURSE_MIN_SPEED_MPS = 4.0
        const val COURSE_MAX_ACCURACY_DEG = 25.0

        /** The course's error (degrees) when the fix gives none, and the least taken. */
        const val COURSE_SIGMA_DEG = 10.0
        const val MIN_COURSE_SIGMA_DEG = 6.0

        /** 70 km/h: faster than this on a slow road ([RoadPart.slow]) costs [FAST_ON_SLOW] each fix. */
        const val FAST_MPS = 70 / 3.6
        const val FAST_ON_SLOW = 0.7

        /** A fix no path could measure. */
        const val MISS_COST = DISTANCE_CAP

        /** The along-route search window around the last position on a long path. */
        private const val WINDOW_M = 400.0

        /**
         * What a fix costs a road (a negative log-likelihood, up to constants): its distance against its
         * accuracy, its course against the road's bearing, its speed against the kind of road.
         */
        fun cost(m: Measure?, fix: Fix, part: RoadPart?): Double {
            if (m == null) return MISS_COST
            val sigma = (fix.accuracyM?.takeIf { it > 0 } ?: DEFAULT_ACCURACY_M).coerceIn(MIN_SIGMA_M, MAX_SIGMA_M)
            val z = m.offsetM / sigma
            var c = min(z * z / 2, DISTANCE_CAP)
            val speed = fix.speedMps ?: 0.0
            val course = fix.courseDeg
            val courseAcc = fix.courseAccuracyDeg
            if (course != null && speed >= COURSE_MIN_SPEED_MPS && (courseAcc ?: 0.0) <= COURSE_MAX_ACCURACY_DEG) {
                val s = max(courseAcc ?: COURSE_SIGMA_DEG, MIN_COURSE_SIGMA_DEG)
                val d = angleDelta(m.bearing, course) / s
                c += min(d * d / 2, COURSE_CAP)
            }
            if (part?.slow == true && speed >= FAST_MPS) c += FAST_ON_SLOW
            return c
        }
    }
}
