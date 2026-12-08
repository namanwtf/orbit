package org.orbitmaps.app.routing

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.lanes.LanePoint
import org.orbitmaps.app.lanes.RouteExtras
import org.orbitmaps.app.lanes.StepExtras
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep

/** One part of a trip as a region's router answered it: the Ferrostar route and what the answer says beyond it. */
class RoutePart(val route: Route, val extras: RouteExtras? = null)

/**
 * Joins the parts of a trip routed in different regions into one route for guidance.
 *
 * A boundary between two parts is either
 *  - a region seam ([joinSeam]): an artificial end of one part and start of the next, at a border gateway.
 *    The first part's "arrive" step and the second part's "depart" step are the same stretch of road:
 *    they become one step that keeps the second part's next maneuver (banners, voice) and the sum of
 *    both distances and times, plus the straight bridge when the two ends do not meet (the route's
 *    distance counts it too); or
 *  - a stop the user asked for: the parts are put one after the other, keeping the arrive step
 *    (as Valhalla does for a route with stops).
 *
 * Each part is the answer to a request with one destination. Pure data work over Ferrostar's route
 * model: unit-tested without the engine.
 */
object RouteStitch {
    /** Steps this short are the zero-length "arrive" step Valhalla ends a leg with. */
    private const val ZERO_STEP_M = 1.0

    /** Seam points closer than this are one point; further apart, the small gap is bridged by a segment. */
    private const val SAME_POINT_M = 0.5

