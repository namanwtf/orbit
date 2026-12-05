package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine

/**
 * Where a route starts, or why there is no route to ask for. Pure.
 *
 * - With a GPS fix the route starts there; a destination within [HERE_M] of
 *   it is where the user already is, and gets no 0 m "route".
 * - Without a fix the map centre stands in for the start only when the user
 *   moved the map away from the destination (at least [MAP_START_MIN_M]):
 *   opening a place card centres the map on the place, so its centre then is
 *   the destination itself, and a route from there is 0 m long (Start would
 *   say "You have arrived" at once).
 */
object RouteOrigin {
    /** A destination this close to the fix is "here". */
    const val HERE_M = 30.0

    /** Without a fix, the map centre is a start only this far from the destination. */
    const val MAP_START_MIN_M = 200.0

    const val ALREADY_HERE = "You are already here."
    const val NO_LOCATION = "Turn on location to start from where you are, or move the map to your starting point and tap Directions."
    const val NO_FIX_YET = "Waiting for your position. Try again in a moment, or move the map to your starting point and tap Directions."

    sealed interface Choice {
        /** Route from [at]; [fromFix] is false when it is the map centre. */
        data class Start(val at: LngLat, val fromFix: Boolean) : Choice

        /** No route: [message] says why, in plain words. */
        data class Refuse(val message: String) : Choice
    }

    /**
     * @param fix the GPS position, or null.
     * @param mapCentre where the map is looking, or null.
     * @param hasStops stops before the destination: a round trip back to where you are is a real route.
     * @param hasPermission location is allowed (decides which "no position" message is right).
     */
    fun pick(fix: LngLat?, mapCentre: LngLat?, destination: LngLat, hasStops: Boolean, hasPermission: Boolean): Choice {
        if (fix != null) {
            return if (!hasStops && haversine(fix, destination) < HERE_M) Choice.Refuse(ALREADY_HERE) else Choice.Start(fix, fromFix = true)
        }
        if (mapCentre != null && haversine(mapCentre, destination) >= MAP_START_MIN_M) return Choice.Start(mapCentre, fromFix = false)
        return Choice.Refuse(if (hasPermission) NO_FIX_YET else NO_LOCATION)
    }

    /** A route this short (with no stops) goes nowhere: Start is refused instead of arriving at once. */
    fun tooShort(lengthM: Double, hasStops: Boolean): Boolean = !hasStops && lengthM < HERE_M

    /**
     * A fix good enough to start a trip from a shortcut: taken within [maxAgeMs] of [nowMs] (a cached
     * position from hours ago, or none, would start the route somewhere else and reroute at once).
     */
    fun freshFix(fixTimeMs: Long?, nowMs: Long, maxAgeMs: Long = FRESH_FIX_MS): Boolean =
        fixTimeMs != null && nowMs - fixTimeMs in -maxAgeMs..maxAgeMs

    /** How old a fix may be to start a trip from a shortcut. */
    const val FRESH_FIX_MS = 60_000L
}
