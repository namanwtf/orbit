package org.orbitmaps.app.geo

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** A WGS84 position. Longitude first, like GeoJSON and the web app. */
data class LngLat(val lon: Double, val lat: Double)

private const val EARTH_R = 6_371_008.8
private const val RAD = PI / 180

/** Great-circle distance in metres. */
fun haversine(a: LngLat, b: LngLat): Double {
    val dLat = (b.lat - a.lat) * RAD
    val dLon = (b.lon - a.lon) * RAD
    val h = sin(dLat / 2) * sin(dLat / 2) + cos(a.lat * RAD) * cos(b.lat * RAD) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * EARTH_R * asin(sqrt(h.coerceIn(0.0, 1.0)))
}

/** Initial bearing from a to b, degrees clockwise from north, 0..360. */
fun bearing(a: LngLat, b: LngLat): Double {
    val dx = (b.lon - a.lon) * cos(a.lat * RAD)
    val dy = b.lat - a.lat
    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) < 1e-12) return 0.0
    return (atan2(dx, dy) / RAD + 360) % 360
}

/** Signed smallest difference b - a in degrees, -180..180. */
fun angleDelta(a: Double, b: Double): Double = ((b - a + 540) % 360) - 180

/** Cumulative distance (m) at each vertex of a polyline. */
fun cumulative(line: List<LngLat>): DoubleArray {
    val cum = DoubleArray(line.size)
    for (i in 1 until line.size) cum[i] = cum[i - 1] + haversine(line[i - 1], line[i])
    return cum
}

/** Nearest point on a polyline: offset from the line and distance along it (m). Local equirectangular projection. */
fun projectOnLine(line: List<LngLat>, cum: DoubleArray, p: LngLat): Pair<Double, Double> {
    val kx = 111_320 * cos(p.lat * RAD)
    val ky = 110_540.0
    var bestOff = Double.POSITIVE_INFINITY
    var bestAt = 0.0
    for (i in 0 until line.size - 1) {
        val a = line[i]
        val b = line[i + 1]
        val ax = (a.lon - p.lon) * kx
        val ay = (a.lat - p.lat) * ky
        val bx = (b.lon - p.lon) * kx
        val by = (b.lat - p.lat) * ky
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 > 0) (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0) else 0.0
        val off = hypot(ax + t * dx, ay + t * dy)
        if (off < bestOff) {
            bestOff = off
            bestAt = cum[i] + t * (cum[i + 1] - cum[i])
        }
    }
    return bestOff to bestAt
}

/** Point at distance [d] (m) along a polyline with cumulative distances [cum], plus the segment bearing there. */
fun pointAlong(line: List<LngLat>, cum: DoubleArray, d: Double): Pair<LngLat, Double> {
    if (line.isEmpty()) return LngLat(0.0, 0.0) to 0.0
    if (line.size == 1) return line[0] to 0.0
    if (d <= 0) return line[0] to bearing(line[0], line[1])
    val total = cum.last()
    if (d >= total) return line.last() to bearing(line[line.size - 2], line.last())
    var lo = 0
    var hi = cum.size - 1
    while (hi - lo > 1) {
        val mid = (lo + hi) ushr 1
        if (cum[mid] <= d) lo = mid else hi = mid
    }
    val a = line[lo]
    val b = line[hi]
    val seg = cum[hi] - cum[lo]
    val t = if (seg > 0) (d - cum[lo]) / seg else 0.0
    return LngLat(a.lon + (b.lon - a.lon) * t, a.lat + (b.lat - a.lat) * t) to bearing(a, b)
}

/** Is [p] inside a [west, south, east, north] box? */
fun inBbox(bbox: List<Double>, p: LngLat): Boolean =
    bbox.size == 4 && p.lon >= bbox[0] && p.lon <= bbox[2] && p.lat >= bbox[1] && p.lat <= bbox[3]
