package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.UnitSystem
import kotlin.math.floor
import kotlin.math.roundToInt

public enum class DistanceUnit { METRE, KILOMETRE, FOOT, YARD, MILE }

/** Sub-mile fractions that are spoken as words ("half a mile"). */
public enum class MileFraction { QUARTER, HALF, THREE_QUARTERS }

/**
 * A distance rounded the way a driver wants to hear or read it. Language
 * neutral: a [Phrasebook] turns it into words.
 *
 * @property fraction set for spoken sub-mile distances; [value] then holds the
 *   exact fraction (0.25, 0.5, 0.75).
 */
public data class RoundedDistance(val value: Double, val unit: DistanceUnit, val fraction: MileFraction? = null) {
    /** Value without a trailing ".0", using a dot: "1.5", "300". */
    public fun number(): String {
        val r = (value * 10).roundToInt()
        return if (r % 10 == 0) (r / 10).toString() else "${r / 10}.${r % 10}"
    }
}

/**
 * Rounding rules for maneuver distances.
 *
 * Spoken distances are coarser than displayed ones, because "in 1.3 kilometres"
 * is harder to act on than "in 1.5 kilometres" and the prompt is re-spoken
 * closer to the maneuver anyway.
 */
public object Distances {
    private const val METRES_PER_MILE = 1609.344
    private const val METRES_PER_FOOT = 0.3048
    private const val METRES_PER_YARD = 0.9144

    /** Distance for voice prompts. */
    public fun spoken(meters: Double, units: UnitSystem): RoundedDistance {
        val m = meters.coerceAtLeast(0.0)
        return when (units) {
            UnitSystem.METRIC -> when {
                m < 100 -> RoundedDistance(roundTo(m, 10.0).coerceAtLeast(10.0), DistanceUnit.METRE)
                m < 500 -> RoundedDistance(roundTo(m, 50.0), DistanceUnit.METRE)
                m < 950 -> RoundedDistance(roundTo(m, 100.0), DistanceUnit.METRE)
                m < 9750 -> RoundedDistance(roundTo(m / 1000, 0.5).coerceAtLeast(1.0), DistanceUnit.KILOMETRE)
                else -> RoundedDistance(roundTo(m / 1000, 1.0), DistanceUnit.KILOMETRE)
            }
            UnitSystem.IMPERIAL_US -> {
                val mi = m / METRES_PER_MILE
                if (mi < 0.19) {
                    val ft = m / METRES_PER_FOOT
                    RoundedDistance((if (ft < 300) roundTo(ft, 50.0) else roundTo(ft, 100.0)).coerceAtLeast(50.0), DistanceUnit.FOOT)
                } else {
                    miles(mi)
                }
            }
            UnitSystem.IMPERIAL_UK -> {
                val mi = m / METRES_PER_MILE
                if (mi < 0.19) {
                    val yd = m / METRES_PER_YARD
                    RoundedDistance((if (yd < 100) roundTo(yd, 10.0) else roundTo(yd, 50.0)).coerceAtLeast(10.0), DistanceUnit.YARD)
                } else {
                    miles(mi)
                }
            }
        }
    }

    /** Distance for the turn card and trip rail: finer, never a word fraction. */
    public fun display(meters: Double, units: UnitSystem): RoundedDistance {
        val m = meters.coerceAtLeast(0.0)
        return when (units) {
            UnitSystem.METRIC -> when {
                m < 100 -> RoundedDistance(roundTo(m, 10.0), DistanceUnit.METRE)
                m < 950 -> RoundedDistance(roundTo(m, 50.0), DistanceUnit.METRE)
                m < 9950 -> RoundedDistance(roundTo(m / 1000, 0.1), DistanceUnit.KILOMETRE)
                else -> RoundedDistance(roundTo(m / 1000, 1.0), DistanceUnit.KILOMETRE)
            }
            UnitSystem.IMPERIAL_US, UnitSystem.IMPERIAL_UK -> {
                val mi = m / METRES_PER_MILE
                when {
                    mi < 0.1 && units == UnitSystem.IMPERIAL_US ->
                        RoundedDistance(roundTo(m / METRES_PER_FOOT, if (m / METRES_PER_FOOT < 100) 10.0 else 50.0), DistanceUnit.FOOT)
                    mi < 0.1 -> RoundedDistance(roundTo(m / METRES_PER_YARD, 10.0), DistanceUnit.YARD)
                    mi < 9.95 -> RoundedDistance(roundTo(mi, 0.1), DistanceUnit.MILE)
                    else -> RoundedDistance(roundTo(mi, 1.0), DistanceUnit.MILE)
                }
            }
        }
    }

    private fun miles(mi: Double): RoundedDistance = when {
        mi < 0.375 -> RoundedDistance(0.25, DistanceUnit.MILE, MileFraction.QUARTER)
        mi < 0.625 -> RoundedDistance(0.5, DistanceUnit.MILE, MileFraction.HALF)
        mi < 0.875 -> RoundedDistance(0.75, DistanceUnit.MILE, MileFraction.THREE_QUARTERS)
        mi < 9.75 -> RoundedDistance(roundTo(mi, 0.5).coerceAtLeast(1.0), DistanceUnit.MILE)
        else -> RoundedDistance(roundTo(mi, 1.0), DistanceUnit.MILE)
    }

    private fun roundTo(v: Double, step: Double): Double {
        val r = floor(v / step + 0.5) * step
        // Keep one decimal clean (0.1 steps accumulate binary noise).
        return (r * 10).roundToInt() / 10.0
    }
}
