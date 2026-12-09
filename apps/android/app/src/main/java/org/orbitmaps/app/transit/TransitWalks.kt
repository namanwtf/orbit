package org.orbitmaps.app.transit

import kotlinx.coroutines.CancellationException
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.transit.WalkKind
import kotlin.math.roundToInt

/** A walk routed on the streets: its line, length and walking time. */
data class WalkPath(val line: List<LngLat>, val meters: Int, val seconds: Int)

/** Routes a walk on the phone's offline street data; null when it cannot (no routing data there, no path). */
fun interface WalkRouter {
    suspend fun route(from: LngLat, to: LngLat): WalkPath?
}

/**
 * The walking parts of journeys, routed on the streets where the region's
 * offline routing data allows: the walk to the first stop, changes between
 * stops and the walk from the last stop get their real line, length and time.
 * A walk that cannot be routed keeps the planner's straight-line estimate,
 * marked as such ([TransitLegUi.Walk.estimated]).
 *
 * Times follow the same rules as entrances do ([TransitGates.rewalk]): the
 * walk to the first vehicle starts earlier or later (it must still reach the
 * departure), the walk after the last one arrives earlier or later, and a
 * change keeps the timetable's times; when its routed walk takes longer than
 * the timetable leaves for it, it is marked [TransitLegUi.Walk.tight].
 */
object TransitWalks {
    /** At most this many distinct walks are routed per search (three options share most of theirs). */
    const val MAX_ROUTED = 12

    /** A routed walk this much longer than the straight line is a router detour, not a walk: the estimate stays. */
    private const val MAX_DETOUR = 3.0
    private const val MAX_EXTRA_M = 1500.0

    /** [options] with their walks routed by [router], each distinct walk once. */
    suspend fun refine(options: List<TransitOption>, router: WalkRouter): List<TransitOption> {
        val keys = options.flatMap { o -> o.legs.filterIsInstance<TransitLegUi.Walk>().filter(::routable).map(::key) }.distinct().take(MAX_ROUTED)
        if (keys.isEmpty()) return options
        val paths = HashMap<Pair<LngLat, LngLat>, WalkPath>()
        for (k in keys) {
            val path = try {
                router.route(k.first, k.second)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (path != null && plausible(k.first, k.second, path)) paths[k] = path
        }
        if (paths.isEmpty()) return options
        return options.map { o -> apply(o) { w -> paths[key(w)] } }
    }

    /** [option] with each walk that [pathFor] has a path for moved onto it. */
    fun apply(option: TransitOption, pathFor: (TransitLegUi.Walk) -> WalkPath?): TransitOption {
        var changed = false
        val legs = option.legs.mapIndexed { i, leg ->
            if (leg !is TransitLegUi.Walk || !routable(leg)) return@mapIndexed leg
            val path = pathFor(leg) ?: return@mapIndexed leg
            changed = true
            onPath(leg, path, window(option.legs, i))
        }
        if (!changed) return option
        return option.copy(
            legs = legs,
            startEpochSec = legs.first().startEpochSec,
            endEpochSec = legs.last().endEpochSec,
            walkMeters = legs.sumOf { (it as? TransitLegUi.Walk)?.meters ?: 0 },
        )
    }

    /**
     * [leg] along [path]. [window]: for a change, the seconds between the
     * previous vehicle's arrival and the next one's departure.
     */
    fun onPath(leg: TransitLegUi.Walk, path: WalkPath, window: Long?): TransitLegUi.Walk {
        val line = joined(leg.line.first(), path.line, leg.line.last())
        val seconds = path.seconds.coerceAtLeast(0)
        val base = leg.copy(line = line, meters = path.meters.coerceAtLeast(0), walkSec = seconds, estimated = false)
        return when (leg.kind) {
            WalkKind.ACCESS -> base.copy(startEpochSec = leg.endEpochSec - seconds)
            WalkKind.EGRESS, WalkKind.DIRECT -> base.copy(endEpochSec = leg.startEpochSec + seconds)
            WalkKind.TRANSFER -> base.copy(tight = window != null && seconds > window)
        }
    }

    /** Seconds between the vehicles around the change at [i], or null when [i] is not between two rides. */
    internal fun window(legs: List<TransitLegUi>, i: Int): Long? {
        val before = legs.getOrNull(i - 1) as? TransitLegUi.Ride ?: return null
        val after = legs.getOrNull(i + 1) as? TransitLegUi.Ride ?: return null
        return after.startEpochSec - before.endEpochSec
    }

    /** The routed line from the walk's own ends: it starts at the stop (or entrance) and ends at the next, not at the nearest road. */
    private fun joined(start: LngLat, path: List<LngLat>, end: LngLat): List<LngLat> {
        val out = ArrayList<LngLat>(path.size + 2)
        out.add(start)
        for (p in path) if (p != out.last()) out.add(p)
        if (end != out.last()) out.add(end)
        return out
    }

    internal fun plausible(from: LngLat, to: LngLat, path: WalkPath): Boolean {
        val straight = haversine(from, to)
        if (path.line.size < 2 || path.meters < 0 || path.seconds < 0) return false
        return path.meters <= maxOf(straight * MAX_DETOUR, straight + MAX_EXTRA_M)
    }

    private fun routable(w: TransitLegUi.Walk): Boolean = w.line.size >= 2 && w.line.first() != w.line.last()

    /** A walk by its ends, rounded to about a metre so the same walk in two options is routed once. */
    private fun key(w: TransitLegUi.Walk): Pair<LngLat, LngLat> = round(w.line.first()) to round(w.line.last())

    private fun round(p: LngLat) = LngLat((p.lon * 1e5).roundToInt() / 1e5, (p.lat * 1e5).roundToInt() / 1e5)
}
