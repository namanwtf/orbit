package org.orbitmaps.guidance

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

/** A WGS84 position. Longitude first, like GeoJSON and the region packs. */
public data class LngLat(val lon: Double, val lat: Double)

/** A point in a flat, metric or normalized plane. */
public data class Point(val x: Double, val y: Double) {
    public operator fun minus(o: Point): Point = Point(x - o.x, y - o.y)
    public operator fun plus(o: Point): Point = Point(x + o.x, y + o.y)
    public operator fun times(k: Double): Point = Point(x * k, y * k)
    public fun length(): Double = hypot(x, y)
}

internal const val EARTH_RADIUS_M = 6_371_008.8

internal fun Double.toRad(): Double = this * PI / 180.0
internal fun Double.toDeg(): Double = this * 180.0 / PI

/** Normalizes an angle in degrees to (-180, 180]. */
internal fun normDeg(a: Double): Double {
    var d = a % 360.0
    if (d <= -180.0) d += 360.0
    if (d > 180.0) d -= 360.0
    return d
}

/**
 * Equirectangular projection around an origin: x east, y north, in metres.
 * Accurate to well under a metre within the few hundred metres that junctions
 * and maneuvers care about, and much cheaper than a real projection.
 */
public class LocalProjection(public val origin: LngLat) {
    private val kx = EARTH_RADIUS_M * cos(origin.lat.toRad()) * PI / 180.0
    private val ky = EARTH_RADIUS_M * PI / 180.0

    public fun toLocal(p: LngLat): Point = Point((p.lon - origin.lon) * kx, (p.lat - origin.lat) * ky)
    public fun toLngLat(p: Point): LngLat = LngLat(origin.lon + p.x / kx, origin.lat + p.y / ky)
}

/** Compass bearing in degrees (0 = north, clockwise) of a local-plane vector. */
internal fun bearingOf(v: Point): Double {
    val b = atan2(v.x, v.y).toDeg()
    return if (b < 0) b + 360.0 else b
}

/** Great-circle distance in metres. */
public fun haversine(a: LngLat, b: LngLat): Double {
    val dLat = (b.lat - a.lat).toRad()
    val dLon = (b.lon - a.lon).toRad()
    val s = kotlin.math.sin(dLat / 2).let { it * it } +
        cos(a.lat.toRad()) * cos(b.lat.toRad()) * kotlin.math.sin(dLon / 2).let { it * it }
    return 2 * EARTH_RADIUS_M * kotlin.math.asin(sqrt(s.coerceIn(0.0, 1.0)))
}

/**
 * Where a point lies relative to a polyline: the distance along it to the
 * closest point, and the signed lateral offset (positive = right of the
 * direction of travel).
 */
public data class PolylinePosition(val along: Double, val lateral: Double)

/**
 * Projects [p] onto [line] (both in the same local metric plane). Returns null
 * for a line with fewer than two points.
 */
public fun projectOnPolyline(line: List<Point>, p: Point): PolylinePosition? {
    if (line.size < 2) return null
    var best: PolylinePosition? = null
    var bestDist = Double.MAX_VALUE
    var start = 0.0
    for (i in 0 until line.size - 1) {
        val a = line[i]
        val b = line[i + 1]
        val ab = b - a
        val len2 = ab.x * ab.x + ab.y * ab.y
        val len = sqrt(len2)
        val t = if (len2 == 0.0) 0.0 else (((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / len2).coerceIn(0.0, 1.0)
        val q = a + ab * t
        val d = (p - q).length()
        if (d < bestDist) {
            bestDist = d
            // Cross product sign: positive when p is to the right of a→b.
            val cross = ab.x * (p.y - a.y) - ab.y * (p.x - a.x)
            best = PolylinePosition(start + t * len, if (cross > 0) -d else d)
        }
        start += len
    }
    return best
}

/** Total length of a local-plane polyline in its own units. */
public fun polylineLength(line: List<Point>): Double {
    var s = 0.0
    for (i in 1 until line.size) s += (line[i] - line[i - 1]).length()
    return s
}

/**
 * The point at distance [d] along [line] (clamped to its ends).
 */
public fun pointAlong(line: List<Point>, d: Double): Point {
    require(line.isNotEmpty()) { "empty polyline" }
    if (d <= 0 || line.size == 1) return line.first()
    var rest = d
    for (i in 1 until line.size) {
        val seg = line[i] - line[i - 1]
        val len = seg.length()
        if (rest <= len && len > 0) return line[i - 1] + seg * (rest / len)
        rest -= len
    }
    return line.last()
}
