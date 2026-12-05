package org.orbitmaps.app.packs

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.inBbox

/**
 * Which downloaded regions a running trip depends on: its map, its reroutes on the phone and its road
 * alerts are read from every region the route passes through. Deleting one of them mid-trip would leave
 * the trip with no map there and no way to reroute, so the delete is refused until the trip ends.
 */
object TripRegions {
    /**
     * Whether deleting the region with [bbox] must wait: a trip is guiding ([navigating]) and its route
     * [line] passes through the region. A trip whose line is not known yet holds every region.
     */
    fun blocksDelete(bbox: List<Double>, navigating: Boolean, line: List<LngLat>): Boolean {
        if (!navigating) return false
        if (line.isEmpty()) return true
        return line.any { inBbox(bbox, it) }
    }

    /** What the user is told when the delete is refused. */
    fun refusal(name: String): String = "$name is in use by the trip in progress. End the trip first, then delete it."
}
