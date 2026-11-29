package org.orbitmaps.app.location.fusion

import org.orbitmaps.app.geo.LngLat
import kotlin.math.exp

/**
 * Bridges short GPS outages (tunnels, underpasses, urban canyons) while
 * navigating: after [outageAfterMs] without a fix, the car moves on along the
 * route at the last measured speed, decaying with time constant [decayTauS]
 * (a car that braked in the tunnel does not race ahead), for at most
 * [maxOutageMs]. Then it stops: no position at all is better than a made-up one.
 *
 * It never invents a position off the route: it starts only from a recent
 * fix that lay on the route (within [RouteSnapper.toleranceM] of it), and
 * it does not cross the end of the current step — whether the car took the
 * turn there is unknown until the next real fix.
 *
 * Estimates carry an accuracy of at least [ESTIMATE_MIN_ACCURACY_M], above
 * the 32 m (step advance) and 25 m (route deviation) limits in
 * `NavigationEngine.controllerConfig()`: Ferrostar keeps counting distances
 * and speaking prompts from them, but never advances a step or reroutes on a
 * position nobody measured.
 *
 * Thread-safe: the location flow and its outage timer call in from different coroutines.
 */
class DeadReckoner(
    val outageAfterMs: Long = OUTAGE_AFTER_MS,
    private val maxOutageMs: Long = 45_000L,
    private val decayTauS: Double = 20.0,
    private val stopShortOfStepEndM: Double = 10.0,
    private val maxAnchorAccuracyM: Double = 50.0,
    private val maxAnchorAgeMs: Long = 10_000L,
) {
    data class Estimate(
        val position: LngLat,
        val along: Double,
        val bearing: Double,
        val speedMps: Double,
        val accuracyM: Double,
        /** Time of the estimate in the fixes' clock ([Fix.timeMs] of the anchor + elapsed). */
        val timeMs: Long,
        val elapsedMs: Long,
    )

    private class Anchor(val line: RouteLine, val along: Double, val speed: Double, val accuracy: Double, val fixTimeMs: Long, val monoMs: Long)

    private var anchor: Anchor? = null

    /** The last along-route position of a real fix, for windowed projection of the next one. */
    private var lastAlong: Double? = null
    private var lastLine: RouteLine? = null

    @Synchronized
    fun clear() {
        anchor = null
        lastAlong = null
        lastLine = null
    }

    /**
     * A real fix arrived ([monoMs]: when it was taken, on the monotonic clock
     * [estimate] is called with). It anchors the next outage if it is on [line].
     */
    @Synchronized
    fun onFix(line: RouteLine?, fix: Fix, monoMs: Long, nowMonoMs: Long = monoMs) {
        if (line == null || fix.estimated) {
            if (line == null) clear()
            return
        }
        if (line !== lastLine) {
            lastLine = line
            lastAlong = null
        }
        val acc = fix.accuracyM?.takeIf { it > 0 } ?: DEFAULT_ACCURACY_M
        val p = line.project(fix.position, lastAlong)
        // Off the route, poor, or stale (the cached last-known fix on start): nothing to reckon from.
        if (p == null || p.offsetM > RouteSnapper.toleranceM(acc) || acc > maxAnchorAccuracyM || nowMonoMs - monoMs > maxAnchorAgeMs) {
            anchor = null
            if (p == null || p.offsetM > RouteSnapper.toleranceM(acc)) lastAlong = null
            return
        }
        lastAlong = p.along
        anchor = Anchor(line, p.along, (fix.speedMps ?: 0.0).coerceAtLeast(0.0), acc, fix.timeMs, monoMs)
    }

    /** Where the car probably is at [nowMonoMs] on [line], or null (no outage yet, no anchor, outage too long, other route). */
    @Synchronized
    fun estimate(line: RouteLine?, nowMonoMs: Long): Estimate? {
        val a = anchor ?: return null
        if (line == null || line !== a.line) return null
        val elapsed = nowMonoMs - a.monoMs
        if (elapsed < outageAfterMs || elapsed > maxOutageMs) return null
        val t = elapsed / 1000.0
        val decay = exp(-t / decayTauS)
        val travelled = a.speed * decayTauS * (1 - decay)
        val limit = maxOf(a.along, minOf(line.nextStepEnd(a.along) - stopShortOfStepEndM, line.length))
        val along = (a.along + travelled).coerceAtMost(limit)
        val stopped = along >= limit
        return Estimate(
            position = line.pointAt(along),
            along = along,
            bearing = line.bearingAt(along),
            speedMps = if (stopped) 0.0 else a.speed * decay,
            accuracyM = maxOf(a.accuracy, ESTIMATE_MIN_ACCURACY_M) + ACCURACY_GROWTH * (along - a.along),
            timeMs = a.fixTimeMs + elapsed,
            elapsedMs = elapsed,
        )
    }

    companion object {
        /** At 1 Hz, two missed fixes and a bit: an outage, not a late fix. */
        const val OUTAGE_AFTER_MS = 2_500L

        /** Above Ferrostar's 32 m step-advance and 25 m deviation accuracy limits. */
        const val ESTIMATE_MIN_ACCURACY_M = 40.0

        private const val DEFAULT_ACCURACY_M = 20.0
        private const val ACCURACY_GROWTH = 0.1
    }
}
