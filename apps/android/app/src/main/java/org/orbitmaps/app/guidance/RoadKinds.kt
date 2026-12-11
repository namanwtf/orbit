package org.orbitmaps.app.guidance

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.lanes.Brunnels
import org.orbitmaps.app.lanes.RoadRun
import org.orbitmaps.app.lanes.RoadRuns
import org.orbitmaps.app.lanes.RouteLanes
import org.orbitmaps.guidance.phrasing.ManeuverKind
import org.orbitmaps.guidance.phrasing.RoadKind
import uniffi.ferrostar.Route
import kotlin.math.abs
import org.orbitmaps.guidance.phrasing.Maneuver as GManeuver

/**
 * The kind of road each maneuver of a route leads onto ([RoadKind]), so a road
 * with no name is still named: "Keep left onto the service road", "Bear right
 * up the flyover", "Keep right to stay on the expressway". Where a slip road or
 * a service road leaves an expressway beside the main carriageway, a bare "Keep
 * left" fits both roads.
 *
 * Read from the route's on-device trace ([RoadRuns]: Valhalla's `road_class`
 * and `use` per edge; [Brunnels]: bridges and tunnels), once per route when
 * its guidance is built, never per fix. The phrase uses the kind only where
 * the road has no name or number; a named road keeps its name.
 *
 * The first rule that holds wins:
 *  - [RoadKind.FLYOVER] / [RoadKind.UNDERPASS]: at a split, the route goes onto
 *    a bridge (at least [MIN_FLYOVER_M] long) or into a tunnel (at least
 *    [MIN_UNDERPASS_M]) that starts within [LOOK_AHEAD_M] after the maneuver,
 *    coming from the ground.
 *  - [RoadKind.SERVICE_ROAD]: the road taken runs alongside the main road the
 *    route is on or has just left at a split (within [MAIN_ROAD_BACK_M]): its
 *    heading over the first [LOOK_AHEAD_M] is within [PARALLEL_DEG] of the
 *    main road's. Either a service way (`highway=service`) beside a main road,
 *    or an unnamed local road (tertiary and below) beside an expressway or
 *    highway, as service roads in India are often tagged. A side street that
 *    leaves at an angle is never one.
 *  - [RoadKind.SLIP_ROAD]: a ramp (`*_link`), or a turn lane at a split, left
 *    from a road that is not one already. Not at an exit or a ramp maneuver,
 *    whose verb says it already ("Take the exit on the left").
 *  - [RoadKind.EXPRESSWAY] / [RoadKind.MAIN_ROAD]: at a split, the route goes
 *    on along the same motorway, or the same trunk or primary road.
 */
object RoadKinds {
    /** How far after the maneuver the road taken is looked at (its heading; where a bridge or tunnel starts). */
    const val LOOK_AHEAD_M = 150.0

    /** How far before the maneuver the heading of the road arrived on is measured. */
    const val APPROACH_M = 150.0

    /** A split that left the main road counts for the next maneuver within this distance. */
    const val MAIN_ROAD_BACK_M = 400.0

    /** Roads within this angle run side by side. */
    const val PARALLEL_DEG = 30.0

    /** A shorter bridge is a culvert or a canal crossing, not a flyover. */
    const val MIN_FLYOVER_M = 100.0

    /** A shorter tunnel is a passage under a single road or railway line, still an underpass, but not noise. */
    const val MIN_UNDERPASS_M = 40.0

    private val EXPRESSWAYS = setOf("motorway", "trunk")
    private val MAIN_ROADS = setOf("motorway", "trunk", "primary", "secondary")
    private val LOCAL_ROADS = setOf("tertiary", "unclassified", "residential", "service_other")
    private val LINKS = setOf("ramp", "turn_channel")

    /**
     * The kind for the maneuver ending each step of [route] (null where none applies), from its
     * trace when the trace matched the route's own line ([RoadRuns.lastIndex], [Brunnels.lastIndex]).
     */
    fun forRoute(route: Route, maneuvers: List<GManeuver>, roads: RoadRuns?, brunnels: Brunnels?): List<RoadKind?> {
        val points = route.geometry.size
        if (roads == null || roads.lastIndex != points - 1 || points < 2) return List(route.steps.size) { null }
        val line = route.geometry.map { LngLat(it.lng, it.lat) }
        return of(line, RouteLanes.stepEnds(route, points), maneuvers, roads, brunnels?.takeIf { it.lastIndex == points - 1 })
    }

    /** The road arrived on and the road taken at one maneuver. */
    private class Junction(val at: Int, val into: RoadRun, val out: RoadRun, val headingIn: Double, val headingOut: Double, val split: Boolean)

    /**
     * [of] over a route [line] whose steps end at the geometry indices [ends]; [maneuvers] are the
     * steps' maneuvers, in the same order.
     */
    fun of(line: List<LngLat>, ends: IntArray, maneuvers: List<GManeuver>, roads: RoadRuns, brunnels: Brunnels?): List<RoadKind?> {
        val cum = cumulative(line)
        val junctions = ends.indices.map { i -> junction(i, line, cum, ends, maneuvers.getOrNull(i), roads) }
        return ends.indices.map { i ->
            val j = junctions[i] ?: return@map null
            val m = maneuvers[i]
            kind(m, j, mainRoad(j, junctions.getOrNull(i - 1), cum), cum, ends[i + 1], brunnels)
        }
    }

