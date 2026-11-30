package org.orbitmaps.app.tracks

import org.orbitmaps.app.geo.haversine

/** Where a recording is in its life: capturing, stopped (ready to save), or none. */
enum class RecordState { RECORDING, STOPPED }

/**
 * A recording in progress or just stopped, held in memory until the user saves
 * it (nothing is written to disk per point, so a drive wakes no disk). The
 * points are already thinned by [TrackFilter] as they come in.
 */
data class Recording(
    val state: RecordState,
    val startedAt: Long,
    val points: List<TrackPoint> = emptyList(),
) {
    val pointCount: Int get() = points.size

    /** Ground distance so far (m). */
    val lengthM: Double
        get() {
            var sum = 0.0
            for (i in 1 until points.size) sum += haversine(points[i - 1].position, points[i].position)
            return sum
        }

    /** The next point appended when [TrackFilter] keeps it; otherwise the recording is unchanged. */
    fun offer(p: TrackPoint): Recording {
        if (state != RecordState.RECORDING) return this
        val last = points.lastOrNull()
        if (last != null && !TrackFilter.keep(last, p)) return this
        return copy(points = points + p)
    }

    fun stopped(): Recording = if (state == RecordState.STOPPED) this else copy(state = RecordState.STOPPED)
}

/**
 * How sparse the recorded points are, so recording stays battery-light and the
 * file small: a new point is kept only once the car has both moved at least
 * [MIN_DISTANCE_M] and let [MIN_INTERVAL_MS] pass since the last kept point.
 * Standing still therefore records nothing, and the recorder never asks the
 * GPS for more fixes than the app already receives (it only thins the stream
 * the map already uses).
 */
object TrackFilter {
    /** At least this far from the last kept point (m). */
    const val MIN_DISTANCE_M = 5.0

    /** And at least this long after it (ms). */
    const val MIN_INTERVAL_MS = 1_000L

    fun keep(
        last: TrackPoint,
        next: TrackPoint,
        minDistanceM: Double = MIN_DISTANCE_M,
        minIntervalMs: Long = MIN_INTERVAL_MS,
    ): Boolean {
        val farEnough = haversine(last.position, next.position) >= minDistanceM
        // With no times (an imported point has none), distance alone decides.
        val longEnough = last.timeMs == null || next.timeMs == null || (next.timeMs - last.timeMs) >= minIntervalMs
        return farEnough && longEnough
    }
}
