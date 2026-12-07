package org.orbitmaps.app.location.fusion

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine

/**
 * Holds the car still while it stands (a red light, a queue, a parking
 * space): GNSS keeps reporting positions a few metres apart and headings that
 * spin at random, and following them would move the camera and redraw the
 * map once a second for nothing. While the deadband holds, the map shows the
 * position from the moment the car stopped and does not redraw at all — the
 * "0 renders at a red light" battery win of the web app, kept on Android.
 *
 * Enter: a fix slower than [enterSpeedMps] (Doppler speed; without one, as
 * in Ferrostar's simulator, the move since the previous fix, which must also
 * stay within the jitter radius). That fix is still shown, and becomes the
 * anchor; the fixes after it are held.
 *
 * Leave: the speed reaches [exitSpeedMps] (on a fix with a decent
 * accuracy, or on two fixes in a row, so one noisy urban fix does not wake
 * the map), or the car has crept beyond 1.5 × the jitter radius of the anchor
 * (and never more than [maxCreepM]). The jitter radius follows the fix
 * accuracy, between [minRadiusM] and [maxRadiusM].
 *
 * The defaults are the car's. Walking pace (1.2–1.5 m/s) is below a car's
 * exit speed, so a walker uses lower speeds and a short creep
 * ([PositioningProfile]), or the position would stay frozen after every pause.
 */
class StationaryDeadband(
    private val enterSpeedMps: Double = 1.0,
    private val exitSpeedMps: Double = 1.8,
    private val minRadiusM: Double = 5.0,
    private val maxRadiusM: Double = 25.0,
    /** The creep that always releases, whatever the jitter radius (none for a car). */
    private val maxCreepM: Double = Double.POSITIVE_INFINITY,
) {
    /** Where the car stopped, while held. */
    var anchor: LngLat? = null
        private set

    val holding: Boolean get() = anchor != null

    private var previous: Fix? = null
    private var fastStreak = 0

    fun reset() {
        anchor = null
        previous = null
        fastStreak = 0
    }

    /** True when [fix] is jitter around a standing car and should not move anything on screen. */
    fun update(fix: Fix): Boolean {
        val prev = previous
        previous = fix
        val r = radius(fix.accuracyM)
        val speed = fix.speedMps
        val a = anchor
        if (a != null) {
            val derived = if (speed == null && prev != null && fix.timeMs > prev.timeMs) {
                haversine(prev.position, fix.position) / ((fix.timeMs - prev.timeMs) / 1000.0)
            } else {
                null
            }
            val fast = (speed ?: derived ?: 0.0) >= exitSpeedMps
            fastStreak = if (fast) fastStreak + 1 else 0
            // No accuracy at all only comes from the simulator, which has no noise.
            val trusted = (fix.accuracyM ?: 0.0) <= TRUSTED_ACCURACY_M
            val crept = haversine(a, fix.position) > minOf(r * 1.5, maxCreepM)
            if ((fast && (trusted || fastStreak >= 2)) || crept) {
                anchor = null
                fastStreak = 0
                return false
            }
            return true
        }
        val slow = if (speed != null) {
            speed < enterSpeedMps
        } else {
            // No Doppler speed (Ferrostar's simulator): the move since the previous fix,
            // which must be both within the jitter radius and slower than walking pace.
            val dt = prev?.let { (fix.timeMs - it.timeMs) / 1000.0 } ?: 0.0
            val moved = prev?.let { haversine(it.position, fix.position) }
            moved != null && dt > 0 && moved <= r && moved / dt < enterSpeedMps
        }
        if (slow) {
            anchor = fix.position
            fastStreak = 0
        }
        return false
    }

    private fun radius(accuracyM: Double?): Double = (accuracyM ?: DEFAULT_ACCURACY_M).coerceIn(minRadiusM, maxRadiusM)

    companion object {
        private const val DEFAULT_ACCURACY_M = 10.0
        /** A single fast fix with at least this accuracy ends the hold. */
        private const val TRUSTED_ACCURACY_M = 20.0
    }
}
