package org.orbitmaps.app.map

import org.orbitmaps.app.geo.LngLat
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * GeoJSON text for route lines, written without `String.format`: a route of
 * 125 km has thousands of points, and `String.format` per coordinate takes a
 * noticeable fraction of a second on a phone. The text is the same as
 * `"[%.6f,%.6f]"` with `Locale.ROOT` (six decimals, `.` as the separator).
 * Plain Kotlin, unit-tested; the route's text is built once per route, off
 * the main thread ([org.orbitmaps.app.nav.RouteInfo.lineGeoJson]).
 */
object GeoJsonText {
    /** A LineString feature with no properties. */
    fun lineFeature(line: List<LngLat>): String {
        val sb = StringBuilder(64 + line.size * 24)
        sb.append("""{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[""")
        for ((i, p) in line.withIndex()) {
            if (i > 0) sb.append(',')
            coord(sb, p)
        }
        sb.append("]}}")
        return sb.toString()
    }

    /** `[lon,lat]` with six decimals each. */
    fun coord(sb: StringBuilder, p: LngLat) {
        sb.append('[')
        fixed6(sb, p.lon)
        sb.append(',')
        fixed6(sb, p.lat)
        sb.append(']')
    }

    /** [v] with exactly six decimals ("-0.000001", "114.050000"); non-finite values as 0. */
    fun fixed6(sb: StringBuilder, v: Double) {
        if (!v.isFinite()) {
            sb.append("0.000000")
            return
        }
        val micro = (abs(v) * 1_000_000.0).roundToLong()
        if (v < 0 && micro != 0L) sb.append('-')
        sb.append(micro / 1_000_000)
        sb.append('.')
        val frac = (micro % 1_000_000).toString()
        for (k in frac.length until 6) sb.append('0')
        sb.append(frac)
    }
}