    /** Joins [parts] in order; [artificial] has one entry per boundary: true at a region seam, false at a stop. */
    fun join(parts: List<RoutePart>, artificial: List<Boolean>): RoutePart {
        require(parts.isNotEmpty()) { "nothing to join" }
        require(artificial.size == parts.size - 1) { "one flag per boundary" }
        if (parts.size == 1) return parts[0]
        val steps = ArrayList<StepRec>()
        val geometry = ArrayList<GeographicCoordinate>()
        val waypoints = ArrayList<uniffi.ferrostar.Waypoint>()
        var distance = 0.0
        var country: String? = null
        var haveExtras = true
        val runs = ArrayList<org.orbitmaps.app.lanes.LaneCountRun>()
        var haveRuns = true
        val brunnels = ArrayList<org.orbitmaps.app.lanes.BrunnelRun>()
        var haveBrunnels = true
        val roads = ArrayList<org.orbitmaps.app.lanes.RoadRun>()
        var haveRoads = true
        val junctions = ArrayList<org.orbitmaps.app.lanes.JunctionLanes>()
        var haveJunctions = true
        var swBox: GeographicCoordinate? = null
        var neBox: GeographicCoordinate? = null
        for ((i, part) in parts.withIndex()) {
            val r = part.route
            val recs = r.steps.mapIndexed { j, s -> StepRec(s, part.extras?.steps?.getOrNull(j)) }
            if (part.extras == null || part.extras.steps.size != r.steps.size) haveExtras = false
            // Where this part's geometry starts in the joined one (a repeated first point is dropped).
            val dropFirst = geometry.isNotEmpty() && r.geometry.isNotEmpty() && same(geometry.last(), r.geometry.first())
            val base = geometry.size - (if (dropFirst) 1 else 0)
            geometry.addAll(if (dropFirst) r.geometry.drop(1) else r.geometry)
            distance += r.distance
            country = country ?: part.extras?.country
            part.extras?.laneCounts?.let { lc -> runs.addAll(lc.map { it.copy(beginIndex = it.beginIndex + base, endIndex = it.endIndex + base) }) } ?: run { haveRuns = false }
            // A part's bridges and tunnels count only when its trace matched its own line point for point.
            part.extras?.brunnels?.takeIf { it.lastIndex == r.geometry.size - 1 }
                ?.let { b -> brunnels.addAll(b.runs.map { it.copy(beginIndex = it.beginIndex + base, endIndex = it.endIndex + base) }) }
                ?: run { haveBrunnels = false }
            // Its roads (for the estimated speed limit) likewise.
            part.extras?.roads?.takeIf { it.lastIndex == r.geometry.size - 1 }
                ?.let { rr -> roads.addAll(rr.runs.map { it.copy(beginIndex = it.beginIndex + base, endIndex = it.endIndex + base) }) }
                ?: run { haveRoads = false }
            // And its junctions' lane counts (for estimated lanes at a split).
            part.extras?.junctions?.takeIf { it.lastIndex == r.geometry.size - 1 }
                ?.let { jj -> junctions.addAll(jj.nodes.map { it.copy(index = it.index + base) }) }
                ?: run { haveJunctions = false }
            val shifted = if (base == 0) recs else recs.map { it.shifted(base) }
            if (i == 0) {
                steps.addAll(shifted)
            } else if (artificial[i - 1]) {
                // The bridge over a gap between the two parts' ends is driven too.
                distance += seam(steps, shifted.toMutableList())
            } else {
                steps.addAll(shifted)
            }
            // Waypoints: a part's list may start with its own origin; the previous part's last waypoint is its end.
            val own = r.waypoints
            val skip = (own.size - 1).coerceAtLeast(0)
            if (i == 0) waypoints.addAll(own) else {
                if (artificial[i - 1] && waypoints.isNotEmpty()) waypoints.removeAt(waypoints.lastIndex)
                waypoints.addAll(own.drop(skip))
            }
            val sw = r.bbox.sw
            val ne = r.bbox.ne
            swBox = GeographicCoordinate(minOf(swBox?.lat ?: sw.lat, sw.lat), minOf(swBox?.lng ?: sw.lng, sw.lng))
            neBox = GeographicCoordinate(maxOf(neBox?.lat ?: ne.lat, ne.lat), maxOf(neBox?.lng ?: ne.lng, ne.lng))
        }
        val route = Route(geometry, BoundingBox(swBox!!, neBox!!), distance, waypoints, steps.map { it.step })
        val extras = if (haveExtras) {
            RouteExtras(
                steps.map { it.extra ?: EMPTY_EXTRA }, country, null, runs.takeIf { haveRuns && it.isNotEmpty() },
                org.orbitmaps.app.lanes.Brunnels(brunnels, geometry.size - 1).takeIf { haveBrunnels },
                org.orbitmaps.app.lanes.RoadRuns(roads, geometry.size - 1).takeIf { haveRoads },
                org.orbitmaps.app.lanes.JunctionLaneCounts(junctions, geometry.size - 1).takeIf { haveJunctions },
            )
        } else {
            null
        }
        return RoutePart(route, extras)
    }

    private val EMPTY_EXTRA = StepExtras(emptyList(), null, null, null)

    /** A step with the extras that belong to it (null when the answer had none). */
    private class StepRec(val step: RouteStep, val extra: StepExtras?) {
        /** The same step in a route whose geometry has [by] more points before this part's. */
        fun shifted(by: Int): StepRec =
            StepRec(step, extra?.let { e -> StepExtras(e.lanePoints.map { LanePoint(it.geometryIndex + by, it.lanes) }, e.destinations, e.exits, e.ref) })
    }

    /**
     * Appends [next] (the steps of the part after the seam) to [steps] (the part before it), merging the seam.
     * Returns the metres of the gap bridged between the two parts' ends (0 when they meet).
     */
    private fun seam(steps: MutableList<StepRec>, next: MutableList<StepRec>): Double {
        // The part before ends with its arrive at the gateway: drop the zero-length arrive step(s) after the last real one.
        while (steps.size > 1 && isZeroArrive(steps.last().step)) steps.removeAt(steps.lastIndex)
        // The part after may open with a zero-length step (its origin on a junction): the real one follows.
        while (next.size > 1 && next.first().step.distance < ZERO_STEP_M) next.removeAt(0)
        if (steps.isEmpty() || next.isEmpty()) {
            steps.addAll(next)
            return 0.0
        }
        val last = steps.removeAt(steps.lastIndex)
        val (merged, gap) = merge(last, next.removeAt(0))
        steps.add(merged)
        steps.addAll(next)
        return gap
    }

