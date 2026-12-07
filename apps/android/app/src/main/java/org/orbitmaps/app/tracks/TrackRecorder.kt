package org.orbitmaps.app.tracks

import org.orbitmaps.app.geo.haversine

/** Where a recording is in its life: capturing, stopped (ready to save), or none. */
enum class RecordState { RECORDING, STOPPED }

/**
 * A recording in progress or just stopped. It is held in memory and written to
 * disk only at boundaries (tracks/RecordingStore: every [RecordingStore.EVERY_POINTS]
 * kept points, when Orbit leaves the screen, on stop), never per point, so a
 * recording that Orbit could not finish (the app closed, the phone switched off)
 * is offered again at the next start. The points are already thinned by
 * [TrackFilter] as they come in.
 *
 * [breakNext]: the next kept point starts a new segment (a recording continued
 * after Orbit closed or after Stop). [restored]: read back from disk at start,
 * so the Tracks page offers Continue or Save.
 */
data class Recording(
    val state: RecordState,
    val startedAt: Long,
    val points: List<TrackPoint> = emptyList(),
    val breakNext: Boolean = false,
    val restored: Boolean = false,
) {
    val pointCount: Int get() = points.size

    /** Ground distance so far (m), not across a gap between segments. */
    val lengthM: Double get() = TrackSegments.lengthM(points)

    /**
     * The next point appended when [TrackFilter] keeps it; otherwise the recording is unchanged.
     * After a gap ([TrackGap]) or when [breakNext] is set, the point starts a new segment: the
     * straight line across the gap is not drawn and not counted.
     */
    fun offer(p: TrackPoint): Recording {
        if (state != RecordState.RECORDING) return this
        val last = points.lastOrNull() ?: return copy(points = listOf(p.copy(segStart = false)), breakNext = false)
        if (breakNext || TrackGap.isGap(last, p)) return copy(points = points + p.copy(segStart = true), breakNext = false)
        if (!TrackFilter.keep(last, p)) return this
        return copy(points = points + p.copy(segStart = false))
    }

    fun stopped(): Recording = if (state == RecordState.STOPPED) this else copy(state = RecordState.STOPPED)

    /** Capture again after Stop or after a restore; the next point starts a new segment. */
    fun resumed(): Recording =
        if (state == RecordState.RECORDING) this else copy(state = RecordState.RECORDING, breakNext = points.isNotEmpty(), restored = false)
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

/**
 * When two consecutive fixes are too far apart to be joined by a straight line:
 * nothing was recorded in between (Orbit was closed or had no fix for a while)
 * or the position jumped. Standing still for a long time is not a gap (the
 * distance stays small), and neither is a short GPS pause at driving speed.
 */
object TrackGap {
    /** No fix for at least this long (ms)… */
    const val MAX_PAUSE_MS = 60_000L

    /** …and moved at least this far meanwhile (m). */
    const val PAUSE_MIN_DISTANCE_M = 100.0

    /** A step at least this long (m)… */
    const val JUMP_MIN_DISTANCE_M = 1_000.0

    /** …faster than any vehicle (m/s, about 360 km/h) is a jump. */
    const val JUMP_SPEED_MPS = 100.0

    fun isGap(last: TrackPoint, next: TrackPoint): Boolean {
        val lastT = last.timeMs ?: return false
        val nextT = next.timeMs ?: return false
        val dt = nextT - lastT
        val d = haversine(last.position, next.position)
        if (dt >= MAX_PAUSE_MS && d >= PAUSE_MIN_DISTANCE_M) return true
        if (d >= JUMP_MIN_DISTANCE_M && (dt <= 0 || d / (dt / 1000.0) > JUMP_SPEED_MPS)) return true
        return false
    }
}
