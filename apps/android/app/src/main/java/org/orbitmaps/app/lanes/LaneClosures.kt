package org.orbitmaps.app.lanes

import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RoadFeatures
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.geo.projectOnLine
import org.orbitmaps.app.nav.Lane
import org.orbitmaps.app.packs.Polyline
import uniffi.ferrostar.Route
import java.util.IdentityHashMap

/** Why a private car may not use a lane (the letters of the pack's `lane_closed` rows). */
enum class LaneRestriction(val letter: Char, val words: String) {
    /** `access`/`vehicle`/`motor_vehicle`/`motorcar:lanes` = no, private, delivery… */
    NO_ACCESS('x', "closed lane"),

    /** `bus:lanes` / `psv:lanes` = designated, cars not explicitly allowed. */
    BUS('b', "closed lane, bus only"),

    /** `hov:lanes` = designated (Orbit assumes a lone driver). */
    HOV('h', "closed lane, car-pool only"),
    ;

    companion object {
        fun of(c: Char): LaneRestriction? = entries.firstOrNull { it.letter == c }
    }
}

/**
 * One way with lanes a car may not use, from a pack's features index row
 * (`["lane_closed", lon, lat, "", "lanes=--b;line=…"]`, built by
 * infra/scripts/build_features_index.py from OSM `access:lanes`,
 * `bus:lanes`, `psv:lanes`, `hov:lanes` and friends): per lane, left to
 * right as the driver sees them, null when open; [line] in the direction
 * of travel.
 */
class LaneAccessWay(val lanes: List<LaneRestriction?>, val line: List<LngLat>) {
    val cum: DoubleArray = cumulative(line)
    val west = line.minOf { it.lon }
    val east = line.maxOf { it.lon }
    val south = line.minOf { it.lat }
    val north = line.maxOf { it.lat }

    companion object {
        const val KIND = "lane_closed"

        /** The way of a `lane_closed` row, or null for another kind or a row this app cannot read. */
        fun parse(f: RoadFeature): LaneAccessWay? {
            if (f.kind != KIND) return null
            val fields = f.extra.split(';').mapNotNull { p -> p.indexOf('=').takeIf { it > 0 }?.let { p.substring(0, it) to p.substring(it + 1) } }.toMap()
            val letters = fields["lanes"] ?: return null
            val lanes = letters.map { c -> if (c == '-') null else LaneRestriction.of(c) ?: return null }
            if (lanes.size < 2 || lanes.all { it == null }) return null
            val xy = runCatching { Polyline.decode(fields["line"] ?: return null, 5) }.getOrNull() ?: return null
            val line = (0 until xy.size / 2).map { LngLat(xy[2 * it], xy[2 * it + 1]) }
            if (line.size < 2) return null
            return LaneAccessWay(lanes, line)
        }
    }
}

/**
 * Which lanes at each maneuver of a route a car may not use, from the
 * pack's `lane_closed` rows. Valhalla's answer has no lane access: its
 * `valid` only says whether a lane leads where the route goes, so a bus
 * lane that turns right is "valid" for a right turn. This fills that gap
 * from the same OSM data, offline.
 *
 * A row counts for the maneuver at the end of step `i` only when the route
 * drives along that way into the maneuver point (both the point and the
 * route [APPROACH_M] before it lie within [MATCH_M] of the way, the way runs
 * the same direction, its bearing within [BEARING_DEG] of the approach), and
 * only where its lane count equals the router's lane list there: lanes
 * are never guessed onto a list of another length. Two rows that disagree
 * for one maneuver cancel out.
 *
 * A closed lane is drawn with a ✕ and is never recommended: it loses
 * `valid` and `active`, so the turn card, the voice and the map advise the
 * other lanes (when the router preferred only closed lanes, the open valid
 * ones become the preferred ones). When closing would leave no lane leading
 * where the route goes, the data disagree with the router and nothing is
 * changed.
 */
class LaneClosures internal constructor(private val byStep: Map<Int, List<List<LaneRestriction?>>>) {
    val isEmpty: Boolean get() = byStep.isEmpty()

    /** The restrictions for the [laneCount] lanes at the maneuver ending step [step], or null when none apply. */
    fun forStep(step: Int, laneCount: Int): List<LaneRestriction?>? {
        val c = byStep[step]?.filter { it.size == laneCount }?.distinct() ?: return null
        return c.singleOrNull()
    }

