package org.orbitmaps.app.routing

import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.packs.InstalledRegion
import uniffi.ferrostar.Route
import kotlin.math.abs

/** Edits to a Valhalla request body for one part of a trip routed across regions. */
object LegRequest {
    /** How far off the gateway's direction a road may run and still be snapped to there (degrees). */
    const val HEADING_TOLERANCE = 50

    /**
     * [body] with `alternates` set (when given) and the first and last location asked to face
     * [startHeading] / [endHeading] (degrees; null leaves what the request has), so a part ends and the
     * next begins on the same carriageway and in the same direction of travel.
     */
    fun patch(body: String, startHeading: Double?, endHeading: Double?, alternates: Int? = 0): String {
        val json = JSONObject(body)
        if (alternates != null) json.put("alternates", alternates)
        val locations: JSONArray = json.optJSONArray("locations") ?: return json.toString()
        fun face(i: Int, heading: Double?) {
            if (heading == null || i !in 0 until locations.length()) return
            locations.optJSONObject(i)?.put("heading", ((heading % 360 + 360) % 360).toInt())?.put("heading_tolerance", HEADING_TOLERANCE)
        }
        face(0, startHeading)
        face(locations.length() - 1, endHeading)
        return json.toString()
    }
}

/** Routes one part of a trip in one region (the engine behind it is the router of that region). */
interface LegRouter {
    /**
     * The best route from [from] to [to] with [region]'s tiles, or null when it has no road near an end or no path.
     * [startHeading] and [endHeading] are the direction of travel wanted at the ends, when known.
     */
    fun route(region: InstalledRegion, from: LngLat, startHeading: Double?, to: LngLat, endHeading: Double?): RoutePart?
}

/** What [CrossRegionRouter.route] found. */
sealed class CrossResult {
    /** One or more whole-trip routes, best first (up to [CrossRegionRouter.MAX_ROUTES]). */
    class Routes(val routes: List<RoutePart>) : CrossResult()

    /** No route over the installed regions; [gap] says what is missing when it is known. */
    class Failed(val gap: CrossGap?, val regions: List<InstalledRegion> = emptyList()) : CrossResult()
}

/**
 * Routes a trip that no single installed region covers: the parts are routed with their own
 * regions' tiles ([CrossRegion] picks the regions and the border gateways between them by
 * straight-line cost, then the parts' real durations pick among the few best), and joined into
 * one route ([RouteStitch]).
 *
 * A trip's points (start, stops, destination) are taken pair by pair: a pair that one region
 * holds is one part; a pair that does not is a chain of parts through 2 or 3 regions. The parts
 * of a chain meet at a gateway (the seam: no "arrive" there), the pairs at the stops.
 *
 * Engines are opened one region at a time: the parts of every candidate are computed region by
 * region, so each region's tile extract is opened once per trip.
 */