    private fun junction(i: Int, line: List<LngLat>, cum: DoubleArray, ends: IntArray, m: GManeuver?, roads: RoadRuns): Junction? {
        if (m == null || m.kind !in ELIGIBLE) return null
        val e = ends[i]
        val next = ends.getOrNull(i + 1) ?: return null
        if (e < 1 || next <= e || cum[e] <= 0.0 || cum[next] <= cum[e]) return null
        val into = roads.at(e - 1) ?: return null
        val out = roads.at(e) ?: return null
        val headingIn = bearing(pointAlong(line, cum, cum[e] - APPROACH_M).first, line[e])
        val headingOut = bearing(line[e], pointAlong(line, cum, minOf(cum[e] + LOOK_AHEAD_M, cum[next])).first)
        return Junction(e, into, out, headingIn, headingOut, isSplit(m))
    }

    /** The main road beside the road taken at [j]: the one arrived on, or the one the split before [j] left. */
    private fun mainRoad(j: Junction, before: Junction?, cum: DoubleArray): Pair<String, Double>? {
        if (isMain(j.into)) return j.into.roadClass!! to j.headingIn
        if (before == null || !before.split || !isMain(before.into) || before.out.roadClass in EXPRESSWAYS) return null
        if (cum[j.at] - cum[before.at] > MAIN_ROAD_BACK_M) return null
        return before.into.roadClass!! to before.headingIn
    }

    private fun kind(m: GManeuver, j: Junction, main: Pair<String, Double>?, cum: DoubleArray, next: Int, brunnels: Brunnels?): RoadKind? {
        val dir = m.direction
        val ramp = m.kind == ManeuverKind.ON_RAMP || m.kind == ManeuverKind.OFF_RAMP
        val turn = (m.kind == ManeuverKind.TURN || m.kind == ManeuverKind.END_OF_ROAD) && dir != null && dir.side != 0 && !dir.isSlight
        if (j.split && brunnels != null) {
            if (rises(brunnels, bridge = true, MIN_FLYOVER_M, j.at, next, cum)) return RoadKind.FLYOVER
            if (rises(brunnels, bridge = false, MIN_UNDERPASS_M, j.at, next, cum)) return RoadKind.UNDERPASS
        }
        val out = j.out
        if ((j.split || turn) && main != null && out.roadClass !in EXPRESSWAYS && parallel(main.second, j.headingOut)) {
            val (mainClass, _) = main
            if (out.use == "service_road" && mainClass in MAIN_ROADS) return RoadKind.SERVICE_ROAD
            if (out.use == "road" && out.roadClass in LOCAL_ROADS && mainClass in EXPRESSWAYS) return RoadKind.SERVICE_ROAD
        }
        if (!ramp && j.into.use !in LINKS && dir != null && dir.side != 0) {
            if (out.use == "ramp" && (j.split || turn)) return RoadKind.SLIP_ROAD
            if (out.use == "turn_channel" && j.split) return RoadKind.SLIP_ROAD
        }
        val stays = m.kind == ManeuverKind.KEEP || (m.kind == ManeuverKind.TURN && dir?.isSlight == true)
        if (stays && j.into.use == "road" && out.use == "road" && j.into.roadClass == out.roadClass && parallel(j.headingIn, j.headingOut)) {
            when (out.roadClass) {
                "motorway" -> return RoadKind.EXPRESSWAY
                "trunk", "primary" -> return RoadKind.MAIN_ROAD
            }
        }
        return null
    }

    /**
     * The route goes onto a bridge ([bridge]) or into a tunnel of at least [minM] that starts within
     * [LOOK_AHEAD_M] after the maneuver at index [at] and before the next one at [next], from a
     * road that is not one itself.
     */
    private fun rises(b: Brunnels, bridge: Boolean, minM: Double, at: Int, next: Int, cum: DoubleArray): Boolean {
        if (b.runs.any { it.bridge == bridge && at - 1 >= it.beginIndex && at - 1 < it.endIndex }) return false
        return b.runs.any {
            it.bridge == bridge && it.beginIndex >= at && it.beginIndex < next &&
                it.endIndex < cum.size && cum[it.beginIndex] - cum[at] <= LOOK_AHEAD_M && cum[it.endIndex] - cum[it.beginIndex] >= minM
        }
    }

    private fun isMain(r: RoadRun): Boolean = r.use == "road" && r.roadClass in MAIN_ROADS

    private fun parallel(a: Double, b: Double): Boolean = abs(angleDelta(a, b)) <= PARALLEL_DEG

    /** A fork, an exit or a ramp, or a slight turn: where two roads go on side by side. */
    private fun isSplit(m: GManeuver): Boolean = when (m.kind) {
        ManeuverKind.KEEP, ManeuverKind.ON_RAMP, ManeuverKind.OFF_RAMP -> true
        ManeuverKind.TURN -> m.direction?.isSlight == true
        else -> false
    }

    /** Maneuvers whose road can be named by its kind; never a U-turn, a roundabout, a merge or an arrival. */
    private val ELIGIBLE = setOf(
        ManeuverKind.TURN, ManeuverKind.KEEP, ManeuverKind.ON_RAMP, ManeuverKind.OFF_RAMP, ManeuverKind.END_OF_ROAD,
    )
}
