package org.orbitmaps.app.stops

/**
 * The words the navigation HUD shows for a trip with stops: a line under the
 * arrival time in the trip pill (the next stop's arrival, the final one stays
 * in "Arrive ...") and one line per stop in the overview sheet. [clock] turns
 * "seconds from now" into the arrival time as shown ("14:05").
 */
object StopHud {
    /** "Next stop 2 of 3 - Cafe - 14:05", or null when no stop is left. */
    fun nextLine(trip: TripStops, legs: RouteLegs?, remainingS: Double, clock: (Double) -> String): String? {
        val row = StopEta.navigating(trip, legs, null, remainingS).firstOrNull { !it.destination } ?: return null
        return StopText.nextStop(trip.nextNumber, trip.total, row.name, clock(row.seconds))
    }

    /** One line per remaining stop and one for the destination: "Stop 2 - Cafe - 14:05", "Arrive - Home - 14:50". */
    fun overviewLines(trip: TripStops, legs: RouteLegs?, destination: String?, remainingS: Double, clock: (Double) -> String): List<String> =
        StopEta.navigating(trip, legs, destination, remainingS).map { r ->
            listOf(r.label, r.name.takeIf { it.isNotBlank() }, clock(r.seconds)).filterNotNull().joinToString(" · ")
        }
}
