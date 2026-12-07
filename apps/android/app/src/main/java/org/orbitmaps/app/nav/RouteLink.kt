package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.geo.pointAlong

/**
 * The thin dotted link from the car to where the route ahead starts, while the car is apart
 * from a route it has not reached yet: a reroute or a trip started from a car park, a field, a
 * fix on the water, the route beginning on the nearest road (map/RouteExtras.ROUTE_LINK).
 *
 * Shown once the car is more than [SHOW_M] from that point, hidden again within [HIDE_M] (so a
 * car near the threshold does not blink it on and off), and for the rest of the route once the
 * car is drawn on the route line: it never shows while driving the route, a service road beside
 * it included. Called once per fix (the drive screen keys it on the HUD), so the map gets at most
 * one small GeoJSON update per fix while it shows and none while it is hidden.
 *
 * Not thread-safe: the main thread only.
 */
class RouteLink {
    private var route: Any? = null
    private var joined = false
    private var shown = false

    /**
     * The link for one fix, or null for none.
     *
     * @param routeKey the route being followed (another one starts again), null for none (hidden).
     * @param car the car as drawn.
     * @param onLine the car is drawn on the route line.
     * @param ahead where the route ahead starts (Ferrostar's progress along it), asked only when needed.
     */
    fun update(routeKey: Any?, car: LngLat?, onLine: Boolean, ahead: () -> LngLat?): List<LngLat>? {
        if (routeKey == null || car == null) return hide()
        if (routeKey !== route) {
            route = routeKey
            joined = false
            shown = false
        }
        if (onLine) joined = true
        if (joined) return hide()
        val to = ahead() ?: return hide()
        val d = haversine(car, to)
        shown = d > (if (shown) HIDE_M else SHOW_M)
        return if (shown) listOf(car, to) else null
    }

    /** [update] for the drive screen: [hud]'s car and its progress along [route]. */
    fun update(route: RouteInfo?, hud: HudState?): List<LngLat>? =
        update(route?.takeIf { hud != null }, hud?.position, hud?.onRouteLine == true) {
            if (route == null || hud == null || route.line.size < 2) null else pointAlong(route.line, route.cum, hud.travelled).first
        }

    private fun hide(): List<LngLat>? {
        shown = false
        return null
    }

    companion object {
        /** Farther than this from the route ahead, the link shows. */
        const val SHOW_M = 15.0

        /** Once shown, it goes within this. */
        const val HIDE_M = 10.0
    }
}
