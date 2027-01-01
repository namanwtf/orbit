package org.orbitmaps.transit.internal

import org.orbitmaps.transit.RouterOptions
import org.orbitmaps.transit.TransitPack
import org.orbitmaps.transit.WalkGraph
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

internal const val INF = Int.MAX_VALUE
internal const val NO_PICKUP = 1
internal const val NO_DROPOFF = 2

/**
 * Times in a query are seconds relative to the start of service day D (local
 * noon minus 12 h, as GTFS defines it). Trips of D-1 (still running after
 * midnight) and D+1 are visible through per-day shifts, so DST changes and
 * "25:10:00" times need no special cases.
 */
internal class ServiceDays(pack: TransitPack, val date: LocalDate) {
    val dayStartEpoch: Long = dayStart(date, pack.timeZone)
    val shift = IntArray(3)
    val dayIndex = IntArray(3)
    val dates = Array(3) { date.plusDays(it - 1L) }

    init {
        for (o in 0..2) {
            shift[o] = (dayStart(dates[o], pack.timeZone) - dayStartEpoch).toInt()
            dayIndex[o] = (dates[o].toEpochDay() - pack.baseDay).toInt()
        }
    }

    companion object {
        fun dayStart(d: LocalDate, tz: ZoneId): Long = d.atTime(12, 0).atZone(tz).minusHours(12).toEpochSecond()
    }
}

/** One ride of a journey: trip (global index) boarded at [boardPos] and left at [alightPos]. */
internal data class RideSeg(var trip: Int, val day: Int, val boardPos: Int, val alightPos: Int)

/** A raw journey: access walk, rides with the changes between them, egress walk. */
internal class Journey(
    val accessStop: Int,
    val accessSec: Int,
    val rides: MutableList<RideSeg>,
    /** Change time between ride i and ride i+1 (walk or minimum change time, plus slack). */
    val changeWalkSec: IntArray,
    val egressStop: Int,
    val egressSec: Int,
    val arrival: Int,
)

/**
 * Round-based public transit routing (RAPTOR, Delling, Pajor & Werneck 2012).
 *
 * Round k scans every pattern touched by a stop improved in round k-1, so after
 * round k the labels hold the earliest arrivals with k rides. Labels are kept
 * per round, which gives the Pareto set over (arrival time, transfers) and lets
 * every journey be reconstructed. Footpaths are relaxed once after each round
 * (from stops reached by a vehicle), as in the paper. Local pruning keeps only
 * labels that beat every earlier round; target pruning drops arrivals that
 * cannot beat the best known destination arrival.
 *
 * Not thread-safe: one instance per thread (TransitRouter synchronises).
 */
internal class Raptor(private val pack: TransitPack, private val graph: WalkGraph? = null) {
    private val n = pack.stopCount
    private var rounds = 0

    /** On-graph transfer distances (metres, or INFINITY when unreachable), cached per [search] call. */
    private val walkCache = HashMap<Long, Double>()

    /** The walk used for a transfer between two stops: its displayed distance, time and step-free status. */
    internal class WalkResult(val meters: Int, val sec: Int, val stepFree: Boolean?)

    // Per round k (0..rounds): ride arrivals and their labels, boarding times and theirs.
    private var rideArr = emptyArray<IntArray>()
    private var rideTrip = emptyArray<IntArray>()
    private var rideBoardPos = emptyArray<IntArray>()
    private var rideAlightPos = emptyArray<IntArray>()
    /** day offset (0..2) | fromRound shl 2 */
    private var rideMeta = emptyArray<IntArray>()
    private var board = emptyArray<IntArray>()
    private var boardFrom = emptyArray<IntArray>()

    private val bestRide = IntArray(n)
    private val bestBoard = IntArray(n)
    private val bestBoardRound = IntArray(n)
    private val egress = IntArray(n)
    private val queuePos = IntArray(pack.patternCount)
    private val queued = IntArray(pack.patternCount)
    private val markedRide = IntArray(n)
    private val markedBoard = IntArray(n)
    private val markStamp = IntArray(n)
    private var stamp = 0
    private val patternAllowed = BooleanArray(pack.patternCount)

    private lateinit var days: ServiceDays
    private lateinit var opt: RouterOptions
    private var foundTrip = -1
    private var foundDay = 0

    private fun ensureRounds(r: Int) {
        if (r <= rounds && rideArr.isNotEmpty()) return
        rounds = r
        rideArr = Array(r + 1) { IntArray(n) }
        rideTrip = Array(r + 1) { IntArray(n) }
        rideBoardPos = Array(r + 1) { IntArray(n) }
        rideAlightPos = Array(r + 1) { IntArray(n) }
        rideMeta = Array(r + 1) { IntArray(n) }
        board = Array(r + 1) { IntArray(n) }
        boardFrom = Array(r + 1) { IntArray(n) }
    }

