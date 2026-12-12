package org.orbitmaps.app.lanes

import org.json.JSONArray
import org.json.JSONObject
import uniffi.ferrostar.Route
import java.util.IdentityHashMap

/**
 * One lane as the router describes it, counted from the left as the driver
 * sees the road. Spellings are Valhalla's OSRM ones ("left", "slight right",
 * "straight", "uturn", "none").
 *
 * @property valid the lane leads where the route goes (Valhalla `valid`; in a
 *   Ferrostar banner: the lane has an `active_direction`).
 * @property active the preferred lane(s) (Valhalla `active`).
 * @property closed the map data says this vehicle may not use the lane (a
 *   bus-only lane, say). Valhalla's route output does not carry lane access
 *   (`access:lanes`, `bus:lanes`, `psv:lanes`); [LaneClosures] sets it from
 *   the pack's `lane_closed` rows. Never a live closure (Orbit has no
 *   traffic data).
 */
data class RouteLane(
    val indications: List<String>,
    val valid: Boolean,
    val active: Boolean,
    val validIndication: String?,
    val closed: Boolean = false,
)

/** The lanes on the road entering one intersection of the route (Valhalla `intersections[].lanes`). */
data class LanePoint(
    /** Index of the intersection in the route geometry (`geometry_index`). */
    val geometryIndex: Int,
    val lanes: List<RouteLane>,
)

/**
 * The lane count of one stretch of the route from on-device `trace_attributes`
 * (Valhalla `edge.lane_count`: lanes in the direction of travel).
 *
 * @property oneWay the edge can only be driven this way (`traversability`
 *   "forward"), so the route line runs down the middle of its carriageway;
 *   false on a two-way road, null when unknown.
 */
data class LaneCountRun(
    val beginIndex: Int,
    val endIndex: Int,
    val lanes: Int,
    val oneWay: Boolean?,
    val roadClass: String?,
    val ramp: Boolean,
)

/**
 * One stretch of the route on a bridge or in a tunnel (Valhalla
 * `edge.bridge` / `edge.tunnel` from the same on-device `trace_attributes`
 * call as the lane counts), from geometry index [beginIndex] to [endIndex].
 *
 * @property bridge on a bridge (a flyover, viaduct, overpass); false: in a
 *   tunnel (an underpass tagged as one).
 */
data class BrunnelRun(val beginIndex: Int, val endIndex: Int, val bridge: Boolean)

/**
 * Where the route runs on bridges and in tunnels ([runs]; empty: on the
 * ground all the way), read from a `trace_attributes` answer whose edges
 * cover the route's geometry from index 0 to [lastIndex]. The map uses it
 * only when [lastIndex] is the route line's own last index (the answer
 * matched the line point for point); otherwise it is as if unknown.
 */
data class Brunnels(val runs: List<BrunnelRun>, val lastIndex: Int)

/**
 * One stretch of the route on edges Valhalla describes alike (from the same
 * on-device `trace_attributes` call as the lane counts), from geometry index
 * [beginIndex] to [endIndex]: the road the car is on, for the estimated
 * speed limit where none is tagged.
 *
 * @property roadClass Valhalla's `edge.road_class` ("residential", "trunk", …).
 * @property use Valhalla's `edge.use` ("road", "ramp", "living_street", …).
 * @property density Valhalla's relative road density on the edge (0-15,
 *   `edge.density`); above 8 it gives the edge its urban speeds.
 */
data class RoadRun(val beginIndex: Int, val endIndex: Int, val roadClass: String?, val use: String?, val density: Int?)

/**
 * The roads along the route ([runs], one after another from geometry index
 * 0 to [lastIndex]). Used only when [lastIndex] is the route line's own last
 * index (the trace matched the line point for point).
 */
