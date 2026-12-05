package org.orbitmaps.app.transit

import org.orbitmaps.app.features.StationGate
import org.orbitmaps.app.features.StationGates
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.transit.TransitMode
import org.orbitmaps.transit.WalkKind

/**
 * Metro entrances in a journey: a walk that ends at a metro station goes to the
 * entrance nearest where the walk started ("Take Gate 3"), a walk that starts
 * at one leaves by the entrance nearest where it is going ("Leave by Gate 2").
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
            // Leaving a station: from its entrance nearest where the walk goes.
            if (before != null && before.mode in STATION_MODES) {
                StationGates.choose(gates, first, last, entering = false, stationName = before.toName)?.let { g ->
                    line = listOf(g.position) + line.drop(1)
                    from = StationGates.leave(g)
                }
            }
            // Entering one: the entrance nearest where the walk starts.
            if (after != null && after.mode in STATION_MODES) {
                StationGates.choose(gates, last, line.first(), entering = true, stationName = after.fromName)?.let { g ->
                    line = line.dropLast(1) + g.position
                    to = StationGates.take(g)
                }
            }
            if (from == null && to == null) leg else leg.copy(line = line, fromGate = from, toGate = to)
        }
        return option.copy(legs = legs)
    }

    /** Where a walk to [stationName] at [station] should end for someone coming from [from]: the entrance, or the station itself. */
    fun walkTarget(gates: List<StationGate>, station: LngLat, from: LngLat, stationName: String?): StationGate? =
        StationGates.choose(gates, station, from, entering = true, stationName = stationName)
}
