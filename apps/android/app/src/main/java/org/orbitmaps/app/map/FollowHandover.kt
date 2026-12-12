package org.orbitmaps.app.map

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine

/**
 * Which of the two cars marks the position while the drive's follow camera
 * comes back to the car.
 *
 * The following car is drawn at the camera's focal point, so it is only where
 * the car really is once the camera is there. A follow that starts from a map
 * somewhere else (Re-center after looking around, the overview closing or
 * timing out, a trip or free drive starting from the browse map) glides the
 * camera back over a second or so; until then the focal point is still behind
 * the car, or anywhere on the map. Drawing the following car the moment the
 * follow starts put it on that wrong spot, and on a slow renderer, where the
 * map's next frame lands after the screen's, the map car still stood at the
 * real position too: two cars on screen.
 *
 * So the follow is [settled] only once a frame the map drew has its focal
 * point on the map car ([reached]); until then the map car keeps marking the
 * position and the following car is not drawn ([focalCar]). Exactly one car
 * at a time, and where it is drawn is the car's position. [MAX_MS] after the
 * follow started it is settled anyway, so a camera that never gets there (a
 * map that draws no frame) cannot leave the following car away for good.
 */
object FollowHandover {
    /** The focal point this close to the map car (metres) is on it, whatever the speed. */
    const val MIN_M = 5.0

    /**
     * Moving, the follow camera runs on ahead of the last fix (where the map car stands) between
     * fixes: up to this much travel apart still counts as there.
     */
    const val LEAD_S = 1.0

    /** The follow is settled this long after it started, wherever the camera is. */
    const val MAX_MS = 4_000L

    /** How far apart (metres) the focal point and the map car may be for the follow to be settled at [speedMps]. */
    fun reach(speedMps: Double): Double = maxOf(MIN_M, (if (speedMps.isFinite()) speedMps else 0.0).coerceAtLeast(0.0) * LEAD_S)

    /**
     * The ground under the follow camera's focal point in a frame the map drew ([focus]) is on the
     * map car ([car]) at [speedMps]. Null either way (no frame, no car): not yet.
     */
    fun reached(focus: LngLat?, car: LngLat?, speedMps: Double): Boolean {
        if (focus == null || car == null) return false
        return haversine(focus, car) <= reach(speedMps)
    }

    /**
     * Whether the follow stays settled: only while the camera follows a drive ([driving]: a trip
     * not yet arrived, or a free drive). Looking around, the overview, or no drive at all un-settle
     * it, so the next follow first brings the camera back to the car.
     */
    fun settled(before: Boolean, following: Boolean, driving: Boolean): Boolean = before && following && driving

    /**
     * The following car at the focal point marks the position (and the map car is hidden): the
     * camera follows and has come back to the car. False while it is on its way: the map car
     * marks the position.
     */
    fun focalCar(following: Boolean, settled: Boolean): Boolean = following && settled
}
