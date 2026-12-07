package org.orbitmaps.app.routing

import com.stadiamaps.ferrostar.core.CustomRouteProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteAdapterInterface
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint

/**
 * Routes from the online Valhalla server ("Always online" in Settings): the body Ferrostar's
 * Valhalla adapter builds ([adapter], the same request Ferrostar's own Valhalla provider sends),
 * POSTed by [server], the answer parsed by the same adapter.
 *
 * A provider of our own, rather than Ferrostar's built-in one, so the engine can put the trip's
 * stops on reroutes (nav/TripStopsProvider) as it does on device, and so reroutes ask for one
 * route only ([RerouteRequest]). The travel mode and route options go on every request
 * ([TravelCosting.applyTo]), as on device: Ferrostar's adapter is built once and knows neither.
 */
class OnlineRouteProvider(
    private val adapter: RouteAdapterInterface,
    private val server: RouteServer,
    /** True while the request is Ferrostar's own (a reroute), not one the app made. */
    private val isReroute: () -> Boolean = { false },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val travel: () -> TravelChoice = { TravelRouting.current },
) : CustomRouteProvider {
    override suspend fun getRoutes(userLocation: UserLocation, waypoints: List<Waypoint>): List<Route> = withContext(dispatcher) {
        val body = RerouteRequest.body(TravelCosting.applyTo(OfflineRouteProvider.requestBody(adapter.generateRequest(userLocation, waypoints)), travel()), isReroute())
        val response = server.route(body)
        val routes = adapter.parseResponse(response.toByteArray(Charsets.UTF_8))
        if (routes.isEmpty()) throw OnlineRoutingException("No route found between these points (online).")
        routes
    }
}

/**
 * A reroute takes the first route only (nav/NavigationEngine's alternative route processor), so
 * it asks Valhalla for no alternates: the answer comes sooner, on the phone above all. Pure.
 */
object RerouteRequest {
    /** [body] for a reroute ([reroute]) without alternates; other requests unchanged. */
    fun body(body: String, reroute: Boolean): String =
        if (reroute) LegRequest.patch(body, startHeading = null, endHeading = null, alternates = 0) else body
}
