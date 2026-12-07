package org.orbitmaps.transit

import org.orbitmaps.transit.internal.INF
import org.orbitmaps.transit.internal.Journey
import org.orbitmaps.transit.internal.NO_PICKUP
import org.orbitmaps.transit.internal.Raptor
import org.orbitmaps.transit.internal.ServiceDays
import java.time.Instant
import java.time.LocalDate
import kotlin.math.roundToInt

/** A vehicle leaving a stop, for station boards. */
public data class Departure(
    val stop: Int,
    val route: Route,
    val headsign: String,
    val departureEpochSec: Long,
    val tripId: String,
    val serviceDate: LocalDate,
    /** 0 unknown, 1 wheelchair accessible, 2 not accessible (GTFS trips.txt wheelchair_accessible). */
    val wheelchairAccessible: Int = 0,
)

/**
 * The result of [TransitRouter.search]: the [itineraries] (as [TransitRouter.plan]
 * returns them), and whether any stop was within walking reach of the origin
 * and of the destination. Without one on either side no timetable search ran,
 * so an empty (or walk-only) result means "no stop near", not "no connection".
 */
public data class PlanResult(
    val itineraries: List<Itinerary>,
    val stopNearOrigin: Boolean,
    val stopNearDestination: Boolean,
) {
    val searched: Boolean get() = stopNearOrigin && stopNearDestination
}

/**
 * Offline journey planner over one [TransitPack]: walking access/egress from
 * coordinates, RAPTOR over the timetable, walking transfers between stops.
 * Calls are synchronised; create one router per pack and reuse it (it keeps
 * its working arrays between queries, so steady-state queries do not allocate
 * per stop).
 */
public class TransitRouter(public val pack: TransitPack) {
    private val raptor = Raptor(pack)

    /**
     * Itineraries from [from] to [to] leaving at or after [departEpochSec]:
     * the Pareto set over (arrival, transfers) for up to [RouterOptions.itineraries]
     * successive departures, plus a walk-only option when it is short enough.
     * Sorted by arrival time; a transit itinerary that leaves earlier, arrives
     * later and changes at least as often as another is dropped, as is one
     * slower than walking.
     */
    public fun plan(from: LatLon, to: LatLon, departEpochSec: Long, options: RouterOptions = RouterOptions()): List<Itinerary> =
        search(from, to, departEpochSec, options).itineraries

