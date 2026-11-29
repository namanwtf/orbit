package org.orbitmaps.app.routing

import com.stadiamaps.ferrostar.core.CustomRouteProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.lanes.RouteExtras
import org.orbitmaps.app.packs.InstalledRegion
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteAdapter
import uniffi.ferrostar.RouteAdapterInterface
import uniffi.ferrostar.RouteRequest
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WellKnownRouteProvider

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
 * A route inside a region that has routing data is always computed on the
 * phone. Routes from the server are marked ([OnlineRouting.markOnline]) for
 * the route sheet's "Online route".
 */
class OfflineRouteProvider(
    private val router: OfflineRouter,
    private val regions: () -> List<InstalledRegion>,
    private val adapter: RouteAdapterInterface,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val travel: () -> TravelChoice = { TravelRouting.current },
    private val online: () -> RouteServer? = { OnlineRouting.fallback },
) : CustomRouteProvider {

    override suspend fun getRoutes(userLocation: UserLocation, waypoints: List<Waypoint>): List<Route> =
        withContext(dispatcher) {
            val points = listOf(LngLat(userLocation.coordinates.lng, userLocation.coordinates.lat)) +
                waypoints.map { LngLat(it.coordinate.lng, it.coordinate.lat) }
            val installed = regions()
            val body = TravelCosting.applyTo(requestBody(adapter.generateRequest(userLocation, waypoints)), travel())
            val server = online()
            val candidates = RoutingRegions.candidates(installed, points)
            val choice = candidates.firstOrNull()
            if (choice == null) {
                if (server != null) return@withContext onlineRoutes(server, body)
                throw OfflineRoutingException(RoutingRegions.missingDataMessage(installed, points))
            }
            var used = choice
            val response = try {
                router.route(choice.region, body)
            } catch (e: OfflineRoutingException) {
                if (e.code !in NOT_FOUND_CODES) throw e
                // A closest-fit region that has no road at one end: the trip leaves it.
                if (!choice.exact) {
                    if (server != null) return@withContext onlineRoutes(server, body)
                    throw OfflineRoutingException(RoutingRegions.crossRegionMessage(choice), e.code, e)
                }
                // Every point is in the box, but the region's roads do not join them (a part of a
                // split region whose tiles end at its border): the next installed region that also
                // holds every point (a replaced old region last), then the online server.
                val next = candidates.drop(1).firstNotNullOfOrNull { c ->
                    runCatching { c to router.route(c.region, body) }.getOrNull()
                }
                when {
                    next != null -> { used = next.first; next.second }
                    server != null -> return@withContext onlineRoutes(server, body)
                    else -> throw e
                }
            }
            val region = used.region
            val routes = adapter.parseResponse(response.toByteArray(Charsets.UTF_8))
            if (routes.isEmpty()) throw OfflineRoutingException("No route found between these points in the offline routing data.")
            RouteExtras.remember(routes, laneExtras(response) { router.traceAttributes(region, it) })
            routes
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
