package org.orbitmaps.app.transit

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.ui.about.AdaptedNotice
import org.orbitmaps.transit.Itinerary
import org.orbitmaps.transit.LatLon
import org.orbitmaps.transit.RideLeg
import org.orbitmaps.transit.RouterOptions
import org.orbitmaps.transit.TransitMode
import org.orbitmaps.transit.TransitPack
import org.orbitmaps.transit.TransitRouter
import org.orbitmaps.transit.WalkGraph
import org.orbitmaps.transit.WalkKind
import org.orbitmaps.transit.WalkLeg
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** One leg of a journey as the transit screen and the map draw it. */
sealed interface TransitLegUi {
    val startEpochSec: Long
    val endEpochSec: Long
    /** Map geometry: the walking straight line, or the ride's stop-to-stop line. */
    val line: List<LngLat>

    data class Walk(
        override val startEpochSec: Long,
        override val endEpochSec: Long,
        override val line: List<LngLat>,
        val meters: Int,
        val toName: String,
        val kind: WalkKind,
        /** Metro entrance to take at the end of this walk ("Gate 3"), see [TransitGates]. */
        val toGate: String? = null,
        /** Metro entrance this walk starts from after leaving a station ("Gate 2"). */
        val fromGate: String? = null,
        /** Walking time itself (seconds); a change's leg may last longer (the timetable's change time). */
        val walkSec: Int = (endEpochSec - startEpochSec).toInt(),
        /** True while [meters], [walkSec] and [line] are the straight-line estimate, false once routed on the streets. */
        val estimated: Boolean = true,
        /** A change: the feed's minimum change time between the two stops (GTFS transfers.txt), 0 when it gives none. */
        val minChangeSec: Int = 0,
        /** A change whose walk, routed on the streets, takes longer than the timetable leaves for it. */
        val tight: Boolean = false,
        /** The entrance the walk ends at, for the walking directions' destination ("Gate 3"); null at a stop or platform. */
        val toEntrance: String? = null,
        /** Whether the walk is step-free: true when routed step-free over the foot graph, null when not known. */
        val stepFree: Boolean? = null,
    ) : TransitLegUi {
        val minutes: Int get() = ((walkSec + 59) / 60).coerceAtLeast(if (meters > 0) 1 else 0)
    }

    data class Ride(
        override val startEpochSec: Long,
        override val endEpochSec: Long,
        override val line: List<LngLat>,
        val lineName: String,
        val mode: TransitMode,
        /** 0xRRGGBB: the feed's line colour, else a colour for the mode. */
        val color: Int,
        val textColor: Int,
        val headsign: String,
        val fromName: String,
        val toName: String,
        val platform: String,
        /** Stops ridden past between boarding and alighting. */
        val stopsBetween: Int,
        val agency: String,
        /** A change to the next vehicle at this very stop: the feed's minimum change time there, 0 when it gives none. */
        val changeHereSec: Int = 0,
        /** The vehicle's step-free status: 0 unknown, 1 accessible, 2 not (GTFS wheelchair_accessible). */
        val wheelchairAccessible: Int = 0,
    ) : TransitLegUi
}

/** A journey option: times, changes, walking and its legs. */
data class TransitOption(
    val startEpochSec: Long,
    val endEpochSec: Long,
    val transfers: Int,
    val walkMeters: Int,
    val legs: List<TransitLegUi>,
) {
    val durationMin: Int get() = ((endEpochSec - startEpochSec + 59) / 60).toInt()
    val rides: List<TransitLegUi.Ride> get() = legs.filterIsInstance<TransitLegUi.Ride>()
    val walkOnly: Boolean get() = rides.isEmpty()
}

/**
 * Journey options and whether a stop was within [walkReachMeters] of the start
 * and of the destination (without one the timetables could not be searched).
 */
data class TransitPlan(
    val options: List<TransitOption>,
    val stopNearStart: Boolean,
    val stopNearDestination: Boolean,
    val walkReachMeters: Double,
) {
    val searched: Boolean get() = stopNearStart && stopNearDestination
}

/**
 * Offline journey planning over one region's transit pack with transit-core's
 * RAPTOR (walking access and transfers included). Decode once per region
 * ([open], off the main thread), then [plan] per query: a few milliseconds on
 * a phone for a city pack, no network, no background work.
 */
class TransitPlanner(val pack: TransitPack, walkGraph: WalkGraph? = null) {
    // When a foot graph is given (the region's pedestrian network), access, egress and transfer
    // walks are routed over it — real distances and step-free paths — instead of straight lines.
    private val router = TransitRouter(pack, walkGraph)

    val zone: ZoneId get() = pack.timeZone
    val name: String get() = pack.name.ifEmpty { pack.region }
    val attribution: String get() = pack.attribution

    /** Some feed's licence asks for a note that the pack trimmed it (false for packs without licences). */
    val adapted: Boolean get() = AdaptedNotice.anyFeed(pack.meta)
    val firstDay: LocalDate get() = pack.firstServiceDay
    val lastDay: LocalDate get() = pack.lastServiceDay

    /**
     * The pack covers the day of [epochSec] in its own time zone, or the
     * small hours after its last day, when the last day's late trips still run
     * (GTFS times past 24:00 belong to the day before).
     */
    fun covers(epochSec: Long): Boolean {
        val local = Instant.ofEpochSecond(epochSec).atZone(zone)
        val day = local.toLocalDate()
        if (day == lastDay.plusDays(1) && local.toLocalTime().isBefore(LAST_NIGHT_ENDS)) return true
        return !day.isBefore(firstDay) && !day.isAfter(lastDay)
    }

