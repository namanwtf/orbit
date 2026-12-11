package org.orbitmaps.app.nav

import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature

/**
 * "Railway crossing ahead" on a trip: the small sign while a crossing is within [RANGE_M], and
 * the spoken warning once per crossing as it comes into range. Fed once per fix with the route's
 * crossings ([org.orbitmaps.app.features.RoadFeatures.Matched.rail], matched once per route).
 *
 * Like the speed camera's ([CameraNotice]), a crossing is known by its pack row, not by its place
 * on one route: a reroute matches the crossings onto the new route with new distances, and one
 * already said is not said again. The warning is a [SoundSource.RAIL_CROSSING] alert, so Alerts
 * only says it and Mute does not; the sign shows in every mode. Pure.
 */
class RailCrossingWatch {
    /** The sign's crossing and how far ahead it is (m); [say] on the fix it should be said. */
    data class Update(val next: RouteFeature?, val distanceM: Double, val say: Boolean) {
        companion object {
            val NONE = Update(null, 0.0, false)
        }
    }

    private val said = HashSet<RoadFeature>()

    /** A new trip: every crossing may be said again. A reroute of the same trip keeps what was said. */
    fun reset() = said.clear()

    /** [crossings] sorted along the route, [travelled] the car's metres along it. */
    fun update(crossings: List<RouteFeature>, travelled: Double): Update {
        val next = crossings.firstOrNull { it.at > travelled } ?: return Update.NONE
        val d = next.at - travelled
        if (d > RANGE_M) return Update.NONE
        return Update(next, d, said.add(next.feature))
    }

    companion object {
        /**
         * The warning is said and the sign shown from this far ahead: about 15 s at 100 km/h, time
         * to slow down for a crossing that may have a closed gate or no gate at all.
         */
        const val RANGE_M = 400.0

        /** What is said. */
        const val SPOKEN = "Railway crossing ahead"
    }
}
