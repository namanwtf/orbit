package org.orbitmaps.app.stops

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine

/**
 * Ferrostar reports a trip complete at the end of a leg, at a stop, as it does at the destination.
 * This tells the two apart by where the trip stands: the place it completed at is the nearest of the
 * destination, the next stop and the stop reached last. A stop close to the destination (a school
 * run's last drop, 200 m before home) is still a stop, and a destination reached with a stop missed
 * on the way does not turn the trip round. A distance that is not known never counts as arrival.
 * Pure, so it is tested without a phone.
 */
object LegEnd {
    /** With no position, a Complete with less than this left on the route is the arrival. */
    const val MIN_LEFT_M = 300.0

    sealed interface Outcome

    /** The destination is reached: the trip ends. */
    data object Arrived : Outcome

    /**
     * A leg ended at a stop: the trip goes on through the stops still ahead. [reachedNow]: the stop
     * is the next one, which this Complete counts as reached; else it is the one already reached.
     */
    data class AtStop(val reachedNow: Boolean) : Outcome

    /**
     * [here]: the last position (null when there is none); [remainingM]: what was left of the route,
     * null when not known; [next]: the next stop; [lastReached]: the stop reached last on this route
     * (it can count as reached a little before Ferrostar completes its leg); [destination]: where the
     * trip ends (its station entrance when it walks to one).
     */
    fun of(here: LngLat?, remainingM: Double?, next: LngLat?, lastReached: LngLat?, destination: LngLat): Outcome {
        if (next == null && lastReached == null) return Arrived
        if (here != null) {
            val toEnd = haversine(here, destination)
            val toNext = next?.let { haversine(here, it) } ?: Double.MAX_VALUE
            val toLast = lastReached?.let { haversine(here, it) } ?: Double.MAX_VALUE
            return when {
                toEnd < minOf(toNext, toLast) -> Arrived
                toNext <= toLast -> AtStop(reachedNow = true)
                else -> AtStop(reachedNow = false)
            }
        }
        // No position: every stop already counted, or close to the end of the route, is the arrival.
        if (next == null) return Arrived
        if (remainingM != null && remainingM < MIN_LEFT_M) return Arrived
        return AtStop(reachedNow = true)
    }

    /**
     * For a trip followed without its screen (nav/NavigationEngine): the waypoints still ahead after
     * Ferrostar completed at [here] ([ahead]: the stops still to reach, then the end), or null when it
     * is the arrival. Only the next stop can be the one completed: nothing else counts stops there.
     */
    fun onward(ahead: List<LngLat>, here: LngLat?): List<LngLat>? {
        if (ahead.size < 2) return null
        return when (of(here, null, ahead.first(), null, ahead.last())) {
            Arrived -> null
            is AtStop -> ahead.drop(1)
        }
    }
}
