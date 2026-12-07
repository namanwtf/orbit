package org.orbitmaps.app.location

import kotlin.math.abs

/**
 * The altitude of the last real GPS fix ([GpsLocationProvider]), so a position
 * built for the map (the shown, smoothed or snapped one) can carry the height
 * of the fix it came from, for a recorded track's `<ele>`. Kept in memory only.
 */
data class AltitudeSample(val timeMs: Long, val altitudeM: Double) {
    companion object {
        /** A sample this far (ms) from the shown position's fix time still belongs to it. */
        const val MAX_AGE_MS = 10_000L

        /** The altitude of [sample] when it is from about [timeMs] (the same fix or one just before); else null. */
        fun near(sample: AltitudeSample?, timeMs: Long, maxAgeMs: Long = MAX_AGE_MS): Double? {
            val s = sample ?: return null
            if (!s.altitudeM.isFinite() || s.timeMs <= 0L) return null
            return s.altitudeM.takeIf { abs(timeMs - s.timeMs) <= maxAgeMs }
        }
    }
}
