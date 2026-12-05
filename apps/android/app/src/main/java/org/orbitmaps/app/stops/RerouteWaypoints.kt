package org.orbitmaps.app.stops

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine

/**
 * Which waypoints a route request goes through. The app's own requests carry
 * their stops; a reroute that Ferrostar starts by itself goes through the
 * stops still to reach on the trip (so a stop that was already reached is
 * never added again), then the destination.
 */
object RerouteWaypoints {
    /** The trip's last point must be this close to the request's, else the trip list is out of date. */
    private const val SAME_DESTINATION_M = 60.0

    /**
     * [asked]: what the caller (Ferrostar) passes; [trip]: the stops still to reach and then
     * the destination, as the app keeps them. Returns [asked] itself when it stands.
     */
    fun choose(asked: List<LngLat>, trip: List<LngLat>, explicit: Boolean): List<LngLat> {
        if (explicit || trip.size < 2 || asked.isEmpty()) return asked
        if (haversine(trip.last(), asked.last()) > SAME_DESTINATION_M) return asked
        return trip
    }
}
