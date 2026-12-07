package org.orbitmaps.app.car

import org.orbitmaps.app.geo.haversine

/**
 * Which browse fixes reach the car map. A parked car's GPS wanders by a few
 * metres; each wander would build a new scene and ease the camera for a
 * second. Only a move of [MIN_MOVE_M] or more is passed on, plus the fix where
 * the car stops or starts (so the map does not keep a moving car's speed).
 */
object CarBrowseFixes {
    /** The same distance filter as the phone's browsing stream. */
    const val MIN_MOVE_M = 5.0

    /** Above this speed (m/s) the car counts as moving (the heading is trusted from here, see CarEnv). */
    const val MOVING_MPS = 1.5

    fun keep(last: CarFix?, next: CarFix): Boolean {
        if (last == null) return true
        if ((last.speedMps > MOVING_MPS) != (next.speedMps > MOVING_MPS)) return true
        return haversine(last.position, next.position) >= MIN_MOVE_M
    }
}
