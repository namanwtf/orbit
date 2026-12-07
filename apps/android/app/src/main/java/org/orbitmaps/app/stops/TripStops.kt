package org.orbitmaps.app.stops

import org.orbitmaps.app.Place
import org.orbitmaps.app.geo.LngLat

/**
 * "Arrived at stop 1 of 3 - Name": the short moment at an intermediate stop.
 * It stays until "Continue" is tapped, or by itself a few seconds after the
 * car drives off ([update]).
 */
data class StopArrival(
    /** 1-based number of the stop reached. */
    val number: Int,
    val total: Int,
    val name: String,
    val atMs: Long,
    /** Since when the car has been moving (null while standing). */
    val movingSinceMs: Long? = null,
) {
    val title: String get() = "Arrived at stop $number of $total"

    val spoken: String get() = "You have reached your stop, $name"

    /** This moment as of [nowMs] with the car at [speedMps]; null when it is over (the trip goes on). */
    fun update(nowMs: Long, speedMps: Double): StopArrival? {
        val moving = speedMps >= DRIVE_OFF_MPS
        val since = if (moving) (movingSinceMs ?: nowMs) else null
        if (since != null && nowMs - since >= DRIVE_OFF_MS && nowMs - atMs >= MIN_SHOWN_MS) return null
        return if (since == movingSinceMs) this else copy(movingSinceMs = since)
    }

    companion object {
        /** Faster than a walk counts as driving off. */
        const val DRIVE_OFF_MPS = 3.0

        /** Driving off for this long ends the moment. */
        const val DRIVE_OFF_MS = 4_000L

        /** Never gone sooner than this, so the words can be read. */
        const val MIN_SHOWN_MS = 2_500L
    }
}

/**
 * The stops of a trip being navigated: those still to reach ([remaining], the
 * next first; the destination is not among them), how many were reached
 * ([done]), and the arrival moment in progress.
 *
 * [legBase] is [done] when the current route was computed: that route's legs
 * start at the stop after it, so the next stop's leg is [nextLeg].
 */
data class TripStops(
    val remaining: List<Place> = emptyList(),
    val done: Int = 0,
    val legBase: Int = 0,
    val arrival: StopArrival? = null,
    /** Where the stop reached last on this route is (stops/LegEnd: Ferrostar can complete its leg just after). */
    val lastReached: LngLat? = null,
) {
    /** Intermediate stops of the whole trip, reached or not. */
    val total: Int get() = done + remaining.size

    val next: Place? get() = remaining.firstOrNull()

    /** Index of the next stop's leg in the current route's [RouteLegs]. */
    val nextLeg: Int get() = (done - legBase).coerceAtLeast(0)

    /** 1-based number of the next stop in the whole trip. */
    val nextNumber: Int get() = done + 1

    /** The first remaining stop reached at [nowMs]. */
    fun reached(nowMs: Long): TripStops {
        val stop = remaining.firstOrNull() ?: return this
        val n = done + 1
        return copy(remaining = remaining.drop(1), done = n, arrival = StopArrival(n, total, stop.name, nowMs), lastReached = stop.position)
    }

    /** A new route was computed from here: its first leg is the next stop's. */
    fun rebased(): TripStops = if (legBase == done) this else copy(legBase = done)

    /** The arrival moment is over. */
    fun continued(): TripStops = if (arrival == null) this else copy(arrival = null)
}

/** Leg advance decisions of a trip with stops. */
object LegAdvance {
    /**
     * Has the car reached the next stop? The route's progress [travelledM] (its
     * length minus the distance left, in Ferrostar's metres) is within [radiusM] of
     * the end of the next stop's leg. Never true for the last leg (the destination
     * has its own arrival) or when the legs are not known.
     */
    fun reachedNext(trip: TripStops, legs: RouteLegs?, travelledM: Double, radiusM: Double): Boolean {
        if (trip.remaining.isEmpty() || legs == null) return false
        val leg = trip.nextLeg
        if (leg >= legs.count - 1) return false
        return legs.endsM[leg] - travelledM <= radiusM
    }
}

/** ETAs to the stops of a trip, for the route sheet, the overview and the trip pill. */
object StopEta {
    /** One line: a stop (or the destination) and the seconds to it. */
    data class Row(val label: String, val name: String, val seconds: Double, val destination: Boolean)

    /** Seconds from now to the end of a leg, given what is left of the whole route. */
    fun secondsToLegEnd(legEndS: Double, totalS: Double, remainingS: Double): Double =
        (remainingS - (totalS - legEndS)).coerceAtLeast(0.0)

    /**
     * While navigating: a row per remaining stop and one for the destination. [remainingS] is
     * the time left on the whole route; the legs are those of the current route.
     */
    fun navigating(trip: TripStops, legs: RouteLegs?, destination: String?, remainingS: Double): List<Row> {
        if (trip.remaining.isEmpty() || legs == null) return emptyList()
        val rows = ArrayList<Row>()
        trip.remaining.forEachIndexed { i, stop ->
            val leg = trip.nextLeg + i
            if (leg >= legs.count - 1) return@forEachIndexed
            rows.add(Row("Stop ${trip.nextNumber + i}", stop.name, secondsToLegEnd(legs.endsS[leg], legs.durationS, remainingS), false))
        }
        rows.add(Row("Arrive", destination.orEmpty(), remainingS, true))
        return rows
    }

    /** In the route preview: a row per stop, seconds from the start, and the destination. */
    fun preview(stops: List<Place>, legs: RouteLegs?, destination: String?): List<Row> {
        if (stops.isEmpty() || legs == null || legs.count < stops.size + 1) return emptyList()
        val rows = stops.mapIndexed { i, s -> Row("Stop ${i + 1}", s.name, legs.endsS[i], false) }
        return rows + Row("Arrive", destination.orEmpty(), legs.durationS, true)
    }
}