    private fun dep(trip: Int, pos: Int, day: Int) = pack.departure(trip, pos) + days.shift[day]
    private fun arr(trip: Int, pos: Int, day: Int) = pack.arrival(trip, pos) + days.shift[day]

    private fun stopUsable(s: Int) = !opt.stepFree || pack.stopWheelchair[s].toInt() != 2
    private fun tripUsable(t: Int) = !opt.stepFree || pack.tripWheelchair[t].toInt() != 2

    /**
     * Earliest trip of pattern [p] departing position [pos] at or after [t]
     * whose service runs; result in [foundTrip]/[foundDay], departure returned.
     */
    fun earliestTrip(p: Int, pos: Int, t: Int): Int {
        var best = INF
        foundTrip = -1
        val a = pack.patternTripStart[p]
        val b = pack.patternTripStart[p + 1]
        for (o in 0..2) {
            val di = days.dayIndex[o]
            if (di < 0 || di >= pack.numDays) continue
            val target = t - days.shift[o]
            var lo = a
            var hi = b
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (pack.departure(mid, pos) < target) lo = mid + 1 else hi = mid
            }
            var i = lo
            while (i < b) {
                val d = pack.departure(i, pos) + days.shift[o]
                if (d >= best) break
                if (pack.active(pack.tripService[i], di) && tripUsable(i)) {
                    best = d
                    foundTrip = i
                    foundDay = o
                    break
                }
                i++
            }
        }
        return best
    }

    /**
     * Runs one RAPTOR search. [access]/[egressList] are (stop, walk seconds).
     * Returns the Pareto-optimal journeys, fewest rides first.
     */
    fun search(
        days: ServiceDays,
        t0: Int,
        access: List<Pair<Int, Int>>,
        egressList: List<Pair<Int, Int>>,
        options: RouterOptions,
    ): List<Journey> {
        this.days = days
        this.opt = options
        if (graph != null) walkCache.clear()
        val maxRides = options.maxTransfers + 1
        ensureRounds(maxRides)
        for (k in 0..maxRides) {
            rideArr[k].fill(INF)
            board[k].fill(INF)
        }
        bestRide.fill(INF)
        bestBoard.fill(INF)
        egress.fill(-1)
        queuePos.fill(-1)
        val modes = options.modes
        for (p in 0 until pack.patternCount) {
            patternAllowed[p] = modes == null || pack.routeMode[pack.patternRoute[p]] in modes
        }
        for ((s, w) in egressList) if (stopUsable(s) && (egress[s] < 0 || w < egress[s])) egress[s] = w
        var destBound = if (options.maxTripDurationSec >= INF - t0) INF else t0 + options.maxTripDurationSec
        val destArr = IntArray(maxRides + 1) { INF }
        val destStop = IntArray(maxRides + 1) { -1 }

        var nBoard = 0
        stamp++
        for ((s, w) in access) {
            if (!stopUsable(s)) continue
            val t = t0 + w
            if (t < board[0][s]) {
                board[0][s] = t
                boardFrom[0][s] = -1
                if (markStamp[s] != stamp) {
                    markStamp[s] = stamp
                    markedBoard[nBoard++] = s
                }
            }
        }
        for (i in 0 until nBoard) {
            val s = markedBoard[i]
            bestBoard[s] = board[0][s]
            bestBoardRound[s] = 0
        }

        for (k in 1..maxRides) {
            if (nBoard == 0) break
            // Collect patterns through improved stops, from their earliest such position.
            var nQueued = 0
            for (i in 0 until nBoard) {
                val s = markedBoard[i]
                for (j in pack.stopPatStart[s] until pack.stopPatStart[s + 1]) {
                    val p = pack.stopPatPattern[j]
                    if (!patternAllowed[p]) continue
                    val pos = pack.stopPatPos[j]
                    val q = queuePos[p]
                    if (q < 0) {
                        queued[nQueued++] = p
                        queuePos[p] = pos
                    } else if (pos < q) {
                        queuePos[p] = pos
                    }
                }
            }
            var nRide = 0
            stamp++
            val rArr = rideArr[k]
            for (qi in 0 until nQueued) {
                val p = queued[qi]
                val startPos = queuePos[p]
                queuePos[p] = -1
                val base = pack.patternStopStart[p]
                val len = pack.patternStopStart[p + 1] - base
                var trip = -1
                var day = 0
                var tripDep = INF
                var boardPos = 0
                var boardRound = 0
                for (pos in startPos until len) {
                    val s = pack.patternStops[base + pos]
                    val flags = pack.patternFlags[base + pos].toInt()
                    val usable = stopUsable(s)
                    if (trip >= 0 && flags and NO_DROPOFF == 0 && usable) {
                        val a = arr(trip, pos, day)
                        if (a < bestRide[s] && a < destBound) {
                            rArr[s] = a
                            rideTrip[k][s] = trip
                            rideBoardPos[k][s] = boardPos
                            rideAlightPos[k][s] = pos
                            rideMeta[k][s] = day or (boardRound shl 2)
                            bestRide[s] = a
                            if (markStamp[s] != stamp) {
                                markStamp[s] = stamp
                                markedRide[nRide++] = s
                            }
                            val e = egress[s]
                            if (e >= 0 && a + e < destArr[k]) {
                                destArr[k] = a + e
                                destStop[k] = s
                                if (a + e < destBound) destBound = a + e
                            }
                        }
                    }
                    if (flags and NO_PICKUP == 0 && usable && pos < len - 1) {
                        val ready = bestBoard[s]
                        if (ready != INF && ready <= tripDep) {
                            val d = earliestTrip(p, pos, ready)
                            if (foundTrip >= 0 && d < tripDep) {
                                trip = foundTrip
                                day = foundDay
                                tripDep = d
                                boardPos = pos
                                boardRound = bestBoardRound[s]
                            }
                        }
                    }
                    if (trip >= 0 && pos + 1 < len) tripDep = dep(trip, pos + 1, day)
                }
            }

            // Footpaths and same-stop changes from stops reached by a vehicle in this round.
            nBoard = 0
            stamp++
            val bk = board[k]
            val bf = boardFrom[k]
            for (i in 0 until nRide) {
                val s = markedRide[i]
                val a = rArr[s]
                val same = a + maxOf(pack.stopMinChange[s], options.transferSlackSec)
                if (same < bk[s] && same < bestBoard[s] && same < destBound) {
                    bk[s] = same
                    bf[s] = s
                    if (markStamp[s] != stamp) {
                        markStamp[s] = stamp
                        markedBoard[nBoard++] = s
                    }
                }
                for (x in pack.xferStart[s] until pack.xferStart[s + 1]) {
                    val t = pack.xferTarget[x]
                    val walk = footpathSec(s, t, pack.xferMinSec[x], pack.xferMeters[x])
                    if (walk == INF) continue
                    val c = a + walk + options.transferSlackSec
                    if (c < bk[t] && c < bestBoard[t] && c < destBound) {
                        bk[t] = c
                        bf[t] = s
                        if (markStamp[t] != stamp) {
                            markStamp[t] = stamp
                            markedBoard[nBoard++] = t
                        }
                    }
                }
            }
            for (i in 0 until nBoard) {
                val s = markedBoard[i]
                bestBoard[s] = bk[s]
                bestBoardRound[s] = k
            }
        }

        val out = ArrayList<Journey>()
        var best = INF
        for (k in 1..maxRides) {
            if (destStop[k] < 0 || destArr[k] >= best) continue
            best = destArr[k]
            out.add(reconstruct(k, destStop[k], access, options))
        }
        return out
    }

    private fun reconstruct(round: Int, egressStop: Int, access: List<Pair<Int, Int>>, options: RouterOptions): Journey {
        val rides = ArrayList<RideSeg>()
        val changes = ArrayList<Int>()
        var s = egressStop
        var k = round
        var accessStop: Int
        while (true) {
            val trip = rideTrip[k][s]
            val meta = rideMeta[k][s]
            val bp = rideBoardPos[k][s]
            rides.add(RideSeg(trip, meta and 3, bp, rideAlightPos[k][s]))
            val p = pack.tripPattern[trip]
            val boardStop = pack.patternStops[pack.patternStopStart[p] + bp]
            val j = meta ushr 2
            if (j == 0) {
                accessStop = boardStop
                break
            }
            val from = boardFrom[j][boardStop]
            changes.add(
                if (from == boardStop) {
                    maxOf(pack.stopMinChange[boardStop], options.transferSlackSec)
                } else {
                    walkBetween(from, boardStop, options) + options.transferSlackSec
                },
            )
            s = from
            k = j
        }
        rides.reverse()
        changes.reverse()
        val accessSec = access.filter { it.first == accessStop }.minOf { it.second }
        val egressSec = egress[egressStop]
        return Journey(accessStop, accessSec, rides, changes.toIntArray(), egressStop, egressSec, rideArr[round][egressStop] + egressSec)
    }

    fun walkBetween(from: Int, to: Int, options: RouterOptions): Int {
        for (x in pack.xferStart[from] until pack.xferStart[from + 1]) {
            if (pack.xferTarget[x] == to) {
                val sec = footpathSec(from, to, pack.xferMinSec[x], pack.xferMeters[x])
                // A chosen transfer is always feasible; fall back to the straight line if the graph cannot
                // re-derive it (e.g. a cap this reconstruction passes differently), never INF here.
                return if (sec == INF) maxOf(pack.xferMinSec[x], options.walkSec(pack.xferMeters[x].toDouble())) else sec
            }
        }
        error("no footpath $from -> $to")
    }

    /** The displayed walk for the transfer [from] -> [to]; never null for a footpath that exists. */
    fun transferWalk(from: Int, to: Int): WalkResult {
        for (x in pack.xferStart[from] until pack.xferStart[from + 1]) {
            if (pack.xferTarget[x] == to) {
                val straight = pack.xferMeters[x]
                val minSec = pack.xferMinSec[x]
                val estimate = WalkResult((straight * opt.walkDetourFactor).roundToInt(), maxOf(minSec, opt.walkSec(straight.toDouble())), null)
                if (graph == null) return estimate
                val base = graphMeters(from, to, straight, stepFree = false)
                if (!base.isFinite()) return estimate // the graph does not cover this pair
                if (!opt.stepFree) return WalkResult(base.roundToInt(), maxOf(minSec, opt.graphWalkSec(base)), null)
                val sf = graphMeters(from, to, straight, stepFree = true)
                if (sf.isFinite()) return WalkResult(sf.roundToInt(), maxOf(minSec, opt.graphWalkSec(sf)), true)
                return estimate // chosen transfers are always feasible; this arm is not reached for one
            }
        }
        return WalkResult(0, 0, null)
    }

    /**
     * Walk seconds for the footpath [from]->[to] (its xfer min [minSec], straight
     * [straightMeters]). Over a graph: the on-graph time where the graph covers
     * the pair; [INF] when the pair is covered but has no step-free route under a
     * step-free query (the only way needs steps); the estimate where the graph
     * does not cover the pair (absence of graph is not evidence of steps).
     */
    private fun footpathSec(from: Int, to: Int, minSec: Int, straightMeters: Int): Int {
        if (graph == null) return maxOf(minSec, opt.walkSec(straightMeters.toDouble()))
        val base = graphMeters(from, to, straightMeters, stepFree = false)
        if (!base.isFinite()) return maxOf(minSec, opt.walkSec(straightMeters.toDouble()))
        if (!opt.stepFree) return maxOf(minSec, opt.graphWalkSec(base))
        val sf = graphMeters(from, to, straightMeters, stepFree = true)
        return if (sf.isFinite()) maxOf(minSec, opt.graphWalkSec(sf)) else INF
    }

    /** On-graph metres [from]->[to] for the given step-free setting (cached), or INFINITY; [straightMeters] bounds the search. */
    private fun graphMeters(from: Int, to: Int, straightMeters: Int, stepFree: Boolean): Double {
        val g = graph ?: return Double.POSITIVE_INFINITY
        val key = (from.toLong() shl 22) or (to.toLong() shl 1) or (if (stepFree) 1L else 0L)
        walkCache[key]?.let { return it }
        val cap = maxOf(straightMeters * 3.0, straightMeters + 500.0)
        val v = g.transferMeters(pack, from, to, cap, stepFree)
        walkCache[key] = v
        return v
    }

    /**
     * Leave as late as possible: move each ride but the last to the latest trip
     * of its pattern that still makes the next connection, so riders wait at
     * the origin rather than at a transfer stop.
     */
    fun departLater(j: Journey) {
        for (i in j.rides.size - 2 downTo 0) {
            val r = j.rides[i]
            val next = j.rides[i + 1]
            val nextDep = dep(next.trip, next.boardPos, next.day)
            val p = pack.tripPattern[r.trip]
            val end = pack.patternTripStart[p + 1]
            val di = days.dayIndex[r.day]
            var t = r.trip + 1
            while (t < end) {
                if (arr(t, r.alightPos, r.day) + j.changeWalkSec[i] > nextDep) break
                if (pack.active(pack.tripService[t], di) && tripUsable(t)) r.trip = t
                t++
            }
        }
    }

    fun departure(j: Journey): Int {
        val first = j.rides.first()
        return dep(first.trip, first.boardPos, first.day) - j.accessSec
    }

    fun rideDeparture(r: RideSeg): Int = dep(r.trip, r.boardPos, r.day)
    fun rideArrival(r: RideSeg): Int = arr(r.trip, r.alightPos, r.day)
}
