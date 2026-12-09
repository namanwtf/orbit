package org.orbitmaps.app.transit

import kotlinx.coroutines.CancellationException
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.NavigationEngine
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.routing.OfflineRouteProvider
import org.orbitmaps.app.routing.OfflineRouter
import org.orbitmaps.app.routing.TravelChoice
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind
import java.time.Instant
import kotlin.math.roundToInt

/**
 * Walks of a transit journey routed on the phone with the same on-device
 * router as walking directions ([OfflineRouteProvider], pedestrian costing,
 * the user's walking options), over the installed regions' routing data. Never
 * online: no server is given, so a walk outside the downloaded data simply
 * keeps its estimate. One route per walk, no alternatives.
 */
class StreetWalkRouter(
    router: OfflineRouter,
    regions: () -> List<InstalledRegion>,
    /** The user's travel choice; its walking options (avoid steps, quiet streets) apply. */
    choice: () -> TravelChoice,
    /** False while a trip is being guided: the engine and its route data stay the trip's. */
    private val enabled: () -> Boolean = { true },
) : WalkRouter {
    private val provider = OfflineRouteProvider(
        router = router,
        regions = regions,
        adapter = OfflineRouteProvider.valhallaAdapter(TravelMode.WALK.costing, NavigationEngine.routeOptions(UnitSystem.METRIC)),
        travel = { choice().copy(mode = TravelMode.WALK) },
        online = { null },
        // One route, as for a reroute: no alternates to compute.
        isReroute = { true },
    )

    override suspend fun route(from: LngLat, to: LngLat): WalkPath? = if (!enabled()) null else try {
        val start = UserLocation(
            coordinates = GeographicCoordinate(from.lat, from.lon),
            horizontalAccuracy = 10.0,
            courseOverGround = null,
            timestamp = Instant.now(),
            speed = null,
        )
        provider.getRoutes(start, listOf(Waypoint(GeographicCoordinate(to.lat, to.lon), WaypointKind.BREAK))).firstOrNull()?.let { r ->
            WalkPath(r.geometry.map { LngLat(it.lng, it.lat) }, r.distance.roundToInt(), r.steps.sumOf { it.duration }.roundToInt())
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // No routing data there, no path, an engine error: the walk keeps its estimate.
        null
    }
}
