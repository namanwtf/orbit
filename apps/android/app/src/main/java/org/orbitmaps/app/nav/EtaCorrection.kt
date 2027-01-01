package org.orbitmaps.app.nav

/**
 * A display-only nudge to the shown arrival time. Orbit routes on the phone, with no live
 * traffic feed, so the router's `durationRemaining` assumes every edge ahead runs near its own
 * free-flow speed: in a jam the shown arrival stays too optimistic. This looks at how fast the car
 * has ACTUALLY moved so far against the speed the whole route was planned at, and eases the shown
 * remaining time toward that same slowdown.
 *
 * It only ever changes a number on screen — the trip bar, the route overview, the per-stop lines
 * and the ongoing notification. It never feeds back into routing, guidance, off-route detection,
 * arrival detection or the router: those keep the route's own metres and seconds.
 *
 * It is deliberately timid, so the minutes never jump about and the estimate is never clearly worse
 * than the router's own:
 *  - **Warm-up** ([WARMUP_M], [WARMUP_S]): until the car has driven far and long enough to read a
 *    slowdown from, the factor stays 1.0 and the shown time is exactly the router's.
 *  - **Bounds** ([MIN_FACTOR]..[MAX_FACTOR]): one slow crawl, or a fast open stretch, cannot swing
 *    the estimate beyond a safe band.
 *  - **Damping** ([ALPHA]): each fix's reading is eased into the kept factor through an exponential
 *    moving average, so the arrival time drifts rather than jumps.
 *  - **Decay** ([DECAY_FROM_FRACTION]): the correction fades back to the router's own number over
 *    the final stretch, because congestion is local — the edges still ahead already carry their own
 *    planned speeds, so the nudge should ease off near the destination rather than dominate.
 *
 * The factor is a plain [Double] (1.0 = no change); the caller keeps it next to the trip's other
 * per-trip progress state ([org.orbitmaps.app.NavUi.etaFactor]) and opens each trip at the rider's
 * learned pace ([AdaptiveEta.initialFactor], 1.0 when nothing is learned yet), easing from there.
 * All of the math here is pure so it can be unit-tested.
 */
object EtaCorrection {
    /** Until the car has driven at least this far AND this long, there is too little to read: factor 1.0. */
    const val WARMUP_M = 300.0
    const val WARMUP_S = 60.0

    /** The slowdown ratio is clamped to this band: never cut the arrival much, never push it past 2.5× slower. */
    const val MIN_FACTOR = 0.8
    const val MAX_FACTOR = 2.5

    /** EMA weight for each fix's reading (fixes arrive about once a second): small, so the minutes ease in. */
    const val ALPHA = 0.15

    /**
     * The correction holds at full strength until this fraction of the route's length is still to go,
     * then tapers linearly to nothing at arrival. Congestion is local and the remaining edges already
     * carry their own planned speeds, so the nudge fades on the final approach.
     */
    const val DECAY_FROM_FRACTION = 0.25

    /**
     * The kept slowdown factor after one fix, eased from [previous] (a trip opens at the rider's learned pace, 1.0 when none is known).
     * [routeLengthM] / [routeDurationS] is the route's planned average speed; [drivenM] / [elapsedS] is
     * the car's average so far (the same signal the speed pill shows as "avg … this trip"). During
     * warm-up, or when an input is unusable, the factor is held where it was, so the shown time stays
     * the router's own. The fresh reading is clamped to [MIN_FACTOR]..[MAX_FACTOR] before it is eased in.
     */
    fun smoothed(previous: Double, routeLengthM: Double, routeDurationS: Double, drivenM: Double, elapsedS: Double): Double {
        val prev = if (previous.isFinite() && previous > 0.0) previous else 1.0
        // Not enough driving yet to mean anything: keep showing the router's own number.
        if (drivenM < WARMUP_M && elapsedS < WARMUP_S) return prev
        if (routeLengthM <= 0.0 || routeDurationS <= 0.0 || drivenM <= 0.0 || elapsedS <= 0.0) return prev
        val plannedSpeed = routeLengthM / routeDurationS
        val observedSpeed = drivenM / elapsedS
        if (!plannedSpeed.isFinite() || !observedSpeed.isFinite() || observedSpeed <= 0.0) return prev
        val reading = (plannedSpeed / observedSpeed).coerceIn(MIN_FACTOR, MAX_FACTOR)
        return (prev + ALPHA * (reading - prev)).coerceIn(MIN_FACTOR, MAX_FACTOR)
    }

    /**
     * The multiplier to apply to the shown remaining time at the current position: the kept [factor]
     * faded toward 1.0 over the last [DECAY_FROM_FRACTION] of the route. [remainingM] and [routeLengthM]
     * are in the same metres. Returns 1.0 (no change) when there is no usable route length.
     */
    fun displayFactor(factor: Double, remainingM: Double, routeLengthM: Double): Double {
        if (!factor.isFinite() || factor <= 0.0) return 1.0
        if (!remainingM.isFinite() || !routeLengthM.isFinite() || routeLengthM <= 0.0) return 1.0
        val remainingFraction = (remainingM / routeLengthM).coerceIn(0.0, 1.0)
        val strength = if (DECAY_FROM_FRACTION <= 0.0) 1.0 else (remainingFraction / DECAY_FROM_FRACTION).coerceIn(0.0, 1.0)
        return 1.0 + (factor - 1.0) * strength
    }

    /** The shown remaining time: the router's [rawRemainingS] scaled by [displayFactor]. Unusable input is returned as-is. */
    fun correctedRemainingS(rawRemainingS: Double, factor: Double, remainingM: Double, routeLengthM: Double): Double {
        if (!rawRemainingS.isFinite() || rawRemainingS <= 0.0) return rawRemainingS
        return rawRemainingS * displayFactor(factor, remainingM, routeLengthM)
    }
}
