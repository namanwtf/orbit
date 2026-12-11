package org.orbitmaps.app.ui

import org.orbitmaps.app.format.Units

/**
 * The speed arc's fill and cap and the trip's average speed, as the speed
 * circle had them before the calmer redesign, kept apart from Compose so they
 * are unit-tested. The speed pill draws the arc round its speed disc and shows
 * the average in its small text.
 */
object SpeedCluster {
    /** Trips shorter than this have no meaningful average yet. */
    const val MIN_AVERAGE_S = 5.0

    /**
     * The speed the arc reads as full: the posted/estimated limit when there
     * is one (so the arc fills exactly at the limit), else a sensible
     * open-road maximum for the unit so the arc still means something.
     */
    fun speedCap(limitInUnit: Int?, imperial: Boolean): Int = limitInUnit?.takeIf { it > 0 } ?: if (imperial) 80 else 130

    /** How full the arc is, 0…1, the current speed against [cap]. */
    fun arcFraction(speed: Int, cap: Int): Float = if (cap <= 0) 0f else (speed.toFloat() / cap).coerceIn(0f, 1f)

    /** Average speed of the trip so far in m/s, or null before it has run long enough to mean anything. */
    fun averageMps(drivenM: Double, tripTimeS: Double): Double? =
        if (!drivenM.isFinite() || !tripTimeS.isFinite() || tripTimeS < MIN_AVERAGE_S || drivenM <= 0.0) null else drivenM / tripTimeS

    /** The average speed as the driver reads it in the display unit, or "—" when there is none yet. */
    fun averageText(drivenM: Double, tripTimeS: Double, units: Units): String =
        averageMps(drivenM, tripTimeS)?.let { units.speed(it).toString() } ?: "—"

    /** What TalkBack says for the trip's average speed. */
    fun averageSpoken(mps: Double, units: Units): String = "Average speed ${units.speed(mps)} ${units.speedUnit}"

    /** Distance left on the route in metres, never negative; null without a route. */
    fun remainingM(routeLength: Double?, travelled: Double?): Double? =
        if (routeLength == null || travelled == null || !routeLength.isFinite() || !travelled.isFinite()) null else (routeLength - travelled).coerceAtLeast(0.0)
}