    /** Metres between [a] and [b] when they are not one point ([same]), else 0. */
    private fun gapM(a: GeographicCoordinate?, b: GeographicCoordinate?): Double {
        if (a == null || b == null || same(a, b)) return 0.0
        return haversine(LngLat(a.lng, a.lat), LngLat(b.lng, b.lat))
    }

    private fun isZeroArrive(s: RouteStep): Boolean {
        if (s.distance >= ZERO_STEP_M) return false
        val first = s.visualInstructions.firstOrNull()?.primaryContent?.maneuverType
        return first == null || first == ManeuverType.ARRIVE || s.geometry.size <= 2
    }

    /**
     * [a] (the road up to the gateway, whose instructions announce the arrival there) and [b] (the road
     * from the gateway to the next maneuver) as one step: the instructions, road name, exit and roundabout
     * data of [b], the geometry, distance and time of both, and of the straight bridge over a gap between
     * them (timed at the speed [a] ended with). Also returns the bridge's metres.
     */
    private fun merge(a: StepRec, b: StepRec): Pair<StepRec, Double> {
        val s1 = a.step
        val s2 = b.step
        val drop = s1.geometry.isNotEmpty() && s2.geometry.isNotEmpty() && same(s1.geometry.last(), s2.geometry.first())
        val geometry = s1.geometry + (if (drop) s2.geometry.drop(1) else s2.geometry)
        val gap = gapM(s1.geometry.lastOrNull(), s2.geometry.firstOrNull())
        val speed = when {
            s1.duration > 0 && s1.distance > 0 -> s1.distance / s1.duration
            s2.duration > 0 && s2.distance > 0 -> s2.distance / s2.duration
            else -> 0.0
        }
        val gapS = if (speed > 0) gap / speed else 0.0
        // One annotation per segment: a gap between the two parts is a segment too, at the speed it ended with.
        val an1 = s1.annotations.orEmpty()
        val an2 = s2.annotations.orEmpty()
        val annotations = if (s1.annotations == null && s2.annotations == null) {
            null
        } else if (an1.isEmpty() && an2.isEmpty()) {
            emptyList()
        } else {
            val bridge = if (!drop && s1.geometry.isNotEmpty() && s2.geometry.isNotEmpty()) listOfNotNull(an1.lastOrNull() ?: an2.firstOrNull()) else emptyList()
            an1 + bridge + an2
        }
        val step = RouteStep(
            geometry = geometry,
            distance = s1.distance + gap + s2.distance,
            duration = s1.duration + gapS + s2.duration,
            roadName = s2.roadName ?: s1.roadName,
            exits = s2.exits,
            instruction = s2.instruction,
            visualInstructions = s2.visualInstructions,
            spokenInstructions = s2.spokenInstructions,
            annotations = annotations,
            incidents = s1.incidents + s2.incidents,
            drivingSide = s2.drivingSide,
            roundaboutExitNumber = s2.roundaboutExitNumber,
        )
        val e1 = a.extra
        val e2 = b.extra
        val extra = if (e1 == null && e2 == null) {
            null
        } else {
            // Both parts' lane points are already placed on the joined geometry ([StepRec.shifted]).
            StepExtras(
                lanePoints = e1?.lanePoints.orEmpty() + e2?.lanePoints.orEmpty(),
                destinations = e2?.destinations ?: e1?.destinations,
                exits = e2?.exits ?: e1?.exits,
                ref = e2?.ref ?: e1?.ref,
            )
        }
        return StepRec(step, extra) to gap
    }

    private fun same(a: GeographicCoordinate, b: GeographicCoordinate): Boolean =
        haversine(LngLat(a.lng, a.lat), LngLat(b.lng, b.lat)) < SAME_POINT_M

    /** Seconds the route's steps take. */
    fun durationOf(route: Route): Double = route.steps.sumOf { it.duration }
}