data class RoadRuns(val runs: List<RoadRun>, val lastIndex: Int) {
    /** The run that holds the line segment starting at geometry index [segment], null past the ends. */
    fun at(segment: Int): RoadRun? {
        var lo = 0
        var hi = runs.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val r = runs[mid]
            when {
                segment < r.beginIndex -> hi = mid - 1
                segment >= r.endIndex -> lo = mid + 1
                else -> return r
            }
        }
        return null
    }

    companion object {
        /** Index of the line segment that holds [m] metres along a line with cumulative lengths [cum] (clamped to the ends). */
        fun segmentAt(cum: DoubleArray, m: Double): Int {
            if (cum.size < 2) return 0
            var lo = 0
            var hi = cum.size - 1
            while (hi - lo > 1) {
                val mid = (lo + hi) ushr 1
                if (cum[mid] <= m) lo = mid else hi = mid
            }
            return lo
        }
    }
}

/**
 * The lane counts where the route meets other ways out of a node (from the
 * same on-device `trace_attributes` call as the lane counts), for estimated
 * lanes at a split ([org.orbitmaps.app.guidance.LaneEstimates]).
 *
 * Counts are Valhalla's `lane_count` in the direction of travel. Valhalla
 * gives 1 to a way without a `lanes` tag, so a 1 here means "one lane, or
 * not tagged".
 *
 * @property index the node's route geometry index.
 * @property approach lanes on the route's edge into the node.
 * @property taken lanes on the route's edge out of it.
 * @property others lanes on each other way a car can leave the node by
 *   (`node.intersecting_edge`, drivable away from the node), minor service
 *   ways (driveways, parking aisles, alleys) left out.
 * @property branches the same ways out, with the direction each leaves the
 *   node in, for the junction card; only those the answer gives a heading for.
 */
data class JunctionLanes(
    val index: Int,
    val approach: Int,
    val taken: Int,
    val others: List<Int>,
    val branches: List<JunctionBranch> = emptyList(),
)

/**
 * One other road a car can leave a junction by, as the map has it
 * (Valhalla `node.intersecting_edge`).
 *
 * @property headingDeg compass direction the road leaves the node in (0 north, clockwise).
 * @property roadClass Valhalla's `road_class` ("motorway", "residential", …), null when not given.
 * @property use Valhalla's `use` ("road", "ramp", …), null when not given.
 * @property lanes lanes away from the node (1 also when not tagged), 0 when not given.
 */
data class JunctionBranch(val headingDeg: Double, val roadClass: String?, val use: String?, val lanes: Int) {
    /** A slip road or turn lane rather than a road of its own. */
    val isLink: Boolean get() = use == "ramp" || use == "turn_channel"
}

/**
 * The route's junctions with other ways out ([nodes], by geometry index),
 * read from a `trace_attributes` answer whose edges run one after another
 * from index 0 to [lastIndex]; used only when [lastIndex] is the route line's
 * own last index, as for [RoadRuns].
 */
data class JunctionLaneCounts(val nodes: List<JunctionLanes>, val lastIndex: Int) {
    private val byIndex: Map<Int, JunctionLanes> by lazy { nodes.associateBy { it.index } }

    fun at(index: Int): JunctionLanes? = byIndex[index]
}

/** What one OSRM step adds to Ferrostar's step: its intersections' lanes and its signpost fields. */
data class StepExtras(
    val lanePoints: List<LanePoint>,
    /** OSRM `destinations` ("A10: Amersfoort, Utrecht"). */
    val destinations: String?,
    /** OSRM `exits` ("14"; several separated by ";"). */
    val exits: String?,
    /** OSRM `ref` of the road the step drives on ("A4; E 19"). */
    val ref: String?,
)

/**
 * What the router's answer carries for lanes and signs beyond Ferrostar's
 * route model, kept per route: Ferrostar's parser keeps the banner's lane
 * strip and exit numbers but drops the intersections' lane lists, the
 * steps' `destinations`/`ref` and the leg's country (`admins`).
 *
 * Available for routes that come through [org.orbitmaps.app.routing.OfflineRouteProvider]
 * (on-device routes, and the online fallback outside downloaded regions);
 * with Routing → Always online Ferrostar fetches the route itself and only
 * its own model is there. [laneCounts] is on-device only: one Valhalla
 * `trace_attributes` call over the pack's tiles per route, no network: the
 * first route's at once, an alternative's when it is chosen ([complete]).
 */
