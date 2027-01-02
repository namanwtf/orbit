package org.orbitmaps.app.drive

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.haversine
import kotlin.math.abs

/**
 * When the cruise layer recomputes what is ahead. It never polls: every fix the
 * free drive already collects offers a [Sample] (where the car is, where it
 * points, the clock), and this decides whether enough has changed — and enough
 * time has passed — to do the work again. That keeps the heavy part (scanning
 * the offline index along the heading) rare, which is what the battery cares
 * about; between recomputes the distances are simply shifted with the car
 * ([CruiseLayer]).
 *
 * Injectable and Android-free: the clock is a plain [Long] and the geometry is
 * the shared [haversine]/[angleDelta], so the whole rule runs in JVM tests.
 */
object CruiseCadence {
    /** One reading a fix gives: the position, the heading (degrees from north, null when unknown), the clock. */
    data class Sample(val at: LngLat, val headingDeg: Double?, val timeMs: Long)

    /**
     * True when [now] warrants a fresh recompute against [last] (the sample the
     * current selection was made at; null before the first). The rate limit in
     * [tuning] comes first — never recompute within [CruiseTuning.minIntervalMs]
     * of the last, whatever the distance — then a recompute is due once the car
     * has driven [CruiseTuning.recomputeM] or turned [CruiseTuning.recomputeTurnDeg]
     * since. A sample with no heading cannot start or redo a heading-based
     * selection, so it is never due on its own.
     */
    fun due(last: Sample?, now: Sample, tuning: CruiseTuning): Boolean {
        if (now.headingDeg == null) return false
        if (last == null) return true
        if (now.timeMs - last.timeMs < tuning.minIntervalMs) return false
        val moved = haversine(last.at, now.at)
        if (moved >= tuning.recomputeM) return true
        val h0 = last.headingDeg ?: return true
        return abs(angleDelta(h0, now.headingDeg)) >= tuning.recomputeTurnDeg
    }
}