class CrossRegionRouter(
    private val gateways: (InstalledRegion) -> RegionGateways,
    private val legs: LegRouter,
    /** Most part requests one pair of points (start to stop, stop to stop, stop to destination) makes. */
    private val maxPartRequests: Int = PAIR_REQUESTS,
    /** Most part requests one trip makes, all its pairs together (each is a route in some region's tiles). */
    private val maxTripRequests: Int = TRIP_REQUESTS,
) {
    private class Alt(val part: RoutePart, val durationS: Double, val seams: List<LngLat>)

    /** The part requests one pair may still make; [refused] once one was not made for want of budget. */
    private class Budget(var left: Int) {
        var used = 0
        var refused = false
    }

    /**
     * [points]: the start, the stops, the destination (at least two). [startHeading]: the course at the
     * start. [reroute]: a reroute while navigating (fewer candidates: it must be quick).
     * [singleRegionTried]: the caller has already routed the whole trip in every region that holds
     * all its points (a trip of two points is then not tried in one region again).
     * [checkActive] is called before every part request and throws (a CancellationException) when the
     * request this trip belongs to was superseded or cancelled: the parts still to do are not routed.
     *
     * Each pair of points gets its own share of the trip's part requests, so a trip with several
     * stops across regions does not spend them all on its first pair; a pair whose share ran out is
     * said as such ([CrossGap.TOO_MANY_PARTS]), not as regions no road joins.
     */
    fun route(
        regions: List<InstalledRegion>, points: List<LngLat>, startHeading: Double?,
        reroute: Boolean = false, singleRegionTried: Boolean = false,
        checkActive: () -> Unit = {},
    ): CrossResult {
        if (points.size < 2) return CrossResult.Failed(null)
        val pairs = points.size - 1
        var tripLeft = maxTripRequests
        val perPair = ArrayList<List<Alt>>()
        for (i in 0 until pairs) {
            val budget = Budget(pairShare(tripLeft, pairs - i, maxPartRequests))
            val outcome = pair(
                regions, points[i], points[i + 1], if (i == 0) startHeading else null, reroute, budget,
                trySingle = !(singleRegionTried && points.size == 2), checkActive = checkActive,
            )
            tripLeft -= budget.used
            if (outcome is PairOutcome.Gap) return CrossResult.Failed(outcome.gap, outcome.regions)
            perPair.add((outcome as PairOutcome.Found).alts)
        }
        val count = perPair.maxOf { it.size }.coerceAtMost(MAX_ROUTES)
        val routes = (0 until count).map { j ->
            val picks = perPair.map { alts -> alts[minOf(j, alts.size - 1)] }
            RouteStitch.join(picks.map { it.part }, List(picks.size - 1) { false })
        }
        return CrossResult.Routes(routes)
    }

    private sealed class PairOutcome {
        class Found(val alts: List<Alt>) : PairOutcome()
        class Gap(val gap: CrossGap?, val regions: List<InstalledRegion>) : PairOutcome()
    }

    private fun pair(
        regions: List<InstalledRegion>, from: LngLat, to: LngLat, heading: Double?, reroute: Boolean, budget: Budget, trySingle: Boolean,
        checkActive: () -> Unit,
    ): PairOutcome {
        // A region that holds both ends and has roads there: one part.
        for (r in if (trySingle) RoutingRegions.coveringAll(regions, listOf(from, to)) else emptyList()) {
            val part = request(r, from, heading, to, null, budget, snapStart = USER_SNAP_M, snapEnd = USER_SNAP_M, checkActive) ?: continue
            return PairOutcome.Found(listOf(Alt(part, RouteStitch.durationOf(part.route), emptyList())))
        }
        val plans = when (val found = CrossRegion.plans(regions, from, to, gateways)) {
            is CrossPlans.None -> return PairOutcome.Gap(found.gap, found.regions)
            is CrossPlans.Found -> found.plans.take(if (reroute) REROUTE_PLANS else CrossRegion.MAX_PLANS)
        }
        // Stage by stage, region by region: a region's engine is opened once for all the parts it routes.
        val parts = plans.map { arrayOfNulls<RoutePart>(it.regions.size) }
        val alive = BooleanArray(plans.size) { true }
        val memo = HashMap<String, RoutePart?>()
        for (stage in 0 until CrossRegion.MAX_REGIONS) {
            val todo = plans.indices.filter { alive[it] && stage < plans[it].regions.size }
            for (i in todo.sortedBy { plans[it].regions[stage].pack.id }) {
                val plan = plans[i]
                val last = stage == plan.regions.size - 1
                val a = if (stage == 0) from else plan.seams[stage - 1].at
                val aHeading = if (stage == 0) heading else plan.seams[stage - 1].bearing
                val b = if (last) to else plan.seams[stage].at
                val bHeading = if (last) null else plan.seams[stage].bearing
                val region = plan.regions[stage]
                val key = "${region.pack.id}|${a.lon},${a.lat},$aHeading|${b.lon},${b.lat},$bHeading"
                val part = if (key in memo) {
                    memo[key]
                } else {
                    request(
                        region, a, aHeading, b, bHeading, budget,
                        snapStart = if (stage == 0) USER_SNAP_M else GATEWAY_SNAP_M,
                        snapEnd = if (last) USER_SNAP_M else GATEWAY_SNAP_M,
                        checkActive = checkActive,
                    ).also { memo[key] = it }
                }
                if (part == null) alive[i] = false else parts[i][stage] = part
            }
        }
        val alts = ArrayList<Alt>()
        for ((i, plan) in plans.withIndex()) {
            if (!alive[i] || parts[i].any { it == null }) continue
            val list = parts[i].map { it!! }
            if ((0 until list.size - 1).any { k -> turnsBackAt(list[k].route, list[k + 1].route) }) continue
            val joined = RouteStitch.join(list, List(list.size - 1) { true })
            alts.add(Alt(joined, RouteStitch.durationOf(joined.route), plan.seams.map { it.at }))
        }
        // Out of requests before every candidate was tried: not known that no road joins the regions.
        if (alts.isEmpty()) return PairOutcome.Gap(if (budget.refused) CrossGap.TOO_MANY_PARTS else CrossGap.NO_CROSSING, emptyList())
        // Quickest first; a second option must use other crossings than the ones already taken.
        val chosen = ArrayList<Alt>()
        for (a in alts.sortedBy { it.durationS }) {
            if (chosen.size == MAX_ROUTES) break
            if (chosen.none { c -> c.seams.size == a.seams.size && c.seams.indices.all { k -> haversine(c.seams[k], a.seams[k]) < CrossRegion.SPACING_M } }) chosen.add(a)
        }
        return PairOutcome.Found(chosen)
    }

    /** One part request, within the budget; null when the region finds no route, or only one that starts or ends far from where it was asked for. */
    private fun request(
        region: InstalledRegion, from: LngLat, startHeading: Double?, to: LngLat, endHeading: Double?,
        budget: Budget, snapStart: Double, snapEnd: Double, checkActive: () -> Unit,
    ): RoutePart? {
        checkActive()
        if (budget.left <= 0) {
            budget.refused = true
            return null
        }
        budget.left--
        budget.used++
        val part = try {
            legs.route(region, from, startHeading, to, endHeading)
        } catch (e: OfflineRoutingException) {
            null
        } ?: return null
        val line = part.route.geometry
        if (line.size < 2) return null
        val first = LngLat(line.first().lng, line.first().lat)
        val last = LngLat(line.last().lng, line.last().lat)
        // Valhalla snaps a point to the nearest road within tens of kilometres: a part that starts or ends far from its
        // point means this region has no road there.
        if (haversine(first, from) > snapStart || haversine(last, to) > snapEnd) return null
        return part
    }

    companion object {
        /** Whole-trip routes returned at most (the route sheet shows three options). */
        const val MAX_ROUTES = 3

        /** Candidates tried for a reroute while navigating (a few seconds, not ten). */
        const val REROUTE_PLANS = 2

        /**
         * Part requests one pair of points may make: the single-region tries and every stage of
         * [CrossRegion.MAX_PLANS] candidates over three regions (6 x 3), before shared parts are reused.
         */
        const val PAIR_REQUESTS = 20

        /** Part requests one trip may make in all, however many stops it has (each takes the phone a moment). */
        const val TRIP_REQUESTS = 48

        /** A pair's share is at least this while the trip has requests left (one candidate over three regions, and a try). */
        const val MIN_PAIR_REQUESTS = 4

        /**
         * The part requests the next pair may make: an even share of the [tripLeft] requests over the
         * [pairsLeft] pairs still to route (pairs that need fewer leave more for the rest), at least
         * [MIN_PAIR_REQUESTS] and at most [perPair], never more than are left.
         */
        fun pairShare(tripLeft: Int, pairsLeft: Int, perPair: Int): Int {
            if (tripLeft <= 0) return 0
            val even = tripLeft / pairsLeft.coerceAtLeast(1)
            return maxOf(MIN_PAIR_REQUESTS, even).coerceAtMost(perPair).coerceAtMost(tripLeft)
        }

        /** A part may start/end this far from the point a person gave (road snapping). */
        const val USER_SNAP_M = 3_000.0

        /** A part may end/start this far from a gateway. */
        const val GATEWAY_SNAP_M = 800.0

        /** A seam where the next part sets off back the way the last came is no seam. */
        const val TURN_BACK_DEG = 120.0

        private const val LOOK_M = 40.0

        /** Whether [next] leaves the seam going back where [prev] came from. */
        fun turnsBackAt(prev: Route, next: Route): Boolean {
            val a = headingAtEnd(prev.geometry.map { LngLat(it.lng, it.lat) }) ?: return false
            val b = headingAtEnd(next.geometry.map { LngLat(it.lng, it.lat) }.asReversed())?.let { (it + 180) % 360 } ?: return false
            return abs(angleDelta(a, b)) > TURN_BACK_DEG
        }

        /** Bearing of the last [LOOK_M] metres of [line] (its start for a reversed line), null when it has no length. */
        private fun headingAtEnd(line: List<LngLat>): Double? {
            if (line.size < 2) return null
            val end = line.last()
            var i = line.size - 1
            var d = 0.0
            while (i > 0 && d < LOOK_M) {
                d += haversine(line[i - 1], line[i])
                i--
            }
            val from = line[i]
            return if (haversine(from, end) < 1.0) null else bearing(from, end)
        }
    }
}