class RouteExtras(
    /** Steps of every leg, in Ferrostar's order (one per Ferrostar step). */
    val steps: List<StepExtras>,
    /** ISO 3166-1 alpha-2 of the first admin the route names (online server; packs usually leave it empty). */
    val country: String?,
    /** The route's encoded polyline6 shape, for `trace_attributes`. */
    val geometry: String?,
    val laneCounts: List<LaneCountRun>? = null,
    /** Bridges and tunnels along the route (on-device only, from the same trace); null when unknown. */
    val brunnels: Brunnels? = null,
    /** The roads along the route: class, use and road density (on-device only, from the same trace); null when unknown. */
    val roads: RoadRuns? = null,
    /** Lane counts where the route meets other ways out (on-device only, from the same trace); null when unknown. */
    val junctions: JunctionLaneCounts? = null,
) {
    /**
     * The on-device trace of this route that has not run yet ([tracedLater]): an alternative
     * is traced only once it is chosen ([complete]), so the route sheet shows without waiting
     * for traces of routes nobody picks.
     */
    @Volatile
    private var later: Later? = null

    /** The trace of this route is still to run ([complete]); its lane counts, bridges, roads and junctions are not known yet. */
    val tracePending: Boolean get() = later != null

    /** These extras, with the route's trace left to [trace] until the route is chosen ([complete]). */
    fun tracedLater(trace: (check: () -> Unit) -> RouteExtras): RouteExtras =
        RouteExtras(steps, country, geometry, laneCounts, brunnels, roads, junctions).also { it.later = Later(trace) }

    /** A trace left for later: run once, by whoever asks first; a second caller waits for it and gets the same answer. */
    private class Later(private val trace: (check: () -> Unit) -> RouteExtras) {
        private var result: RouteExtras? = null

        /** A request that stopped wanting it ([check] throws) leaves it to run another time. */
        @Synchronized
        fun run(check: () -> Unit): RouteExtras = result ?: trace(check).also { result = it }
    }

    fun withLaneCounts(runs: List<LaneCountRun>?): RouteExtras = RouteExtras(steps, country, geometry, runs, brunnels, roads, junctions)

    /** The lane counts, the bridges and tunnels, the roads and the junctions of one `trace_attributes` answer. */
    fun withTrace(runs: List<LaneCountRun>?, brunnels: Brunnels?, roads: RoadRuns? = null, junctions: JunctionLaneCounts? = null): RouteExtras =
        RouteExtras(steps, country, geometry, runs, brunnels, roads, junctions)

    companion object {
        /** The routes of an OSRM-format answer (`{"routes":[…]}`), in order; tolerant of missing fields. */
        fun parse(osrmJson: String): List<RouteExtras> {
            val root = runCatching { JSONObject(osrmJson) }.getOrNull() ?: return emptyList()
            val routes = root.optJSONArray("routes") ?: return emptyList()
            return (0 until routes.length()).map { i -> parseRoute(routes.optJSONObject(i) ?: JSONObject()) }
        }

        private fun parseRoute(r: JSONObject): RouteExtras {
            val steps = ArrayList<StepExtras>()
            var country: String? = null
            val legs = r.optJSONArray("legs") ?: JSONArray()
            for (l in 0 until legs.length()) {
                val leg = legs.optJSONObject(l) ?: continue
                if (country == null) country = firstCountry(leg.optJSONArray("admins"))
                val ss = leg.optJSONArray("steps") ?: continue
                for (s in 0 until ss.length()) steps.add(parseStep(ss.optJSONObject(s) ?: JSONObject()))
            }
            return RouteExtras(steps, country, r.optString("geometry").takeIf { it.isNotEmpty() })
        }

        private fun firstCountry(admins: JSONArray?): String? {
            if (admins == null) return null
            for (i in 0 until admins.length()) {
                val cc = admins.optJSONObject(i)?.optString("iso_3166_1")?.trim()?.uppercase()
                if (cc != null && cc.length == 2 && cc.all { it in 'A'..'Z' }) return cc
            }
            return null
        }

        private fun parseStep(s: JSONObject): StepExtras {
            val points = ArrayList<LanePoint>()
            val xs = s.optJSONArray("intersections") ?: JSONArray()
            for (i in 0 until xs.length()) {
                val x = xs.optJSONObject(i) ?: continue
                val lanes = x.optJSONArray("lanes") ?: continue
                val idx = x.optInt("geometry_index", -1)
                if (idx < 0 || lanes.length() == 0) continue
                points.add(LanePoint(idx, (0 until lanes.length()).mapNotNull { j -> lanes.optJSONObject(j)?.let(::parseLane) }))
            }
            fun str(k: String) = s.optString(k).trim().takeIf { it.isNotEmpty() }
            return StepExtras(points, str("destinations"), str("exits"), str("ref"))
        }

        private fun parseLane(o: JSONObject) = RouteLane(
            indications = o.optJSONArray("indications")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
            valid = o.optBoolean("valid", false),
            active = o.optBoolean("active", false),
            validIndication = o.optString("valid_indication").takeIf { it.isNotEmpty() },
        )

        // ---- trace_attributes (on device) ------------------------------------

        /**
         * The `trace_attributes` request for a route's own [polyline6] shape:
         * the edges it drives, with their lane count, road class, use,
         * traversability, road density and whether each is a bridge or a
         * tunnel, and the lane count, driveability, use, road class and
         * heading of the other ways out of each node (estimated lanes at a
         * split, the roads drawn on the junction card), nothing else.
         * `edge_walk` follows the shape edge by
         * edge (no map matching search), the cheapest mode.
         */
        fun traceRequest(polyline6: String, costing: String): String = JSONObject()
            .put("costing", costing)
            .put("shape_match", "edge_walk")
            .put("encoded_polyline", polyline6)
            .put(
                "filters",
                JSONObject().put("action", "include").put(
                    "attributes",
                    JSONArray(
                        listOf(
                            "edge.lane_count", "edge.road_class", "edge.use", "edge.traversability",
                            "edge.begin_shape_index", "edge.end_shape_index",
                            "edge.bridge", "edge.tunnel", "edge.density",
                            "node.intersecting_edge.lane_count", "node.intersecting_edge.driveability",
                            "node.intersecting_edge.use", "node.intersecting_edge.begin_heading",
                            "node.intersecting_edge.road_class",
                        ),
                    ),
                ),
            )
            .toString()

        /**
         * Lane counts along the route from a `trace_attributes` answer; null when
         * it has none. Edges are placed by their shape indices; an answer
         * without them (one asked for other attributes) is placed by the
         * edges' lengths along the route line [cum], when given.
         */
        fun parseTrace(json: String, cum: DoubleArray? = null): List<LaneCountRun>? {
            val edges = runCatching { JSONObject(json).optJSONArray("edges") }.getOrNull() ?: return null
            val byLength = cum?.takeIf { it.size >= 2 }?.let { c ->
                val km = (0 until edges.length()).map { edges.optJSONObject(it)?.optDouble("length", 0.0)?.takeIf { v -> v.isFinite() } ?: 0.0 }
                val total = km.sum()
                if (total <= 0) null else {
                    val k = c.last() / (total * 1000)
                    var at = 0.0
                    km.map { len ->
                        val from = index(c, at)
                        at += len * 1000 * k
                        from to index(c, at)
                    }
                }
            }
            val runs = ArrayList<LaneCountRun>()
            for (i in 0 until edges.length()) {
                val e = edges.optJSONObject(i) ?: continue
                val lanes = e.optInt("lane_count", 0)
                val b = e.optInt("begin_shape_index", byLength?.get(i)?.first ?: -1)
                val end = e.optInt("end_shape_index", byLength?.get(i)?.second ?: -1)
                if (lanes <= 0 || b < 0 || end < b) continue
                val trav = e.optString("traversability")
                val run = LaneCountRun(
                    beginIndex = b,
                    endIndex = end,
                    lanes = lanes,
                    oneWay = when (trav) {
                        "forward", "backward" -> true
                        "both" -> false
                        else -> null
                    },
                    roadClass = e.optString("road_class").takeIf { it.isNotEmpty() },
                    ramp = e.optString("use") == "ramp",
                )
                // Consecutive edges that look the same are one run.
                val last = runs.lastOrNull()
                if (last != null && last.endIndex == run.beginIndex && last.lanes == run.lanes && last.oneWay == run.oneWay &&
                    last.roadClass == run.roadClass && last.ramp == run.ramp
                ) {
                    runs[runs.size - 1] = last.copy(endIndex = run.endIndex)
                } else {
                    runs.add(run)
                }
            }
            return runs.takeIf { it.isNotEmpty() }
        }

        /**
         * The bridges and tunnels along the route from a `trace_attributes`
         * answer, by shape index; null when the answer has no edges or they do
         * not run one after another from index 0 (no shape indices, a gap or
         * an overlap), so a doubtful answer never places a bridge.
         * Consecutive bridge (or tunnel) edges are one run.
         */
        fun parseBrunnels(json: String): Brunnels? {
            val edges = runCatching { JSONObject(json).optJSONArray("edges") }.getOrNull() ?: return null
            if (edges.length() == 0) return null
            val runs = ArrayList<BrunnelRun>()
            var at = 0
            for (i in 0 until edges.length()) {
                val e = edges.optJSONObject(i) ?: return null
                val b = e.optInt("begin_shape_index", -1)
                val end = e.optInt("end_shape_index", -1)
                if (b != at || end < b) return null
                at = end
                val bridge = e.optBoolean("bridge", false)
                val tunnel = e.optBoolean("tunnel", false)
                if (!bridge && !tunnel) continue
                val last = runs.lastOrNull()
                if (last != null && last.endIndex == b && last.bridge == bridge) {
                    runs[runs.size - 1] = last.copy(endIndex = end)
                } else {
                    runs.add(BrunnelRun(b, end, bridge))
                }
            }
            return Brunnels(runs, at)
        }

        /**
         * The roads along the route (class, use, road density) from a
         * `trace_attributes` answer, by shape index; null when the answer has
         * no edges or they do not run one after another from index 0, as for
         * [parseBrunnels]. Consecutive edges described alike are one run.
         */
        fun parseRoads(json: String): RoadRuns? {
            val edges = runCatching { JSONObject(json).optJSONArray("edges") }.getOrNull() ?: return null
            if (edges.length() == 0) return null
            val runs = ArrayList<RoadRun>()
            var at = 0
            for (i in 0 until edges.length()) {
                val e = edges.optJSONObject(i) ?: return null
                val b = e.optInt("begin_shape_index", -1)
                val end = e.optInt("end_shape_index", -1)
                if (b != at || end < b) return null
                at = end
                val run = RoadRun(
                    beginIndex = b,
                    endIndex = end,
                    roadClass = e.optString("road_class").takeIf { it.isNotEmpty() },
                    use = e.optString("use").takeIf { it.isNotEmpty() },
                    density = if (e.has("density")) e.optInt("density", -1).takeIf { it in 0..15 } else null,
                )
                val last = runs.lastOrNull()
                if (last != null && last.endIndex == b && last.roadClass == run.roadClass && last.use == run.use && last.density == run.density) {
                    runs[runs.size - 1] = last.copy(endIndex = end)
                } else {
                    runs.add(run)
                }
            }
            return RoadRuns(runs, at)
        }

        /**
         * The junctions along the route from a `trace_attributes` answer: at
         * the node between two consecutive edges, the lanes in and out on the
         * route and on every other way a car can leave by (the first edge's
         * `end_node.intersecting_edges`), with the direction each leaves in. Null when the answer has no edges or
         * they do not run one after another from index 0, as for [parseRoads].
         * Nodes with no other way out are left out.
         */
        fun parseJunctions(json: String): JunctionLaneCounts? {
            val edges = runCatching { JSONObject(json).optJSONArray("edges") }.getOrNull() ?: return null
            if (edges.length() == 0) return null
            val nodes = ArrayList<JunctionLanes>()
            var at = 0
            var prev: JSONObject? = null
            for (i in 0 until edges.length()) {
                val e = edges.optJSONObject(i) ?: return null
                val b = e.optInt("begin_shape_index", -1)
                val end = e.optInt("end_shape_index", -1)
                if (b != at || end < b) return null
                at = end
                val p = prev
                prev = e
                if (p == null) continue
                val ways = outWays(p.optJSONObject("end_node")?.optJSONArray("intersecting_edges"))
                if (ways.isEmpty()) continue
                val branches = ways.mapNotNull { x ->
                    x.heading?.let { h -> JunctionBranch(h, x.roadClass, x.use, x.lanes) }
                }
                nodes.add(JunctionLanes(b, p.optInt("lane_count", 0), e.optInt("lane_count", 0), ways.map { it.lanes }, branches))
            }
            return JunctionLaneCounts(nodes, at)
        }

        /** Valhalla uses that are no branch of the road: a driveway at a split is not its other branch. */
        private val MINOR_USES = setOf("driveway", "parking_aisle", "alley", "drive_through", "emergency_access")

        private class OutWay(val lanes: Int, val heading: Double?, val roadClass: String?, val use: String?)

        /** The ways a car can leave a node by (driveability "forward" or "both"), minor service ways left out. */
        private fun outWays(xs: JSONArray?): List<OutWay> {
            if (xs == null) return emptyList()
            val out = ArrayList<OutWay>()
            for (j in 0 until xs.length()) {
                val x = xs.optJSONObject(j) ?: continue
                val drive = x.optString("driveability")
                if (drive != "forward" && drive != "both") continue
                val use = x.optString("use").takeIf { it.isNotEmpty() }
                if (use != null && use in MINOR_USES) continue
                val heading = if (x.has("begin_heading")) x.optDouble("begin_heading").takeIf { it.isFinite() && it >= 0 && it <= 360 } else null
                out.add(OutWay(x.optInt("lane_count", 0), heading, x.optString("road_class").takeIf { it.isNotEmpty() }, use))
            }
            return out
        }

        /** The route geometry index nearest to [d] metres along it. */
        private fun index(cum: DoubleArray, d: Double): Int {
            var lo = 0
            var hi = cum.size - 1
            while (hi - lo > 1) {
                val mid = (lo + hi) ushr 1
                if (cum[mid] <= d) lo = mid else hi = mid
            }
            return if (d - cum[lo] <= cum[hi] - d) lo else hi
        }

        // ---- Per route, by identity ------------------------------------------

        private const val REMEMBERED = 16
        private val byRoute = IdentityHashMap<Route, RouteExtras>()
        private val order = ArrayDeque<Route>()

        /** Remember [extras] for [routes] (same order, as Ferrostar parsed them from one answer). */
        fun remember(routes: List<Route>, extras: List<RouteExtras>) = synchronized(byRoute) {
            if (routes.size != extras.size) return@synchronized
            for ((r, e) in routes.zip(extras)) {
                if (byRoute.put(r, e) == null) order.addLast(r)
            }
            while (order.size > REMEMBERED) byRoute.remove(order.removeFirst())
        }

        /** The extras of [route], when its answer went through Orbit's route provider. */
        fun of(route: Route): RouteExtras? = synchronized(byRoute) { byRoute[route] }

        /** [route]'s trace is still to run ([complete]). */
        fun isPending(route: Route): Boolean = of(route)?.tracePending == true

        /**
         * Runs [route]'s trace left for later ([tracedLater]), once, and remembers the traced
         * extras in place of the untraced ones; false when it has none to run (traced already,
         * an online route, a walk). Blocking (one engine call and its readings): never on the
         * main thread. [check] throws when the caller no longer wants it; the trace then stays
         * to run another time.
         */
        fun complete(route: Route, check: () -> Unit = {}): Boolean {
            val untraced = of(route) ?: return false
            val later = untraced.later ?: return false
            val traced = later.run(check)
            synchronized(byRoute) { if (byRoute[route] === untraced) byRoute[route] = traced }
            return true
        }
    }
}
