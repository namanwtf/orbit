package org.orbitmaps.app.stops

/** The words of the multi-stop flows (on screen and, where noted, spoken). */
object StopText {
    fun pickHint(): String = "Pick a stop: search for a place, open Saved, or long-press the map."

    fun searching(name: String): String = "Adding stop: $name..."

    fun added(name: String): String = "Stop added: $name is your next stop."

    fun addedSpoken(name: String): String = "Stop added: $name."

    fun noRoute(name: String): String = "No route through $name. Your trip is unchanged."

    fun reordered(): String = "Stops reordered to shorten the trip."

    fun alreadyBest(): String = "The stops are already in a good order."

    fun optimiseNeedsStart(): String = "Orbit needs your position or the map centre to order the stops."

    /** "Stop 2 of 3". */
    fun position(number: Int, total: Int): String = "Stop $number of $total"

    /** The HUD's line under the arrival time: "Next stop 2 of 3 - Cafe, 14:05". */
    fun nextStop(number: Int, total: Int, name: String, clock: String): String = "Next stop $number of $total · $name · $clock"

    fun continuingTrip(): String = "Continuing to the next stop."

    /** The button in the route overview while navigating a trip with stops. */
    const val SKIP_NEXT = "Skip next stop"

    fun skipping(name: String): String = "Skipping $name..."

    /** On screen and spoken once the trip is on the new route. */
    fun skipped(name: String): String = "Skipped $name."

    fun skipFailed(name: String): String = "No route without $name. Your trip is unchanged."

    /** Guidance stopped at a stop and no route on was found: the trip has ended there. */
    fun legFailed(name: String): String = "No route on to $name from here, so guidance has ended. Ask for directions again to carry on."

    const val LEG_FAILED_SPOKEN = "No route on from here. Guidance has ended."

    /** Said at a stop of a trip followed without its screen, where the stop's name is not kept. */
    const val REACHED_SPOKEN = "You have reached your stop."
}