    /**
     * Like [plan], and also says whether the timetable could be searched at
     * all: it cannot when no stop is within walking reach of [from]
     * ([RouterOptions.maxAccessWalkMeters]) or of [to] ([RouterOptions.maxEgressWalkMeters]).
     */
    @Synchronized
    public fun search(from: LatLon, to: LatLon, departEpochSec: Long, options: RouterOptions = RouterOptions()): PlanResult {
        val accessM = nearby(from, options.maxAccessWalkMeters, options.maxAccessStops)
        val egressM = nearby(to, options.maxEgressWalkMeters, options.maxAccessStops)
        val access = accessM.map { it.first to options.walkSec(it.second) }
        val egress = egressM.map { it.first to options.walkSec(it.second) }
        val accessMeters = accessM.associate { it.first to it.second }
        val egressMeters = egressM.associate { it.first to it.second }
        val origin = Place("", from.lat, from.lon)
        val destination = Place("", to.lat, to.lon)

        val out = ArrayList<Itinerary>()
        val direct = Geo.distanceMeters(from.lat, from.lon, to.lat, to.lon)
        val walkOnly = if (direct <= options.maxDirectWalkMeters) {
            val sec = options.walkSec(direct)
            Itinerary(listOf(WalkLeg(origin, destination, departEpochSec, departEpochSec + sec, (direct * options.walkDetourFactor).roundToInt(), WalkKind.DIRECT)))
        } else {
            null
        }

        if (access.isNotEmpty() && egress.isNotEmpty()) {
            val seen = HashSet<List<Int>>()
            var t = departEpochSec
            var departures = 0
            var searches = 0
            while (departures < options.itineraries && searches < options.itineraries * 3) {
                searches++
                val days = ServiceDays(pack, Instant.ofEpochSecond(t).atZone(pack.timeZone).toLocalDate())
                val t0 = (t - days.dayStartEpoch).toInt()
                val journeys = raptor.search(days, t0, access, egress, options)
                if (journeys.isEmpty()) break
                var next = Long.MAX_VALUE
                var fresh = false
                for (j in journeys) {
                    raptor.departLater(j)
                    val leave = days.dayStartEpoch + raptor.departure(j)
                    next = minOf(next, leave + 60)
                    val signature = j.rides.flatMap { listOf(it.trip, days.dates[it.day].toEpochDay().toInt(), it.boardPos, it.alightPos) }
                    if (seen.add(signature)) {
                        out.add(toItinerary(j, days, origin, destination, accessMeters, egressMeters, options))
                        fresh = true
                    }
                }
                if (fresh) departures++
                t = maxOf(next, t + 60)
            }
        }

        var transit: List<Itinerary> = out
        if (walkOnly != null) transit = transit.filter { it.durationSec < walkOnly.durationSec }
        transit = transit.filter { b ->
            transit.none { a ->
                a !== b && a.startEpochSec >= b.startEpochSec && a.endEpochSec <= b.endEpochSec && a.transfers <= b.transfers &&
                    (a.startEpochSec > b.startEpochSec || a.endEpochSec < b.endEpochSec || a.transfers < b.transfers)
            }
        }
        // Walking is always offered when short enough: no wait, no ticket.
        val result = if (walkOnly != null) transit + walkOnly else transit
        return PlanResult(
            result.sortedWith(compareBy({ it.endEpochSec }, { it.transfers }, { -it.startEpochSec })),
            stopNearOrigin = accessM.isNotEmpty(),
            stopNearDestination = egressM.isNotEmpty(),
        )
    }

    /** Next departures from [stop] within [windowSec], soonest first. */
    @Synchronized
    public fun departures(stop: Int, fromEpochSec: Long, limit: Int = 12, windowSec: Int = 3 * 3600): List<Departure> {
        val days = ServiceDays(pack, Instant.ofEpochSecond(fromEpochSec).atZone(pack.timeZone).toLocalDate())
        val t0 = (fromEpochSec - days.dayStartEpoch).toInt()
        val until = t0 + windowSec
        val out = ArrayList<Departure>()
        for (j in pack.stopPatStart[stop] until pack.stopPatStart[stop + 1]) {
            val p = pack.stopPatPattern[j]
            val pos = pack.stopPatPos[j]
            val base = pack.patternStopStart[p]
            if (pos == pack.patternStopStart[p + 1] - base - 1) continue
            if (pack.patternFlags[base + pos].toInt() and NO_PICKUP != 0) continue
            val a = pack.patternTripStart[p]
            val b = pack.patternTripStart[p + 1]
            for (o in 0..2) {
                val di = days.dayIndex[o]
                val target = t0 - days.shift[o]
                var lo = a
                var hi = b
                while (lo < hi) {
                    val mid = (lo + hi) ushr 1
                    if (pack.departure(mid, pos) < target) lo = mid + 1 else hi = mid
                }
                var found = 0
                for (t in lo until b) {
                    val d = pack.departure(t, pos) + days.shift[o]
                    if (d > until || found >= limit) break
                    if (!pack.active(pack.tripService[t], di)) continue
                    found++
                    out.add(
                        Departure(
                            stop, pack.route(pack.patternRoute[p]), pack.str(pack.patternHeadsign[p]),
                            days.dayStartEpoch + d, pack.tripGtfsId(t), days.dates[o], pack.tripWheelchair(t),
                        ),
                    )
                }
            }
        }
        out.sortWith(compareBy({ it.departureEpochSec }, { it.route.index }))
        return if (out.size > limit) out.subList(0, limit).toList() else out
    }

