package org.orbitmaps.app.routing

import com.stadiamaps.ferrostar.core.CustomRouteProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
 * from [online] ([OnlineRouting.fallback]; null in Private mode), when
 *  - no installed region holds the points ([RoutingRegions.choose] is null), or
 *  - the closest-fit region found no road at one end (a trip that leaves it), or
 *  - no installed region holding every point found a road or a path.
 * A trip that no single region holds (Delhi NCR to Jaipur with both regions
 * downloaded) is routed in parts, each with its own region's tiles, and joined
 * at a border gateway ([CrossRegionRouter]; [gateways] set). That is tried
 * before the online server, and for a route that one region "found" only by
 * snapping an end of it far away. A route inside a region that has routing data
 * is always computed on the phone. Routes from the server are marked ([OnlineRouting.markOnline]) for
 * the route sheet's "Online route".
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
) : CustomRouteProvider {

    private val crossRouter = gateways?.let { store -> CrossRegionRouter({ r -> store.of(r) }, PartRouter()) }

    /** The routes over several regions, or why there are none ([note]: the message to show, null for the generic one). */
    private class CrossAttempt(val routes: List<Route>?, val note: String?)

    override suspend fun getRoutes(userLocation: UserLocation, waypoints: List<Waypoint>): List<Route> =
        withContext(dispatcher) {
            val points = listOf(LngLat(userLocation.coordinates.lng, userLocation.coordinates.lat)) +
                waypoints.map { LngLat(it.coordinate.lng, it.coordinate.lat) }
            val installed = regions()
            // A reroute takes the first route only: no alternates, so the phone answers sooner.
            val body = RerouteRequest.body(TravelCosting.applyTo(requestBody(adapter.generateRequest(userLocation, waypoints)), travel()), isReroute())
            val server = online()
            val candidates = RoutingRegions.candidates(installed, points)
            val choice = candidates.firstOrNull()
            if (choice == null) {
                val across = crossAttempt(installed, points, userLocation)
                across.routes?.let { return@withContext it }
                if (server != null) return@withContext onlineRoutes(server, body)
                throw OfflineRoutingException(across.note ?: RoutingRegions.missingDataMessage(installed, points))
            }
            var used = choice
            val response = try {
                router.route(choice.region, body)
            } catch (e: OfflineRoutingException) {
                if (e.code !in NOT_FOUND_CODES) throw e
                // A closest-fit region that has no road at one end: the trip leaves it.
                if (!choice.exact) {
                    val across = crossAttempt(installed, points, userLocation)
                    across.routes?.let { return@withContext it }
                    if (server != null) return@withContext onlineRoutes(server, body)
                    throw OfflineRoutingException(across.note ?: RoutingRegions.crossRegionMessage(choice), e.code, e)
                }
                // Every point is in the box, but the region's roads do not join them (a part of a
                // split region whose tiles end at its border): the next installed region that also
                // holds every point (a replaced old region last), then the online server.
                val next = candidates.drop(1).firstNotNullOfOrNull { c ->
                    runCatching { c to router.route(c.region, body) }.getOrNull()
                }
                if (next != null) {
                    used = next.first
                    next.second
                } else {
                    // The boxes hold every point but no region's roads join them: across regions, then online.
                    val across = crossAttempt(installed, points, userLocation)
                    across.routes?.let { return@withContext it }
                    if (server != null) return@withContext onlineRoutes(server, body)
                    throw across.note?.let { OfflineRoutingException(it, e.code, e) } ?: e
                }
            }
            val region = used.region
            val routes = adapter.parseResponse(response.toByteArray(Charsets.UTF_8))
            if (routes.isEmpty()) throw OfflineRoutingException("No route found between these points in the offline routing data.")
            // A region whose box holds the points may have no road near one of them (a region next to a region);
            // Valhalla then snaps to the nearest road, tens of kilometres away: try across regions instead.
            if (crossRouter != null && snapsFar(routes.first(), points)) {
                crossAttempt(installed, points, userLocation).routes?.let { return@withContext it }
            }
            RouteExtras.remember(routes, laneExtras(response) { router.traceAttributes(region, it) })
            routes
        }

    /** A route's start or end more than [CrossRegionRouter.USER_SNAP_M] from the point it was asked for. */
    private fun snapsFar(route: Route, points: List<LngLat>): Boolean {
        val line = route.geometry
        if (line.size < 2 || points.size < 2) return false
        val first = LngLat(line.first().lng, line.first().lat)
        val last = LngLat(line.last().lng, line.last().lat)
        return haversine(first, points.first()) > CrossRegionRouter.USER_SNAP_M || haversine(last, points.last()) > CrossRegionRouter.USER_SNAP_M
    }

    private fun crossAttempt(installed: List<InstalledRegion>, points: List<LngLat>, userLocation: UserLocation): CrossAttempt {
        val cross = crossRouter ?: return CrossAttempt(null, null)
        val course = userLocation.courseOverGround?.degrees?.toInt()?.toDouble()
        return when (val result = cross.route(installed, points, course, isReroute(), singleRegionTried = true)) {
            is CrossResult.Routes -> {
                for (part in result.routes) part.extras?.let { RouteExtras.remember(listOf(part.route), listOf(it)) }
                CrossAttempt(result.routes.map { it.route }, null)
            }
            is CrossResult.Failed -> CrossAttempt(null, result.gap?.let { CrossRegion.message(it, result.regions) })
        }
    }

    /** Routes one part of a trip in one region's tiles: this provider's request body and parsing, one region's engine. */
    private inner class PartRouter : LegRouter {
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
                router.route(region, body)
            } catch (e: OfflineRoutingException) {
                if (e.code in NOT_FOUND_CODES) return null else throw e
            }
            val route = adapter.parseResponse(response.toByteArray(Charsets.UTF_8)).firstOrNull() ?: return null
            val extras = laneExtras(response) { router.traceAttributes(region, it) }.firstOrNull()
            return RoutePart(route, extras)
        }
    }

    private suspend fun onlineRoutes(server: RouteServer, body: String): List<Route> {
        val response = server.route(body)
        val routes = adapter.parseResponse(response.toByteArray(Charsets.UTF_8))
        if (routes.isEmpty()) throw OnlineRoutingException("No route found between these points (online).")
        OnlineRouting.markOnline(routes)
        // What the answer says about lanes and signs beyond Ferrostar's model; no second request.
        RouteExtras.remember(routes, laneExtras(response, trace = null))
        return routes
    }

    /**
     * The lane and sign data of an OSRM answer ([RouteExtras]) and, with
     * [trace] (on device only), each route's lane counts from one
     * `trace_attributes` call over the same tiles (skipped past Valhalla's
     * trace limits). A failure here never fails the route.
     */
    private fun laneExtras(response: String, trace: ((String) -> String?)?): List<RouteExtras> {
        val extras = runCatching { RouteExtras.parse(response) }.getOrDefault(emptyList())
        val choice = travel()
        // The lane view is for driving: no trace for bike and foot routes.
        if (trace == null || !choice.mode.motorised) return extras
        return extras.map { e ->
            val shape = e.geometry ?: return@map e
            // Past Valhalla's trace limits (16,000 points, 200 km) the engine answers with an error, at once.
            val runs = runCatching { trace(RouteExtras.traceRequest(shape, choice.costing))?.let(RouteExtras::parseTrace) }.getOrNull()
            e.withLaneCounts(runs)
        }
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
    }
}
