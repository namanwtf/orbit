package org.orbitmaps.app.drive

import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.features.SpeedZones
import org.orbitmaps.app.format.Units

/** One line of the "ahead" column in free drive. */
data class AheadLine(val kind: Kind, val text: String, val distanceM: Double) {
    enum class Kind { ZONE, TOLL, FUEL, SERVICES }
}

/**
 * The few things worth a line in free drive, as words: an average-speed zone
 * starting ahead, the next toll gate, the nearest petrol or charging station
 * and the next service area. Speed cameras are not here: they have their own
 * chip and callout (ui/RoadPanels, nav/SpeedAhead). Nearest first.
 */
object FreeAheadText {
    fun lines(ahead: List<RouteFeature>, units: Units, max: Int = 3): List<AheadLine> {
        val out = ArrayList<AheadLine>()
        FreeAhead.next(ahead, "avgspeed_start")?.let { z ->
            val limit = SpeedZones.parseExtra(z.feature.extra)?.second
            val tail = limit?.let { " · ${it.value} ${it.unit}" }.orEmpty()
            out += AheadLine(AheadLine.Kind.ZONE, "Average-speed zone in ${units.distance(z.at)}$tail", z.at)
        }
        FreeAhead.next(ahead, "toll")?.let { out += AheadLine(AheadLine.Kind.TOLL, "Toll in ${units.distance(it.at)}", it.at) }
        FreeAhead.next(ahead, "fuel", "charging")?.let { f ->
            val what = if (f.feature.kind == "charging") "Charging" else "Fuel"
            val name = f.feature.label.trim().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
            out += AheadLine(AheadLine.Kind.FUEL, "$what in ${units.distance(f.at)}$name", f.at)
        }
        FreeAhead.next(ahead, "services", "rest_area")?.let { s ->
            val name = s.feature.label.trim().ifEmpty { if (s.feature.kind == "rest_area") "Rest area" else "Services" }
            out += AheadLine(AheadLine.Kind.SERVICES, "$name in ${units.distance(s.at)}", s.at)
        }
        return out.sortedBy { it.distanceM }.take(max)
    }
}
