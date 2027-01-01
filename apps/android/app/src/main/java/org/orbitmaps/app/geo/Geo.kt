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

/**
 * Does the polyline [line] touch a [west, south, east, north] box? True when a vertex is inside
 * (edges included, as [inBbox]) or a segment crosses the box — so a long segment that passes
 * straight through with no vertex inside still counts, which sampling the line point by point can
 * miss. Like [inBbox], this is a plain bounds test: a box that wraps the antimeridian (west > east)
 * is not understood (its own reader, [org.orbitmaps.app.packs.RegionLocator], handles those). An
 * empty line, a single point outside the box, or a malformed box give false.
 */
fun crossesBbox(bbox: List<Double>, line: List<LngLat>): Boolean {
    if (bbox.size != 4 || line.isEmpty()) return false
    if (line.size == 1) return inBbox(bbox, line[0])
    for (i in 1 until line.size) {
        if (segmentCrossesBox(bbox, line[i - 1], line[i])) return true
    }
    return false
}

// Cohen–Sutherland region codes for a point against the box edges.
private const val BOX_LEFT = 1
private const val BOX_RIGHT = 2
private const val BOX_BOTTOM = 4
private const val BOX_TOP = 8

private fun boxCode(bbox: List<Double>, lon: Double, lat: Double): Int {
    var code = 0
    if (lon < bbox[0]) code = code or BOX_LEFT else if (lon > bbox[2]) code = code or BOX_RIGHT
    if (lat < bbox[1]) code = code or BOX_BOTTOM else if (lat > bbox[3]) code = code or BOX_TOP
    return code
}

/** Cohen–Sutherland: does the segment [a]–[b] intersect the axis-aligned box [bbox]? Endpoints on an edge count. */
private fun segmentCrossesBox(bbox: List<Double>, a: LngLat, b: LngLat): Boolean {
    var x0 = a.lon
    var y0 = a.lat
    var x1 = b.lon
    var y1 = b.lat
    var c0 = boxCode(bbox, x0, y0)
    var c1 = boxCode(bbox, x1, y1)
    while (true) {
        if (c0 and c1 != 0) return false // both endpoints share an outside half-plane: no crossing
        if (c0 or c1 == 0) return true // what is left lies within the box
        val out = if (c0 != 0) c0 else c1
        val x: Double
        val y: Double
        when {
            out and BOX_TOP != 0 -> { x = x0 + (x1 - x0) * (bbox[3] - y0) / (y1 - y0); y = bbox[3] }
            out and BOX_BOTTOM != 0 -> { x = x0 + (x1 - x0) * (bbox[1] - y0) / (y1 - y0); y = bbox[1] }
            out and BOX_RIGHT != 0 -> { y = y0 + (y1 - y0) * (bbox[2] - x0) / (x1 - x0); x = bbox[2] }
            else -> { y = y0 + (y1 - y0) * (bbox[0] - x0) / (x1 - x0); x = bbox[0] }
        }
        if (out == c0) {
            x0 = x
            y0 = y
            c0 = boxCode(bbox, x0, y0)
        } else {
            x1 = x
            y1 = y
            c1 = boxCode(bbox, x1, y1)
        }
    }
}
