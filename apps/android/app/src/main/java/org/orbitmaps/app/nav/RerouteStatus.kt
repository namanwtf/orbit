package org.orbitmaps.app.nav

import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.TripState

/** What the turn card says while the car is off the route (NavigationEngine.rerouteFailed). */
object RerouteStatus {
    const val REROUTING = "Rerouting…"

    /** The last reroute found no route; Ferrostar keeps trying as the car moves on. */
    const val NO_ROUTE = "Can't find a new route here"

    /** The line in place of the "Then" pill while rerouting. */
    fun line(failed: Boolean): String = if (failed) NO_ROUTE else REROUTING

    /** A position on the route again: an earlier failed reroute no longer applies. */
    fun backOnRoute(trip: TripState): Boolean = trip is TripState.Navigating && trip.deviation is RouteDeviation.NoDeviation
}
