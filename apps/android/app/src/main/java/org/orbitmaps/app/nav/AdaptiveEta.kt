package org.orbitmaps.app.nav

/**
 * Bends the shown arrival time toward how THIS rider drives, using only the on-device
 * [RiderSpeedProfile] — no live traffic, no network. Pure, so the arithmetic is unit-tested off a
 * device. It only ever changes a number on screen; it never feeds back into routing, guidance,
 * off-route or arrival detection, which keep the router's own metres and seconds.
 *
 * Two places read it:
 *  - **The preview** ([scaledDurationS]): each option's planned duration is scaled by the rider's
 *    learned pace across the road classes the route actually runs on, so the time on the option card
 *    matches how this rider covers those roads. Cold start → scale 1.0 → the router's own time.
 *  - **The start of a trip** ([initialFactor]): the same pace becomes the opening value of the live
 *    ETA nudge ([EtaCorrection]), so the arrival time reflects the rider from the first second and
 *    then eases toward the actual pace of this drive.
 *
 * [blendedRemainingS] is the rolling-speed live estimate: remaining time re-read from the distance
 * still to go and the rider's recent speed, blended with the router's planned remainder, clamped and
 * smoothed so it is stable and cannot run to infinity at a standstill.
 */
object AdaptiveEta {
    /** One stretch of a route at one expected speed: its length and the road's planned km/h ([RouteInfo.SpeedRun]). */
    data class Segment(val distanceM: Double, val expectedKmh: Double)

    /**
     * The multiplier on a route's planned duration for [mode] given this rider's [profile]: the
     * time-weighted average, over the route's [segments], of 1 ÷ the learned speed ratio (a rider who
     * goes 1.2× the planned speed on a class of road spends 1/1.2 of the planned time there). Weighted
     * by each segment's planned time so the classes the route spends most time on count most. Returns
     * 1.0 (no change) for an empty or unusable route, or a cold profile.
     */
    fun durationScale(mode: TravelMode, segments: List<Segment>, profile: RiderSpeedProfile): Double {
        var plannedTotal = 0.0
        var riderTotal = 0.0
        for (s in segments) {
            if (!s.distanceM.isFinite() || !s.expectedKmh.isFinite() || s.distanceM <= 0.0 || s.expectedKmh <= 0.0) continue
            val plannedTime = s.distanceM / (s.expectedKmh / 3.6)
            val ratio = profile.ratioFor(mode, s.expectedKmh)
            if (ratio <= 0.0) continue
            plannedTotal += plannedTime
            riderTotal += plannedTime / ratio
        }
        if (plannedTotal <= 0.0) return 1.0
        return riderTotal / plannedTotal
    }

    /** The router's [routerDurationS] scaled to this rider ([durationScale]); unusable input is returned as-is. */
    fun scaledDurationS(routerDurationS: Double, mode: TravelMode, segments: List<Segment>, profile: RiderSpeedProfile): Double {
        if (!routerDurationS.isFinite() || routerDurationS <= 0.0) return routerDurationS
        return routerDurationS * durationScale(mode, segments, profile)
    }

    /**
     * The opening value for the live ETA nudge ([EtaCorrection.smoothed]'s first `previous`), from the
     * rider's learned pace over [segments], clamped to the nudge's own band so the two stay consistent.
     * Cold profile → 1.0, i.e. the router's time until this drive reads its own pace.
     */
    fun initialFactor(mode: TravelMode, segments: List<Segment>, profile: RiderSpeedProfile): Double =
        durationScale(mode, segments, profile).coerceIn(EtaCorrection.MIN_FACTOR, EtaCorrection.MAX_FACTOR)

    /** How much weight the rolling-speed estimate carries against the router's planned remainder in [blendedRemainingS]. */
    const val BLEND = 0.5

    /** Each call eases this far from the last shown value toward the blend, so the minutes drift rather than jump. */
    const val SMOOTH = 0.2

    /** Below this ground speed the rider is stopped (a light): the distance estimate is dropped so the ETA cannot blow up. */
    const val MIN_SPEED_MPS = 0.5

    /** The distance estimate is held to this band around the planned remainder, so one bad speed cannot dominate. */
    const val MIN_BAND = 0.5
    const val MAX_BAND = 3.0

    /**
     * The remaining time to show, re-read live from the rider's recent pace. [plannedRemainingS] is the
     * router's remainder, [remainingM] the distance still to go along the route, [recentSpeedMps] the
     * rider's rolling-average ground speed, [prevShownS] the last value shown (for smoothing; pass a
     * non-positive value at the first fix). The distance estimate ([remainingM] ÷ [recentSpeedMps]) is
     * clamped to [MIN_BAND]..[MAX_BAND] of the planned remainder, blended with it ([BLEND]), then eased
     * from [prevShownS] ([SMOOTH]). A standstill or an unusable speed falls back to the planned
     * remainder, so the estimate never divides by zero or runs away at a red light.
     */
    fun blendedRemainingS(plannedRemainingS: Double, remainingM: Double, recentSpeedMps: Double, prevShownS: Double): Double {
        if (!plannedRemainingS.isFinite() || plannedRemainingS <= 0.0) return plannedRemainingS
        val target = if (recentSpeedMps.isFinite() && recentSpeedMps >= MIN_SPEED_MPS && remainingM.isFinite() && remainingM > 0.0) {
            val fromSpeed = (remainingM / recentSpeedMps).coerceIn(plannedRemainingS * MIN_BAND, plannedRemainingS * MAX_BAND)
            (1.0 - BLEND) * plannedRemainingS + BLEND * fromSpeed
        } else {
            plannedRemainingS
        }
        return if (prevShownS.isFinite() && prevShownS > 0.0) prevShownS + SMOOTH * (target - prevShownS) else target
    }
}
