package org.orbitmaps.app.transit

import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.transit.WalkKind

/** Where "Walk" on a walking leg gives walking directions to: the stop, the entrance or the destination. */
data class WalkTarget(val name: String, val position: LngLat)

/** One row of the journey sheet's leg list, with its words worked out (kept apart from the screen so they are unit-tested). */
sealed interface LegItem {
    data class Walk(
        val leg: TransitLegUi.Walk,
        /** "Walk to Central", "Walk to your destination". */
        val title: String,
        /** "6 min · 450 m", or "About 6 min · 450 m (estimate)" while it is the straight-line estimate. */
        val detail: String,
        /** Entrance and exit to use, the change time the timetable asks for: each on its own line. */
        val notes: List<String>,
        val target: WalkTarget?,
        /** A change whose walk takes longer than the timetable leaves for it. */
        val warning: String? = null,
    ) : LegItem

    data class Ride(
        val leg: TransitLegUi.Ride,
        /** "Metro M1 towards Delta". */
        val title: String,
        /** "08:04 – 08:16". */
        val times: String,
        /** "3 stops · 12 min". */
        val stops: String,
        /** "Central, platform 1 → Delta". */
        val between: String,
        /** Live status for this ride once the user has checked; null when live times were not checked. */
        val live: LiveStatus? = null,
        /** "Step-free" / "Not step-free" when the feed says (GTFS wheelchair_accessible), else null. */
        val access: String? = null,
    ) : LegItem

    /** A change at the same stop for which the timetable asks a minimum time. */
    data class Change(val text: String) : LegItem
}

/**
 * The selected journey as a compact list: rides with their line, times and
 * stops, the walks between them, and changes where the feed sets a minimum
 * change time. Nothing is said that the data does not hold: no entrance names
 * without them in the data, no change times without transfers.txt.
 */
object JourneyLegs {
    fun build(option: TransitOption, units: Units, clock: (Long) -> String, destinationName: String?, destination: LngLat?, live: LiveJourney? = null): List<LegItem> {
        val out = ArrayList<LegItem>()
        var rideIndex = 0
        option.legs.forEachIndexed { i, leg ->
            when (leg) {
                is TransitLegUi.Walk -> out.add(walk(leg, units, destinationName, destination))
                is TransitLegUi.Ride -> {
                    out.add(ride(leg, units, clock, live?.statuses?.getOrNull(rideIndex)))
                    rideIndex++
                    if (leg.changeHereSec > 0 && option.legs.getOrNull(i + 1) is TransitLegUi.Ride) {
                        out.add(LegItem.Change("Change at ${leg.toName}: allow at least ${TransitLegs.changeMinutes(leg.changeHereSec)} min (timetable)"))
                    }
                }
            }
        }
        return out
    }

    fun walk(leg: TransitLegUi.Walk, units: Units, destinationName: String?, destination: LngLat?): LegItem.Walk {
        val toDestination = leg.kind == WalkKind.EGRESS || leg.kind == WalkKind.DIRECT
        val to = when {
            toDestination -> "your destination"
            leg.toName.isBlank() -> "the stop"
            else -> leg.toName
        }
        val distance = units.distance(leg.meters.toDouble()).toString()
        val detail = if (leg.estimated) "About ${leg.minutes} min · $distance (estimate)" else "${leg.minutes} min · $distance"
        val notes = buildList {
            leg.fromGate?.let(::add)
            leg.toGate?.let(::add)
            if (leg.kind == WalkKind.TRANSFER && leg.minChangeSec > 0) add("Allow at least ${TransitLegs.changeMinutes(leg.minChangeSec)} min to change (timetable)")
            if (leg.stepFree == true) add("Step-free")
        }
        val warning = if (leg.tight) "This walk may take longer than the change allows" else null
        val end = if (toDestination) destination ?: leg.line.lastOrNull() else leg.line.lastOrNull()
        val targetName = when {
            toDestination -> destinationName?.takeIf { it.isNotBlank() } ?: "Destination"
            leg.toEntrance != null && leg.toName.isNotBlank() -> "${leg.toName}, ${leg.toEntrance}"
            leg.toName.isNotBlank() -> leg.toName
            else -> leg.toEntrance ?: "Stop"
        }
        return LegItem.Walk(leg, "Walk to $to", detail, notes, end?.let { WalkTarget(targetName, it) }, warning)
    }

    fun ride(leg: TransitLegUi.Ride, units: Units, clock: (Long) -> String, live: LiveStatus? = null): LegItem.Ride {
        val mode = TransitPlanner.modeLabel(leg.mode)
        val name = leg.lineName.takeIf { it.isNotBlank() }?.let { "$mode $it" } ?: mode
        val title = name + (leg.headsign.takeIf { it.isNotBlank() }?.let { " towards $it" } ?: "")
        val ridden = leg.stopsBetween + 1
        val stops = (if (ridden == 1) "1 stop" else "$ridden stops") + " · " + units.duration((leg.endEpochSec - leg.startEpochSec).toDouble())
        val platform = leg.platform.takeIf { it.isNotBlank() }?.let { ", platform $it" }.orEmpty()
        val access = when (leg.wheelchairAccessible) {
            1 -> "Step-free"
            2 -> "Not step-free"
            else -> null
        }
        return LegItem.Ride(leg, title, "${clock(leg.startEpochSec)} – ${clock(leg.endEpochSec)}", stops, "${leg.fromName}$platform → ${leg.toName}", live, access)
    }
}
