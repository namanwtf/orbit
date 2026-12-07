package org.orbitmaps.app.nav

import com.stadiamaps.ferrostar.core.CustomRouteProvider
import org.orbitmaps.app.routing.RoutingMode
import uniffi.ferrostar.Route
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint

/**
 * The route provider of a core built for Routing → Always online: the online server ([online]) until
 * [goOnDevice], then the phone ([onDevice], built on first use) for every request after, reroutes
 * included. A trip keeps its core until it ends, so this is how turning on Private mode (or turning
 * online routing off) mid-trip stops the online reroutes at once, without ending the trip
 * ([NavigationEngine.configure]). There is no way back to the server for this core: the next trip
 * gets a new core with the settings of then.
 */
class OnlineTripRoutes(
    private val online: CustomRouteProvider,
    onDevice: () -> CustomRouteProvider,
) : CustomRouteProvider {
    private val phone by lazy(onDevice)

    /** True once routes come from the phone. */
    @Volatile
    var onPhone: Boolean = false
        private set

    /** Every request from now on is routed on the phone. */
    fun goOnDevice() {
        onPhone = true
    }

    override suspend fun getRoutes(userLocation: UserLocation, waypoints: List<Waypoint>): List<Route> =
        if (onPhone) phone.getRoutes(userLocation, waypoints) else online.getRoutes(userLocation, waypoints)

    companion object {
        /** Routes of [config] may go to the online server: Routing → Always online (outside Private mode) with a server set. */
        fun allowsOnline(config: RoutingConfig?): Boolean =
            config != null && config.mode == RoutingMode.ONLINE && config.valhallaBaseUrl.isNotBlank()

        /** Settings changed from [current] to [next] during a trip: the trip's online routing must stop now. */
        fun mustGoOnDevice(current: RoutingConfig?, next: RoutingConfig): Boolean = allowsOnline(current) && !allowsOnline(next)
    }
}
