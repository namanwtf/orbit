package org.orbitmaps.transit

import java.time.LocalDate

/** A point an itinerary passes: a stop of the pack, or the query's own origin/destination. */
public data class Place(
    val name: String,
    val lat: Double,
    val lon: Double,
    /** Stop index in the pack, or -1 for a free coordinate. */
    val stop: Int = -1,
    val gtfsStopId: String = "",
    val platform: String = "",
    /** Step-free boarding at this stop: 0 unknown, 1 accessible, 2 not (GTFS wheelchair_boarding); 0 for a free coordinate. */
    val wheelchair: Int = 0,
    /** Name of the parent station when the stop is a platform of one, else empty. */
    val stationName: String = "",
    /** Id of the parent station (matches [StationEntrance.stationId]), else empty. */
    val stationId: String = "",
)

/** A vehicle's call at a stop; times are epoch seconds. */
public data class StopCall(val place: Place, val arrivalEpochSec: Long, val departureEpochSec: Long)

public sealed interface Leg {
    public val from: Place
    public val to: Place
    public val startEpochSec: Long
    public val endEpochSec: Long
    public val durationSec: Long get() = endEpochSec - startEpochSec
}

public enum class WalkKind { ACCESS, TRANSFER, EGRESS, DIRECT }

/**
 * Walking. [distanceMeters] is the straight line times the router's detour
 * factor, or, when the query ran over a [WalkGraph], the real distance on that
 * pedestrian graph; the app may still replace the geometry with a route from
 * the on-device street router.
 */
public data class WalkLeg(
    override val from: Place,
    override val to: Place,
    override val startEpochSec: Long,
    override val endEpochSec: Long,
    val distanceMeters: Int,
    val kind: WalkKind,
    /**
     * Whether this walk is step-free: true when it was routed over a
     * [WalkGraph] using only step-free edges, false when the routed path needs
     * steps, null when it is a straight-line estimate (unknown).
     */
    val stepFree: Boolean? = null,
) : Leg

public data class RideLeg(
    override val from: Place,
    override val to: Place,
    override val startEpochSec: Long,
    override val endEpochSec: Long,
    val mode: TransitMode,
    val routeShortName: String,
    val routeLongName: String,
    /** 0xRRGGBB, or null when the feed has none (the app picks a mode colour). */
    val color: Int?,
    val textColor: Int?,
    val agency: String,
    val headsign: String,
    /** Boarding stop, intermediate stops and alighting stop, in order. */
    val stops: List<StopCall>,
    val tripId: String,
    val routeId: String,
    /** GTFS service day the trip belongs to (trips after midnight belong to the day before). */
    val serviceDate: LocalDate,
    /** The vehicle: 0 unknown, 1 wheelchair accessible, 2 not accessible (GTFS trips.txt wheelchair_accessible). */
    val wheelchairAccessible: Int = 0,
) : Leg {
    val lineName: String get() = routeShortName.ifEmpty { routeLongName }
    val intermediateStops: List<StopCall> get() = if (stops.size > 2) stops.subList(1, stops.size - 1) else emptyList()
}

public data class Itinerary(val legs: List<Leg>) {
    init {
        require(legs.isNotEmpty()) { "an itinerary has at least one leg" }
    }

    val startEpochSec: Long get() = legs.first().startEpochSec
    val endEpochSec: Long get() = legs.last().endEpochSec
    val durationSec: Long get() = endEpochSec - startEpochSec
    val rides: List<RideLeg> get() = legs.filterIsInstance<RideLeg>()
    val transfers: Int get() = (rides.size - 1).coerceAtLeast(0)
    val walkMeters: Int get() = legs.sumOf { (it as? WalkLeg)?.distanceMeters ?: 0 }
    val walkSec: Long get() = legs.sumOf { if (it is WalkLeg) it.durationSec else 0L }
}

/** Options for a query. Defaults suit a city on foot at an unhurried pace. */
public data class RouterOptions(
    val walkSpeedMps: Double = 1.3,
    /** Straight-line distance x this ~ distance on the street network. */
    val walkDetourFactor: Double = 1.25,
    val maxAccessWalkMeters: Double = 1000.0,
    val maxEgressWalkMeters: Double = 1000.0,
    /** Offer a walk-only option when origin and destination are this close. */
    val maxDirectWalkMeters: Double = 2500.0,
    /** Consider at most this many access/egress stops (the nearest). */
    val maxAccessStops: Int = 48,
    val maxTransfers: Int = 5,
    /** Extra time on every vehicle-to-vehicle change. */
    val transferSlackSec: Int = 60,
    /**
     * Journeys taking longer than this (from leaving to arriving) are not
     * searched. Long enough for long-distance rail and coach within a region,
     * still a bound on the search.
     */
    val maxTripDurationSec: Int = 12 * 3600,
    /** How many departure options [TransitRouter.plan] tries to return. */
    val itineraries: Int = 3,
    /**
     * Step-free journeys: never board or alight at a stop marked inaccessible
     * (GTFS stops.txt wheelchair_boarding = 2) and never ride a trip marked
     * inaccessible (trips.txt wheelchair_accessible = 2). Unknown counts as usable.
     */
    val stepFree: Boolean = false,
    /** Restrict to these modes; null means all. */
    val modes: Set<TransitMode>? = null,
) {
    init {
        require(walkSpeedMps > 0 && walkDetourFactor >= 1.0) { "bad walking parameters" }
        require(maxTransfers in 0..15) { "maxTransfers must be 0..15" }
        require(itineraries >= 1) { "itineraries must be >= 1" }
        // A search sees three service days (yesterday, today, tomorrow); longer bounds mean nothing.
        require(maxTripDurationSec in 1..MAX_TRIP_DURATION_SEC) { "maxTripDurationSec must be 1..$MAX_TRIP_DURATION_SEC" }
    }

    internal fun walkSec(meters: Double): Int = kotlin.math.ceil(meters * walkDetourFactor / walkSpeedMps).toInt()

    /** Walking time for a real on-graph distance (already the walked length, so no detour factor). */
    internal fun graphWalkSec(meters: Double): Int = kotlin.math.ceil(meters / walkSpeedMps).toInt()

    public companion object {
        /** The longest [maxTripDurationSec] accepted: two days. */
        public const val MAX_TRIP_DURATION_SEC: Int = 2 * 86400
    }
}
