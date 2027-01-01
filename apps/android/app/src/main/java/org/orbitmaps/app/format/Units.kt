package org.orbitmaps.app.format

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** How distances and speeds are shown. AUTO follows the device's region. */
enum class UnitsMode { AUTO, METRIC, IMPERIAL }

enum class UnitSystem { METRIC, IMPERIAL }

data class Quantity(val value: String, val unit: String) {
    override fun toString() = "$value $unit"

    /** For screen readers: "8.8 kilometres", "1 mile", "300 metres". */
    fun spoken(): String {
        val one = value == "1"
        val word = when (unit) {
            "km" -> if (one) "kilometre" else "kilometres"
            "m" -> if (one) "metre" else "metres"
            "mi" -> if (one) "mile" else "miles"
            "ft" -> if (one) "foot" else "feet"
            "yd" -> if (one) "yard" else "yards"
            else -> unit
        }
        return "$value $word"
    }
}

/**
 * Distance, speed, duration and clock formatting for drivers, worldwide.
 * Imperial road distances are used in the US, the UK, Liberia and Myanmar;
 * the UK counts short distances in yards, the US in feet.
 */
class Units(val system: UnitSystem, private val country: String = "", private val use24h: Boolean = true, private val locale: Locale = Locale.getDefault()) {

    val speedUnit: String get() = if (system == UnitSystem.IMPERIAL) "mph" else "km/h"

    /** "350 m", "1.2 km", "12 km" / "500 ft", "0.3 mi" — rounded the way drivers read them. */
    fun distance(m: Double): Quantity {
        val meters = if (m.isFinite()) m.coerceAtLeast(0.0) else 0.0
        if (system == UnitSystem.METRIC) {
            if (meters < 1000) {
                val step = if (meters < 100) 10 else if (meters < 300) 25 else 50
                val rounded = (meters / step).roundToInt() * step
                // 975 m and up round to 1000 m: that is "1.0 km".
                if (rounded < 1000) return Quantity(rounded.toString(), "m")
            }
            return Quantity(oneDecimalBelowTen(meters / 1000), "km")
        }
        val miles = meters / METERS_PER_MILE
        if (miles < 0.1) {
            return if (country == "GB") {
                val yd = meters / 0.9144
                val step = if (yd < 100) 10 else 25
                Quantity(((yd / step).roundToInt() * step).toString(), "yd")
            } else {
                val ft = meters / 0.3048
                val step = if (ft < 100) 10 else 50
                Quantity(((ft / step).roundToInt() * step).toString(), "ft")
            }
        }
        return Quantity(oneDecimalBelowTen(miles), "mi")
    }

    /**
     * A height for the elevation profile: whole metres ("120 m") or whole feet
     * ("390 ft"), never fractions — an elevation is read at a glance, not to the
     * metre.
     */
    fun elevation(m: Double): Quantity {
        val meters = if (m.isFinite()) m else 0.0
        return if (system == UnitSystem.IMPERIAL) {
            Quantity((meters / 0.3048).roundToLong().toString(), "ft")
        } else {
            Quantity(meters.roundToLong().toString(), "m")
        }
    }

    /** "9.9", then "10" (not "10.0") from 9.95 up: one decimal only while it still shows below ten. */
    private fun oneDecimalBelowTen(x: Double): String {
        val shown = oneDecimal(x)
        return if (shown.toDouble() < 10.0) shown else x.roundToLong().toString()
    }

    /** Speed from m/s in the display unit, rounded. */
    fun speed(mps: Double): Int = if (mps.isNaN()) 0 else (if (system == UnitSystem.IMPERIAL) mps * 2.236936 else mps * 3.6).roundToInt().coerceAtLeast(0)

    /** "12 min", "1 h 05 min". */
    fun duration(seconds: Double): String {
        // Not known (NaN) reads as 0 min rather than throwing.
        val s = if (seconds.isNaN()) 0.0 else seconds
        val min = (s / 60).roundToInt().coerceAtLeast(0)
        if (min < 60) return "$min min"
        return "${min / 60} h ${String.format(Locale.ROOT, "%02d", min % 60)} min"
    }

    /**
     * Arrival clock time in the device's time zone and 12/24 h preference. A time on a later day than
     * [nowMs] carries the number of days on ("03:30 +1"), so an arrival after midnight is not read as
     * earlier today; a time today or before has none.
     */
    fun clock(epochMs: Long, zone: ZoneId = ZoneId.systemDefault(), nowMs: Long = System.currentTimeMillis()): String {
        val pattern = if (use24h) "HH:mm" else "h:mm a"
        val at = Instant.ofEpochMilli(epochMs).atZone(zone)
        val days = java.time.temporal.ChronoUnit.DAYS.between(Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate(), at.toLocalDate())
        val time = DateTimeFormatter.ofPattern(pattern, locale).format(at)
        return if (days > 0) "$time +$days" else time
    }

    /**
     * Distance along a motorway (highway panel): like [distance], but with one
     * decimal up to 100 km or mi ("40.3 km"), as the distance markers count.
     */
    fun roadDistance(m: Double): Quantity {
        val q = distance(m)
        if (q.unit != "km" && q.unit != "mi") return q
        val v = (if (m.isFinite()) m.coerceAtLeast(0.0) else 0.0) / (if (q.unit == "km") 1000.0 else METERS_PER_MILE)
        return if (v < 99.95) Quantity(oneDecimal(v), q.unit) else q
    }

    private fun oneDecimal(x: Double): String = String.format(Locale.ROOT, "%.1f", x)

    companion object {
        const val METERS_PER_MILE = 1609.344
        private val IMPERIAL_COUNTRIES = setOf("US", "GB", "LR", "MM")

        fun systemFor(mode: UnitsMode, country: String): UnitSystem = when (mode) {
            UnitsMode.METRIC -> UnitSystem.METRIC
            UnitsMode.IMPERIAL -> UnitSystem.IMPERIAL
            UnitsMode.AUTO -> if (country.uppercase() in IMPERIAL_COUNTRIES) UnitSystem.IMPERIAL else UnitSystem.METRIC
        }
    }
}
