package org.orbitmaps.app.nav

import org.orbitmaps.app.lanes.RouteExtras

/**
 * An alternative route is traced on the phone only once it is chosen (routing/OfflineRouteProvider
 * traces the first route at once): picked on the route sheet or on the map, or a trip started on it.
 * This runs that trace and builds the chosen option again on what it found, so the map draws its
 * bridges and tunnels and the trip gets its lanes and estimated limits. Pure apart from the trace.
 */
object ChosenRoute {
    /**
     * Runs [info]'s trace if it is still to run, and returns [info] built again on its extras
     * ([RoutePrep.refreshed]); null when there is nothing new (the first route, an online route,
     * a walk, or an option already rebuilt). Blocking (one engine call, then the map data): never
     * on the main thread. A second caller for the same route waits for the first one's trace and
     * makes none of its own.
     */
    fun traced(info: RouteInfo, check: () -> Unit = {}): RouteInfo? {
        val ran = RouteExtras.complete(info.route, check)
        if (!ran && !info.extrasChanged()) return null
        return RoutePrep.refreshed(info)
    }

    /**
     * [routes] with [fresh] in place of the option on the same route; null when there is none (a
     * newer request replaced the options) or it is [fresh] already.
     */
    fun swap(routes: List<RouteInfo>, fresh: RouteInfo): List<RouteInfo>? {
        val i = routes.indexOfFirst { it.route === fresh.route }
        if (i < 0 || routes[i] === fresh) return null
        return routes.toMutableList().also { it[i] = fresh }
    }

    /** The options of one request, whether or not one of them was built again on its extras since ([swap]). */
    fun sameRoutes(a: List<RouteInfo>, b: List<RouteInfo>): Boolean =
        a === b || (a.size == b.size && a.indices.all { a[it].route === b[it].route })
}
