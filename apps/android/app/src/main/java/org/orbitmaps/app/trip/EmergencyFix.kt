package org.orbitmaps.app.trip

import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import kotlin.math.abs

/**
 * A measured position: from the GPS (or a position the phone had cached), never a simulated drive
 * or the map centre. [timeMs] is when it was measured (wall clock), [accuracyM] how exact it is.
 */
data class RealFix(val position: LngLat, val timeMs: Long, val accuracyM: Double?)

/**
 * How the emergency card and its SMS say where the user is. A position measured within
 * [FRESH_MS] is "where you are"; an older one (a cached fix at a cold start, the last one before
 * the GPS was lost) is said to be the last known one, with its age and accuracy, so nobody is sent
 * to a place the user left long ago without knowing it. Pure, so it is tested without a phone.
 */
object EmergencyFix {
    /** A fix this recent is the position now. */
    const val FRESH_MS = 60_000L

    /** How often the open card refreshes the age it shows. */
    const val TICK_MS = 30_000L

    /** Whether [fix] was measured within [FRESH_MS] of [nowMs] (a clock a little ahead of the GPS's counts as fresh). */
    fun isFresh(fix: RealFix, nowMs: Long): Boolean = abs(nowMs - fix.timeMs) <= FRESH_MS

    /** "Last known, 12 min ago, ±40 m" (or "±130 ft" in [units] that are imperial) under the coordinates; null for a fresh fix. */
    fun staleLine(fix: RealFix, nowMs: Long, units: Units? = null): String? {
        if (isFresh(fix, nowMs)) return null
        return listOfNotNull("Last known", ago(nowMs - fix.timeMs), fix.accuracyM?.let { accuracy(it, units) }).joinToString(", ")
    }

    /** "3 min ago", "1 h 20 min ago", "2 days ago". */
    fun ago(ageMs: Long): String {
        val min = (ageMs.coerceAtLeast(0L) / 60_000L)
        return when {
            min < 1 -> "less than a minute ago"
            min < 60 -> "$min min ago"
            min < 24 * 60 -> if (min % 60 == 0L || min >= 6 * 60) "${min / 60} h ago" else "${min / 60} h ${min % 60} min ago"
            else -> (min / (24 * 60)).let { d -> if (d == 1L) "1 day ago" else "$d days ago" }
        }
    }

    /**
     * "±8 m", "±1.2 km"; with imperial [units] (the Units setting), as the rest of the app shows
     * distances: "±30 ft" (yards in the UK), "±0.9 mi". Never "±0": a radius under the
     * smallest step is said as that step, which errs on the cautious side.
     */
    fun accuracy(m: Double, units: Units? = null): String? {
        if (!m.isFinite() || m <= 0) return null
        if (units != null && units.system == UnitSystem.IMPERIAL) {
            val q = units.distance(m)
            return "±" + (if (q.value == "0") q.copy(value = "10") else q)
        }
        return if (m < 1000) "±${Math.round(m)} m" else "±" + String.format(java.util.Locale.ROOT, "%.1f", m / 1000).removeSuffix(".0") + " km"
    }
}
