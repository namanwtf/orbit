package org.orbitmaps.app.routing

import com.stadiamaps.ferrostar.core.CustomRouteProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.lanes.RouteExtras
import org.orbitmaps.app.packs.InstalledRegion
import uniffi.ferrostar.CourseOverGround
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteAdapter
import uniffi.ferrostar.RouteAdapterInterface
import uniffi.ferrostar.RouteRequest
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind
import uniffi.ferrostar.WellKnownRouteProvider
import java.time.Instant

/**
 * Ferrostar route provider backed by Valhalla on the phone. Used for the first
 * request and for every automatic reroute, so a session in on-device mode makes
 * no network calls.
 *
 * Ferrostar's own Valhalla adapter still does the two halves around the engine:
 * it builds the request (the exact JSON the online mode POSTs: OSRM format,
 * banner and voice instructions, speed and limit attributes, alternates) and
 * parses the OSRM response into its route model (steps, lanes, banners, spoken
 * instructions, annotations). Only the transport differs: a JNI call instead
 * of HTTP. The adapter's URL is a placeholder that nothing ever contacts.
 *
 * The region comes from [RoutingRegions.choose]: the one holding every point,
 * else the closest fit (a reroute that starts just outside the box, or a trip
 * from one installed region into another uses the destination's region), and
 * an error that says what to download when nothing installed is close.
 *
 * The travel mode comes from [travel] on every request: the body gets that
 * mode's costing and costing options ([TravelCosting.applyTo]), so a reroute
 * keeps routing for the mode (and the options) the trip was started with.
 *
 * When the region found no road or no path although its box holds every point
 * (a part of a split region whose tiles end at its border), the other installed
 * regions that hold every point are tried in [RoutingRegions.candidates]' order
 * (a region the part replaced last).
 *
 * Outside the downloaded regions the same body goes to the online server
 * from [online] ([OnlineRouting.fallback]; null in Private mode or with no
 * server set), when
 *  - no installed region holds the points ([RoutingRegions.choose] is null), or
 *  - the closest-fit region found no road at one end (a trip that leaves it), or
 *  - no installed region holding every point found a road or a path, or
 *  - the region "found" a route only by snapping its start or its destination
 *    to a road more than [CrossRegionRouter.USER_SNAP_M] away (Valhalla looks
 *    for a road up to 35 km out): the downloaded roads do not reach that end.
 * A trip that no single region holds (Delhi NCR to Jaipur with both regions
 * downloaded) is routed in parts, each with its own region's tiles, and joined
 * at a border gateway ([CrossRegionRouter]; [gateways] set). That is tried
 * before the online server in each of the cases above. A route inside a region that has routing data and roads at
 * both ends is always computed on the phone. Routes from the server are marked
 * ([OnlineRouting.markOnline]) for the route sheet's "Online route".
 *
 * A far-snapped route is never returned as if it went where it was asked: with
 * no crossing into another region and no online server (or one whose route
 * also ends far from the point), the request fails with how far the start or
 * the destination is from the nearest road ([farFromRoadMessage]).
 *
 * Every step of a request (each region tried, each part across regions, each
 * lane lookup) first checks that the request is still wanted: a request that a
 * newer one replaced stops between them and frees the engine for the newer one.
 *
 * Of the routes of one region's answer only the first is traced before they are
 * returned (its lanes, bridges and tunnels, roads for the estimated limit); an
 * alternative is traced when it is chosen ([onDeviceExtras]).
 */
