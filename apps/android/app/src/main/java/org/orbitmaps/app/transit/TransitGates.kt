package org.orbitmaps.app.transit

import org.orbitmaps.app.features.StationGate
import org.orbitmaps.app.features.StationGates
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.transit.RouterOptions
import org.orbitmaps.transit.TransitMode
import org.orbitmaps.transit.WalkKind
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Metro entrances in a journey: a walk that ends at a metro station goes to the
 * entrance nearest the walk's route there ("Use Gate 3", [StationAccess.entrance]),
 * a walk that starts at one leaves by the exit nearest where it is going
 * ("Leave by Gate 2"). Only names and refs from the data are said.
 * The walk's line is moved to that entrance. Without gate rows (an older pack)
 * the journey is returned as it is.
 */
object TransitGates {
    /** Rides whose stations have street entrances. */
    private val STATION_MODES = setOf(TransitMode.SUBWAY, TransitMode.MONORAIL, TransitMode.RAIL)

    /** A transfer on the same platform complex (walk shorter than this) uses no street entrance. */
    private const val INTERCHANGE_M = 120.0

    fun apply(option: TransitOption, gates: List<StationGate>): TransitOption {
        if (gates.isEmpty()) return option
        val legs = option.legs.mapIndexed { i, leg ->
            if (leg !is TransitLegUi.Walk || leg.line.size < 2) return@mapIndexed leg
            val first = leg.line.first()
            val last = leg.line.last()
            if (leg.kind == WalkKind.TRANSFER && haversine(first, last) < INTERCHANGE_M) return@mapIndexed leg
            val before = option.legs.getOrNull(i - 1) as? TransitLegUi.Ride
            val after = option.legs.getOrNull(i + 1) as? TransitLegUi.Ride
            var line = leg.line
            var from: String? = null
            var to: String? = null
            var entrance: String? = null
            var moved = false
            // Leaving a station: by its exit nearest where the walk goes.
            if (before != null && before.mode in STATION_MODES) {
                StationAccess.exit(gates, first, last, before.toName)?.let { g ->
                    line = listOf(g.position) + line.drop(1)
                    from = StationAccess.exitText(g, before.toName)
                    moved = true
                }
            }
            // Entering one: by the entrance nearest the walk's route to it.
            if (after != null && after.mode in STATION_MODES) {
                StationAccess.entrance(gates, last, line, after.fromName)?.let { g ->
                    line = line.dropLast(1) + g.position
                    to = StationAccess.enterText(g, after.fromName)
                    entrance = StationAccess.shortLabel(g, after.fromName)
                    moved = true
                }
            }
            if (!moved) leg else rewalk(leg, line).copy(fromGate = from, toGate = to, toEntrance = entrance)
        }
        if (legs == option.legs) return option
        // Start, arrival and walking follow the moved walks.
        return option.copy(
            legs = legs,
            startEpochSec = legs.first().startEpochSec,
            endEpochSec = legs.last().endEpochSec,
            walkMeters = legs.sumOf { (it as? TransitLegUi.Walk)?.meters ?: 0 },
        )
    }

    /**
     * [leg] along [line] instead of its own: its distance changes by the
     * straight-line difference times the router's detour factor, and its time
     * at the router's walking speed. A walk to the first vehicle leaves
     * earlier or later (it must still reach the departure), a walk after the
     * last one arrives earlier or later. A change between vehicles keeps its
     * times: the timetable's change time already bounds it.
     */
    internal fun rewalk(leg: TransitLegUi.Walk, line: List<LngLat>): TransitLegUi.Walk {
        val delta = length(line) - length(leg.line)
        val meters = (leg.meters + delta * WALK.walkDetourFactor).roundToInt().coerceAtLeast(0)
        val seconds = (delta * WALK.walkDetourFactor / WALK.walkSpeedMps).roundToLong()
        val duration = (leg.endEpochSec - leg.startEpochSec + seconds).coerceAtLeast(0)
        val walkSec = (leg.walkSec + seconds).coerceAtLeast(0).toInt()
        return when (leg.kind) {
            WalkKind.ACCESS -> leg.copy(line = line, meters = meters, walkSec = walkSec, startEpochSec = leg.endEpochSec - duration)
            WalkKind.EGRESS, WalkKind.DIRECT -> leg.copy(line = line, meters = meters, walkSec = walkSec, endEpochSec = leg.startEpochSec + duration)
            WalkKind.TRANSFER -> leg.copy(line = line, meters = meters, walkSec = walkSec)
        }
    }

    private fun length(line: List<LngLat>): Double = line.zipWithNext { a, b -> haversine(a, b) }.sum()

    /** The walking model the planner used (transit-core's defaults). */
    private val WALK = RouterOptions()

    /** Where a walk to [stationName] at [station] should end for someone coming from [from]: the entrance, or the station itself. */
    fun walkTarget(gates: List<StationGate>, station: LngLat, from: LngLat, stationName: String?): StationGate? =
        StationGates.choose(gates, station, from, entering = true, stationName = stationName)
}