    private fun nearby(p: LatLon, radius: Double, limit: Int): List<Pair<Int, Double>> =
        pack.nearbyStops(p.lat, p.lon, radius, limit)

    private fun stopPlace(s: Int): Place {
        val st = pack.stop(s)
        return Place(st.name, st.lat, st.lon, s, st.gtfsId, st.platform)
    }

    private fun toItinerary(
        j: Journey,
        days: ServiceDays,
        origin: Place,
        destination: Place,
        accessMeters: Map<Int, Double>,
        egressMeters: Map<Int, Double>,
        options: RouterOptions,
    ): Itinerary {
        fun abs(t: Int): Long = days.dayStartEpoch + t
        val legs = ArrayList<Leg>()
        val firstDep = raptor.rideDeparture(j.rides.first())
        val accessDist = accessMeters.getValue(j.accessStop)
        if (accessDist >= 1.0) {
            legs.add(
                WalkLeg(origin, stopPlace(j.accessStop), abs(firstDep - j.accessSec), abs(firstDep), (accessDist * options.walkDetourFactor).roundToInt(), WalkKind.ACCESS),
            )
        }
        for ((i, r) in j.rides.withIndex()) {
            val p = pack.tripPattern[r.trip]
            val base = pack.patternStopStart[p]
            val route = pack.route(pack.patternRoute[p])
            val calls = (r.boardPos..r.alightPos).map { pos ->
                StopCall(
                    stopPlace(pack.patternStops[base + pos]),
                    abs(pack.arrival(r.trip, pos) + days.shift[r.day]),
                    abs(pack.departure(r.trip, pos) + days.shift[r.day]),
                )
            }
            legs.add(
                RideLeg(
                    from = calls.first().place,
                    to = calls.last().place,
                    startEpochSec = calls.first().departureEpochSec,
                    endEpochSec = calls.last().arrivalEpochSec,
                    mode = route.mode,
                    routeShortName = route.shortName,
                    routeLongName = route.longName,
                    color = route.color,
                    textColor = route.textColor,
                    agency = route.agency.name,
                    headsign = pack.str(pack.patternHeadsign[p]),
                    stops = calls,
                    tripId = pack.tripGtfsId(r.trip),
                    routeId = route.gtfsId,
                    serviceDate = days.dates[r.day],
                    wheelchairAccessible = pack.tripWheelchair(r.trip),
                ),
            )
            if (i < j.rides.size - 1) {
                val next = j.rides[i + 1]
                val fromStop = pack.patternStops[base + r.alightPos]
                val toStop = pack.patternStops[pack.patternStopStart[pack.tripPattern[next.trip]] + next.boardPos]
                if (fromStop != toStop) {
                    val walk = raptor.walkBetween(fromStop, toStop, options)
                    val meters = transferMeters(fromStop, toStop)
                    val start = abs(raptor.rideArrival(r))
                    legs.add(WalkLeg(calls.last().place, stopPlace(toStop), start, start + walk, (meters * options.walkDetourFactor).roundToInt(), WalkKind.TRANSFER))
                }
            }
        }
        val egressDist = egressMeters.getValue(j.egressStop)
        if (egressDist >= 1.0) {
            val start = abs(j.arrival - j.egressSec)
            legs.add(WalkLeg(stopPlace(j.egressStop), destination, start, start + j.egressSec, (egressDist * options.walkDetourFactor).roundToInt(), WalkKind.EGRESS))
        }
        return Itinerary(legs)
    }

    private fun transferMeters(from: Int, to: Int): Int {
        for (x in pack.xferStart[from] until pack.xferStart[from + 1]) if (pack.xferTarget[x] == to) return pack.xferMeters[x]
        return INF
    }
}