    /** The lane view's lanes with the closed ones marked (see the class doc). */
    fun apply(step: Int, lanes: List<RouteLane>): List<RouteLane> {
        val r = forStep(step, lanes.size) ?: return lanes
        if (lanes.indices.none { lanes[it].valid && r[it] == null } && lanes.any { it.valid }) return lanes
        val out = lanes.mapIndexed { i, l -> if (r[i] != null) l.copy(valid = false, active = false, validIndication = null, closed = true) else l }
        // The router preferred only closed lanes: the open ones that lead there are the best left.
        if (lanes.any { it.active } && out.none { it.active }) return out.map { if (it.valid) it.copy(active = true) else it }
        return out
    }

    /** The turn card's lanes with the closed ones marked (see the class doc). */
    fun applyBanner(step: Int, lanes: List<Lane>): List<Lane> {
        val r = forStep(step, lanes.size) ?: return lanes
        if (lanes.indices.none { lanes[it].valid && r[it] == null } && lanes.any { it.valid }) return lanes
        return lanes.mapIndexed { i, l -> if (r[i] != null) l.copy(valid = false, validIndication = null, restriction = r[i]) else l }
    }

    companion object {
        val NONE = LaneClosures(emptyMap())

        /** The route and the way are this close (m) at the maneuver point and on the approach. */
        const val MATCH_M = 6.0

        /** The approach is checked this far (m) before the maneuver point. */
        const val APPROACH_M = 20.0

        /** The way's direction there differs from the route's by at most this. */
        const val BEARING_DEG = 25.0

        private val parsed = IdentityHashMap<RoadFeatures, List<LaneAccessWay>>()

        /** The `lane_closed` ways of a pack's features (parsed once per loaded index). */
        fun ways(features: RoadFeatures): List<LaneAccessWay> = synchronized(parsed) {
            parsed[features]?.let { return it }
            val ways = features.all.mapNotNull { if (it.kind == LaneAccessWay.KIND) LaneAccessWay.parse(it) else null }
            if (parsed.size > 4) parsed.clear()
            parsed[features] = ways
            ways
        }

        fun build(route: Route, line: List<LngLat>, cum: DoubleArray, features: RoadFeatures): LaneClosures {
            val ways = ways(features)
            if (ways.isEmpty() || line.size < 2) return NONE
            return build(RouteLanes.stepEnds(route, line.size), line, cum, ways)
        }

        /** [ends]: the route geometry index of each step's maneuver point ([RouteLanes.stepEnds]). */
        fun build(ends: IntArray, line: List<LngLat>, cum: DoubleArray, ways: List<LaneAccessWay>): LaneClosures {
            if (ways.isEmpty() || line.size < 2) return NONE
            val out = HashMap<Int, MutableList<List<LaneRestriction?>>>()
            for ((step, e) in ends.withIndex()) {
                if (e <= 0 || e >= line.size) continue
                val at = cum[e]
                if (at < APPROACH_M) continue
                val p = line[e]
                val a = pointAlong(line, cum, at - APPROACH_M).first
                val heading = bearing(a, p)
                val padLat = 30.0 / 110_540.0
                val padLon = 30.0 / (111_320.0 * kotlin.math.cos(Math.toRadians(p.lat)).coerceAtLeast(0.1))
                for (w in ways) {
                    if (p.lon < w.west - padLon || p.lon > w.east + padLon || p.lat < w.south - padLat || p.lat > w.north + padLat) continue
                    val (offP, atP) = projectOnLine(w.line, w.cum, p)
                    if (offP > MATCH_M) continue
                    val (offA, atA) = projectOnLine(w.line, w.cum, a)
                    if (offA > MATCH_M || atP - atA < APPROACH_M / 2) continue
                    val wayHeading = bearing(pointAlong(w.line, w.cum, atA).first, pointAlong(w.line, w.cum, atP).first)
                    if (kotlin.math.abs(angleDelta(heading, wayHeading)) > BEARING_DEG) continue
                    out.getOrPut(step) { ArrayList(1) }.add(w.lanes)
                }
            }
            return if (out.isEmpty()) NONE else LaneClosures(out)
        }
    }
}