    fun plan(from: LngLat, to: LngLat, departEpochSec: Long, options: RouterOptions = RouterOptions()): List<TransitOption> =
        search(from, to, departEpochSec, options).options

    /** Like [plan], and whether a stop was within walking reach of the start and of the destination. */
    fun search(from: LngLat, to: LngLat, departEpochSec: Long, options: RouterOptions = RouterOptions()): TransitPlan {
        val r = router.search(LatLon(from.lat, from.lon), LatLon(to.lat, to.lon), departEpochSec, options)
        return TransitPlan(r.itineraries.map { toOption(it, pack::minTransferSec) }, r.stopNearOrigin, r.stopNearDestination, options.maxAccessWalkMeters)
    }

    /** The pack's station entrances (GTFS location_type 2) as gates; none in packs built before them. */
    val entrances: List<org.orbitmaps.app.features.StationGate> by lazy { StationAccess.fromPack(pack.entrances) }

    companion object {
        /** Until when, after the pack's last day, its late-night trips may still be running. */
        private val LAST_NIGHT_ENDS: LocalTime = LocalTime.of(4, 0)

        fun open(file: File): TransitPlanner = TransitPlanner(TransitPack.open(file))

        /**
         * [it] as the screen shows it. [minTransfer] is the feed's minimum change
         * time between two stops of the pack (TransitPack.minTransferSec), for the
         * changes of the journey (see [TransitLegs.changeTimes]).
         */
        fun toOption(it: Itinerary, minTransfer: (Int, Int) -> Int = { _, _ -> 0 }): TransitOption {
            val changes = TransitLegs.changeTimes(it.legs, minTransfer)
            return TransitOption(
                startEpochSec = it.startEpochSec,
                endEpochSec = it.endEpochSec,
                transfers = it.transfers,
                walkMeters = it.walkMeters,
                legs = it.legs.mapIndexed { i, leg ->
                    when (leg) {
                        is WalkLeg -> TransitLegUi.Walk(
                            startEpochSec = leg.startEpochSec,
                            endEpochSec = leg.endEpochSec,
                            line = listOf(LngLat(leg.from.lon, leg.from.lat), LngLat(leg.to.lon, leg.to.lat)),
                            meters = leg.distanceMeters,
                            toName = leg.to.name,
                            kind = leg.kind,
                            walkSec = TransitLegs.estimatedWalkSec(leg.distanceMeters),
                            minChangeSec = changes[i],
                            stepFree = leg.stepFree,
                        )
                        is RideLeg -> TransitLegUi.Ride(
                            startEpochSec = leg.startEpochSec,
                            endEpochSec = leg.endEpochSec,
                            line = leg.stops.map { s -> LngLat(s.place.lon, s.place.lat) },
                            lineName = leg.lineName,
                            mode = leg.mode,
                            color = leg.color ?: modeColor(leg.mode),
                            textColor = leg.textColor ?: if (leg.color == null) 0xFFFFFF else contrastText(leg.color!!),
                            headsign = leg.headsign,
                            fromName = leg.from.name,
                            toName = leg.to.name,
                            platform = leg.from.platform,
                            stopsBetween = leg.intermediateStops.size,
                            agency = leg.agency,
                            changeHereSec = changes[i],
                            wheelchairAccessible = leg.wheelchairAccessible,
                        )
                    }
                },
            )
        }

        /** Colours for lines whose feed has none, one per kind of vehicle (readable on day and night maps). */
        fun modeColor(mode: TransitMode): Int = when (mode) {
            TransitMode.SUBWAY, TransitMode.MONORAIL -> 0x2563EB
            TransitMode.RAIL -> 0x7C3AED
            TransitMode.TRAM, TransitMode.CABLE_TRAM -> 0xDC2626
            TransitMode.BUS, TransitMode.TROLLEYBUS, TransitMode.COACH -> 0x059669
            TransitMode.FERRY -> 0x0891B2
            TransitMode.AERIAL_LIFT, TransitMode.FUNICULAR -> 0xD97706
            TransitMode.AIR, TransitMode.OTHER -> 0x4B5563
        }

        /** Black or white text, whichever reads better on [rgb]. */
        fun contrastText(rgb: Int): Int {
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            return if (0.299 * r + 0.587 * g + 0.114 * b > 160) 0x111827 else 0xFFFFFF
        }

        fun modeLabel(mode: TransitMode): String = when (mode) {
            TransitMode.SUBWAY -> "Metro"
            TransitMode.RAIL -> "Train"
            TransitMode.TRAM -> "Tram"
            TransitMode.CABLE_TRAM -> "Cable tram"
            TransitMode.BUS -> "Bus"
            TransitMode.TROLLEYBUS -> "Trolleybus"
            TransitMode.COACH -> "Coach"
            TransitMode.FERRY -> "Ferry"
            TransitMode.AERIAL_LIFT -> "Cable car"
            TransitMode.FUNICULAR -> "Funicular"
            TransitMode.MONORAIL -> "Monorail"
            TransitMode.AIR -> "Flight"
            TransitMode.OTHER -> "Transit"
        }
    }
}