class OfflineRouteProvider(
    private val router: OfflineRouter,
    private val regions: () -> List<InstalledRegion>,
    private val adapter: RouteAdapterInterface,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val travel: () -> TravelChoice = { TravelRouting.current },
    private val online: () -> RouteServer? = { OnlineRouting.fallback },
    /** Border gateways of installed regions: set to route trips across regions. */
    gateways: GatewayStore? = null,
    /** True while Ferrostar reroutes by itself (fewer candidates: a reroute must be quick). */
    private val isReroute: () -> Boolean = { false },
    /** For the distances in messages (how far a point is from the nearest road). */
    private val units: UnitSystem = UnitSystem.METRIC,
) : CustomRouteProvider {

    private val gatewayStore = gateways

    /** The routes over several regions, or why there are none ([note]: the message to show, null for the generic one). */
    private class CrossAttempt(val routes: List<Route>?, val note: String?)

    override suspend fun getRoutes(userLocation: UserLocation, waypoints: List<Waypoint>): List<Route> =
        withContext(dispatcher) {
            // Throws once this request is cancelled (a newer one replaced it): checked before every engine call.
            val job = coroutineContext
            val check: () -> Unit = { job.ensureActive() }
            val points = listOf(LngLat(userLocation.coordinates.lng, userLocation.coordinates.lat)) +
                waypoints.map { LngLat(it.coordinate.lng, it.coordinate.lat) }
            val installed = regions()
            // A reroute takes the first route only: no alternates, so the phone answers sooner.
            val body = RerouteRequest.body(TravelCosting.applyTo(requestBody(adapter.generateRequest(userLocation, waypoints)), travel()), isReroute())
            val server = online()
            val candidates = RoutingRegions.candidates(installed, points)
            val choice = candidates.firstOrNull()
            if (choice == null) {
                val across = crossAttempt(installed, points, userLocation, check)
                across.routes?.let { return@withContext it }
                if (server != null) return@withContext onlineRoutes(server, body)
                throw OfflineRoutingException(across.note ?: RoutingRegions.missingDataMessage(installed, points))
            }
            var used = choice
            val response = try {
                router.route(choice.region, body, check)
            } catch (e: OfflineRoutingException) {
                if (e.code !in NOT_FOUND_CODES) throw e
                // A closest-fit region that has no road at one end: the trip leaves it.
                if (!choice.exact) {
                    val across = crossAttempt(installed, points, userLocation, check)
                    across.routes?.let { return@withContext it }
                    if (server != null) return@withContext onlineRoutes(server, body)
                    throw OfflineRoutingException(across.note ?: RoutingRegions.crossRegionMessage(choice), e.code, e)
                }
                // Every point is in the box, but the region's roads do not join them (a part of a
                // split region whose tiles end at its border): the next installed region that also
                // holds every point (a replaced old region last), then the online server.
                val next = candidates.drop(1).firstNotNullOfOrNull { c ->
                    try {
                        c to router.route(c.region, body, check)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                }
                if (next != null) {
                    used = next.first
                    next.second
                } else {
                    // The boxes hold every point but no region's roads join them: across regions, then online.
                    val across = crossAttempt(installed, points, userLocation, check)
                    across.routes?.let { return@withContext it }
                    if (server != null) return@withContext onlineRoutes(server, body)
                    throw across.note?.let { OfflineRoutingException(it, e.code, e) } ?: e
                }
            }
            val region = used.region
            val routes = adapter.parseResponse(response.toByteArray(Charsets.UTF_8))
            if (routes.isEmpty()) throw OfflineRoutingException("No route found between these points in the offline routing data.")
            // A region whose box holds the points may have no road near one of them (a region next to a region,
            // a point at sea or in a gap of the region's data): Valhalla then snaps to the nearest road, up to
            // 35 km away. Across regions, then online; never a route that starts or ends that far off.
            farEnd(routes.first(), points)?.let { far ->
                val across = crossAttempt(installed, points, userLocation, check)
                across.routes?.let { return@withContext it }
                if (server != null) {
                    val online = onlineRoutes(server, body)
                    // The server's roads do not reach the point either: it really is that far from any road.
                    farEnd(online.first(), points)?.let { throw OfflineRoutingException(farFromRoadMessage(it, units, online = true)) }
                    return@withContext online
                }
                throw OfflineRoutingException(farFromRoadMessage(far, units, online = false))
            }
            RouteExtras.remember(routes, onDeviceExtras(response, region, check))
            routes
        }

    /** The end of [route] (start or destination) more than [CrossRegionRouter.USER_SNAP_M] from the point it was asked for, if any. */
    private fun farEnd(route: Route, points: List<LngLat>): FarEnd? = FarEnd.of(route.geometry.map { LngLat(it.lng, it.lat) }, points)

    private fun crossAttempt(installed: List<InstalledRegion>, points: List<LngLat>, userLocation: UserLocation, check: () -> Unit): CrossAttempt {
        val store = gatewayStore ?: return CrossAttempt(null, null)
        val cross = CrossRegionRouter({ r -> store.of(r) }, PartRouter(check))
        val course = userLocation.courseOverGround?.degrees?.toInt()?.toDouble()
        return when (val result = cross.route(installed, points, course, isReroute(), singleRegionTried = true, checkActive = check)) {
            is CrossResult.Routes -> {
                for (part in result.routes) part.extras?.let { RouteExtras.remember(listOf(part.route), listOf(it)) }
                CrossAttempt(result.routes.map { it.route }, null)
            }
            is CrossResult.Failed -> CrossAttempt(null, result.gap?.let { CrossRegion.message(it, result.regions) })
        }
    }

    /** Routes one part of a trip in one region's tiles: this provider's request body and parsing, one region's engine. */
    private inner class PartRouter(private val check: () -> Unit) : LegRouter {
        override fun route(region: InstalledRegion, from: LngLat, startHeading: Double?, to: LngLat, endHeading: Double?): RoutePart? {
            val withHeadings = startHeading != null || endHeading != null
            return attempt(region, from, startHeading, to, endHeading, true)
                // A heading that no road near the point has: the nearest road in any direction.
                ?: if (withHeadings) attempt(region, from, null, to, null, false) else null
        }

        private fun attempt(region: InstalledRegion, from: LngLat, startHeading: Double?, to: LngLat, endHeading: Double?, headings: Boolean): RoutePart? {
            val start = UserLocation(
                coordinates = GeographicCoordinate(from.lat, from.lon),
                horizontalAccuracy = 10.0,
                courseOverGround = startHeading?.let { CourseOverGround(((it % 360 + 360) % 360).toInt().toUShort(), 30u) },
                timestamp = Instant.now(),
                speed = null,
            )
            val request = adapter.generateRequest(start, listOf(Waypoint(GeographicCoordinate(to.lat, to.lon), WaypointKind.BREAK)))
            val base = TravelCosting.applyTo(requestBody(request), travel())
            val body = LegRequest.patch(base, startHeading.takeIf { headings }, endHeading.takeIf { headings }, alternates = 0)
            val response = try {
                router.route(region, body, check)
            } catch (e: OfflineRoutingException) {
                if (e.code in NOT_FOUND_CODES) return null else throw e
            }
            val route = adapter.parseResponse(response.toByteArray(Charsets.UTF_8)).firstOrNull() ?: return null
            val extras = laneExtras(response, check) { router.traceAttributes(region, it, check) }.firstOrNull()
            return RoutePart(route, extras)
        }
    }

    private suspend fun onlineRoutes(server: RouteServer, body: String): List<Route> {
        val response = server.route(body)
        val routes = adapter.parseResponse(response.toByteArray(Charsets.UTF_8))
        if (routes.isEmpty()) throw OnlineRoutingException("No route found between these points (online).")
        OnlineRouting.markOnline(routes)
        // What the answer says about lanes and signs beyond Ferrostar's model; no second request.
        RouteExtras.remember(routes, laneExtras(response, check = {}, trace = null))
        return routes
    }

    /**
     * The lane and sign data of an OSRM answer ([RouteExtras]) and, with
     * [trace] (on device only), each route's lane counts and its bridges
     * and tunnels from one `trace_attributes` call over the same tiles (skipped past Valhalla's
     * trace limits). A failure here never fails the route.
     */
    private fun laneExtras(response: String, check: () -> Unit, trace: ((String) -> String?)?): List<RouteExtras> {
        val extras = runCatching { RouteExtras.parse(response) }.getOrDefault(emptyList())
        val choice = travel()
        // The lane view is for driving: no trace for bike and foot routes.
        if (trace == null || !choice.mode.motorised) return extras
        return extras.map { e -> traced(e, choice.costing, check, trace) }
    }

    /**
     * The extras of an on-device answer in [region]: as [laneExtras], but only the first
     * route (the one shown first, driven by default, and the only one of a reroute) is traced
     * now. Each alternative's trace is left until it is chosen ([RouteExtras.complete]: the
     * route sheet or the map, or a trip started on it), with this request's costing and the
     * same region's tiles, so the routes show without waiting for traces nobody may need.
     */
    private fun onDeviceExtras(response: String, region: InstalledRegion, check: () -> Unit): List<RouteExtras> {
        val extras = runCatching { RouteExtras.parse(response) }.getOrDefault(emptyList())
        val choice = travel()
        if (!choice.mode.motorised) return extras
        return extras.mapIndexed { i, e ->
            when {
                i == 0 -> traced(e, choice.costing, check) { router.traceAttributes(region, it, check) }
                e.geometry == null -> e
                else -> e.tracedLater { wanted -> traced(e, choice.costing, wanted) { router.traceAttributes(region, it, wanted) } }
            }
        }
    }

    /** [e] with what one `trace_attributes` call over its shape says; [e] unchanged without a shape. */
    private fun traced(e: RouteExtras, costing: String, check: () -> Unit, trace: (String) -> String?): RouteExtras {
        val shape = e.geometry ?: return e
        // A request no longer wanted makes no more trace calls.
        check()
        // Past Valhalla's trace limits (16,000 points, 200 km) the engine answers with an error, at once.
        val answer = try {
            trace(RouteExtras.traceRequest(shape, costing))
        } catch (c: CancellationException) {
            throw c
        } catch (t: Exception) {
            null
        }
        // One answer, four readings: the lane counts, the bridges and tunnels the map draws the route over or
        // under, the roads (class, built-up) the estimated speed limit is read from, and the lane counts at
        // junctions the estimated lanes at a split are read from.
        return e.withTrace(
            answer?.let { runCatching { RouteExtras.parseTrace(it) }.getOrNull() },
            answer?.let { runCatching { RouteExtras.parseBrunnels(it) }.getOrNull() },
            answer?.let { runCatching { RouteExtras.parseRoads(it) }.getOrNull() },
            answer?.let { runCatching { RouteExtras.parseJunctions(it) }.getOrNull() },
        )
    }

    companion object {
        /** Never contacted: the request only borrows the HTTP adapter's JSON. */
        const val PLACEHOLDER_ENDPOINT = "http://on-device.invalid/route"

        /** Valhalla's "no road near a location" and "no path" codes. */
        private val NOT_FOUND_CODES = setOf(170, 171, 172, 442, 443)

        /** Ferrostar's Valhalla adapter, used for request JSON and response parsing only. */
        fun valhallaAdapter(costing: String, optionsJson: String): RouteAdapterInterface =
            RouteAdapter.fromWellKnownRouteProvider(WellKnownRouteProvider.Valhalla(PLACEHOLDER_ENDPOINT, costing, optionsJson))

        fun requestBody(request: RouteRequest): String = when (request) {
            is RouteRequest.HttpPost -> request.body.toString(Charsets.UTF_8)
            is RouteRequest.HttpGet -> throw IllegalArgumentException("Valhalla requests are POST bodies, got GET ${request.url}")
        }

        /**
         * Why there is no route to or from a point far from every road ([far]), with the distance in [units].
         * [online]: the online server's roads did not reach it either; otherwise only the downloaded regions were
         * asked (Private mode, or no online server set).
         */
        fun farFromRoadMessage(far: FarEnd, units: UnitSystem, online: Boolean): String {
            val which = if (far.atStart) "the start" else "the destination"
            val distance = Units(units).distance(far.metres)
            return if (online) {
                "No route: $which is $distance from the nearest road. Choose a place nearer a road."
            } else {
                "No route: $which is $distance from the nearest road in your downloaded regions. " +
                    "Choose a place nearer a road, download the region around it in Offline regions, " +
                    "or turn off Private mode in Settings to route online."
            }
        }
    }
}

/**
 * A route's end that is far from the point asked for: Valhalla snapped it to a road [metres] away
 * ([atStart]: the start, else the destination). Pure.
 */
data class FarEnd(val atStart: Boolean, val metres: Double) {
    companion object {
        /**
         * The end of [line] more than [CrossRegionRouter.USER_SNAP_M] from its point in [points] (the
         * start, the stops, the destination), the start first; null when both ends are near theirs.
         */
        fun of(line: List<LngLat>, points: List<LngLat>): FarEnd? {
            if (line.size < 2 || points.size < 2) return null
            val start = haversine(line.first(), points.first())
            if (start > CrossRegionRouter.USER_SNAP_M) return FarEnd(true, start)
            val end = haversine(line.last(), points.last())
            if (end > CrossRegionRouter.USER_SNAP_M) return FarEnd(false, end)
            return null
        }
    }
}
