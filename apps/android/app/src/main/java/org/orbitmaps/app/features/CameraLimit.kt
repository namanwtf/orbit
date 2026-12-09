package org.orbitmaps.app.features

import org.orbitmaps.app.nav.SpeedLimit
import kotlin.math.roundToInt

/**
 * A speed camera's own limit, from its features-index extra: `;`-separated
 * fields with `maxspeed=<n>` and, in mph countries, `unit=mph`
 * (infra/scripts/build_features_index.py). Packs built before that carry the
 * raw OSM value instead (`maxspeed=30 mph`, `maxspeed=30mph`, `maxspeed=RU:urban`,
 * `maxspeed=none`), so both forms are read: a unit after the number counts,
 * and a value that is not a number of km/h or mph is no limit at all.
 */
object CameraLimit {
    private const val KMH_PER_MPH = 1.609344

    /** The limit as the sign reads (value and unit), or null when the row has no usable one. */
    fun parse(extra: String): SpeedLimit? {
        var value: Int? = null
        var unit = "km/h"
        var seen = false
        for (field in extra.split(';')) {
            val eq = field.indexOf('=')
            if (eq <= 0) continue
            val v = field.substring(eq + 1).trim()
            when (field.substring(0, eq).trim()) {
                "maxspeed" -> if (!seen) {
                    seen = true
                    val parsed = value(v) ?: return null
                    value = parsed.value
                    if (parsed.unit == "mph") unit = "mph"
                }
                "unit" -> if (v.equals("mph", ignoreCase = true)) unit = "mph"
            }
        }
        return value?.let { SpeedLimit(it, unit) }
    }

    /** The limit in km/h, rounded (what the speed is compared with). */
    fun kmh(limit: SpeedLimit): Int = if (limit.unit == "mph") (limit.value * KMH_PER_MPH).roundToInt() else limit.value

    /** One raw value: "50", "50 km/h", "30 mph", "30mph"; null for "none", "signals", "RU:urban", knots and the like. */
    private fun value(raw: String): SpeedLimit? {
        var t = raw.trim().lowercase()
        var unit = "km/h"
        when {
            t.endsWith("mph") -> {
                unit = "mph"
                t = t.removeSuffix("mph").trim()
            }
            t.endsWith("km/h") -> t = t.removeSuffix("km/h").trim()
            t.endsWith("kmh") -> t = t.removeSuffix("kmh").trim()
            t.endsWith("kph") -> t = t.removeSuffix("kph").trim()
        }
        if (t.isEmpty() || !t.all { it in '0'..'9' } || t.length > 3) return null
        val n = t.toInt()
        return if (n in 1..299) SpeedLimit(n, unit) else null
    }
}
