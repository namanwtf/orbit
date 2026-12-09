package org.orbitmaps.app.ev

import org.orbitmaps.app.format.Units
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * Settings, Vehicle and trips, Electric car: off by default. [fullRangeM] is
 * the range the driver gets on a full charge (metres, whatever the display
 * units), [chargePct] the charge now (0 to 100). Both are typed by the user;
 * Orbit has no vehicle list and no consumption model.
 */
data class EvCar(
    val enabled: Boolean = false,
    val fullRangeM: Double? = null,
    val chargePct: Int? = null,
) {
    /** On, with both numbers set: only then are charge estimates shown. */
    val ready: Boolean get() = enabled && fullRangeM != null && fullRangeM > 0 && chargePct != null
}

/**
 * The range arithmetic, kept plain so it can be stated on screen: the range
 * now is the full range times the charge, and each kilometre driven uses
 * the same share of the full range. Orbit plans to arrive with at least
 * [MARGIN_PCT] % left (the safety margin), and says so wherever it estimates.
 */
object EvRange {
    /** Arrive with at least this much charge left (percent of a full charge). */
    const val MARGIN_PCT = 10

    /** A full range typed outside this (km or mi) is not taken. */
    const val MIN_RANGE = 10.0
    const val MAX_RANGE = 2_000.0

    /** Rounding slack (m) so a station exactly at the margin counts as reachable. */
    private const val SLACK_M = 0.5

    /** Estimated range now (m): full range × charge. */
    fun rangeNowM(fullRangeM: Double, chargePct: Double): Double = (fullRangeM * chargePct / 100.0).coerceAtLeast(0.0)

    /** How far (m) the car can go and still keep [MARGIN_PCT] % in hand. */
    fun usableM(fullRangeM: Double, chargePct: Double): Double = (fullRangeM * (chargePct - MARGIN_PCT) / 100.0).coerceAtLeast(0.0)

    /** Estimated charge (percent, may go below 0) after driving [distanceM] from [chargePct]. */
    fun chargeAfter(fullRangeM: Double, chargePct: Double, distanceM: Double): Double = chargePct - distanceM / fullRangeM * 100.0

    /** Whether [distanceM] can be driven from [chargePct] arriving with at least the margin. */
    fun reaches(fullRangeM: Double, chargePct: Double, distanceM: Double): Boolean =
        chargePct >= MARGIN_PCT && distanceM <= usableM(fullRangeM, chargePct) + SLACK_M

    /** The charge is already under [MARGIN_PCT]: [reaches] is false at any distance, so the app falls back to [reachesOnWhatIsLeft]. */
    fun belowMargin(chargePct: Double): Boolean = chargePct < MARGIN_PCT

    /** Whether [distanceM] can be driven from [chargePct] at all, using the margin too (arriving with 0 % or more). */
    fun reachesOnWhatIsLeft(fullRangeM: Double, chargePct: Double, distanceM: Double): Boolean =
        distanceM <= rangeNowM(fullRangeM, chargePct) + SLACK_M

    /** A charge estimate as shown: whole percent, rounded down (the cautious side); never below 0. */
    fun shownPct(pct: Double): Int = floor(pct + 1e-9).toInt().coerceAtLeast(0)

    /** Metres in one display unit (km or mi). */
    fun unitM(imperial: Boolean): Double = if (imperial) Units.METERS_PER_MILE else 1_000.0

    fun unitLabel(imperial: Boolean): String = if (imperial) "miles" else "km"

    /** A typed full range ("420", "262,5") in km or mi, as metres; null when blank or out of [MIN_RANGE]..[MAX_RANGE]. */
    fun parseRange(text: String, imperial: Boolean): Double? {
        val n = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (!n.isFinite() || n < MIN_RANGE || n > MAX_RANGE) return null
        return n * unitM(imperial)
    }

    /** A typed charge ("80", "80 %") as 0..100; null when blank or out of range. */
    fun parseCharge(text: String): Int? {
        val n = text.trim().removeSuffix("%").trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (!n.isFinite() || n < 0 || n > 100) return null
        return n.roundToLong().toInt()
    }

    /** The stored full range in the field's unit, whole numbers ("420"). */
    fun rangeField(fullRangeM: Double, imperial: Boolean): String = (fullRangeM / unitM(imperial)).roundToLong().toString()

    /** The charge stepped by [delta] (the route preview's − and + buttons), kept in 0..100. */
    fun step(chargePct: Int, delta: Int): Int = (chargePct + delta).coerceIn(0, 100)
}
