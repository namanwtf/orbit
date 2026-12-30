package org.orbitmaps.guidance.junction

import org.orbitmaps.guidance.LngLat
import org.orbitmaps.guidance.LocalProjection
import org.orbitmaps.guidance.Point
import org.orbitmaps.guidance.TurnDirection
import org.orbitmaps.guidance.bearingOf
import org.orbitmaps.guidance.normDeg
import org.orbitmaps.guidance.pointAlong
import org.orbitmaps.guidance.polylineLength
import org.orbitmaps.guidance.toRad
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** One road at the junction that the route does not use. */
public data class JunctionEdge(
    /** Geometry starting at (or ending at) the junction; incoming edges are reversed automatically. */
    val points: List<LngLat>,
    val lanes: Int? = null,
    val isLink: Boolean = false,
    val name: String? = null,
)

/**
 * Input for one junction view.
 *
 * @property center the maneuver point (junction node or motorway gore).
 * @property routeIn route geometry leading to [center] (any length; it is clipped).
 * @property routeOut route geometry after [center].
 * @property others the junction's other edges as polylines.
 */
public data class JunctionInput(
    val center: LngLat,
    val routeIn: List<LngLat>,
    val routeOut: List<LngLat>,
    val others: List<JunctionEdge> = emptyList(),
    val routeInLanes: Int? = null,
    val routeOutLanes: Int? = null,
    val routeOutIsLink: Boolean = false,
    val routeOutName: String? = null,
)

public data class SchematicOptions(
    /** Radius around the junction that the view shows, in metres. */
    val radiusMeters: Double = 150.0,
    /**
     * Spread branches that leave at nearly the same angle (motorway exits often
     * diverge by 5-10°) to at least this separation, like a junction-enlargement
     * view exaggerates the split. 0 keeps true angles.
     */
    val minSeparationDeg: Double = 28.0,
    /** Douglas-Peucker tolerance in normalized units (the box is 1×1). */
    val simplifyTolerance: Double = 0.004,
    /** Vertical position of the junction in the box (0 top, 1 bottom). */
    val centerY: Double = 0.58,
    val margin: Double = 0.03,
)

public enum class PathRole {
    /** The route before the junction (drawn highlighted, from the bottom edge). */
    APPROACH,

    /** The route after the junction (highlighted, with an arrow head). */
    ROUTE_EXIT,

    /** Any other road at the junction (drawn neutral). */
    BRANCH,
}

/**
 * A path in the schematic. Points are in the unit box: x right, y down
 * (screen convention), heading-up so the approach enters from the bottom.
 *
 * @property width suggested stroke width in box units, from the lane count.
 * @property turn for exits and branches, their direction relative to the approach.
 */
public data class SchematicPath(
    val role: PathRole,
    val points: List<Point>,
    val width: Double,
    val turn: TurnDirection?,
    val isLink: Boolean = false,
    val name: String? = null,
)

/**
 * A simplified junction-enlargement view: normalized vector paths that any UI
 * (Compose Canvas, SwiftUI Path, SVG) can draw at any size.
 */
public data class JunctionSchematic(
    val paths: List<SchematicPath>,
    /** Junction position in the box. */
    val center: Point,
    /** Compass heading of the approach in degrees; the view is rotated by its negative. */
    val headingDeg: Double,
    val radiusMeters: Double,
) {
    public val approach: SchematicPath get() = paths.first { it.role == PathRole.APPROACH }
    public val exit: SchematicPath get() = paths.first { it.role == PathRole.ROUTE_EXIT }
    public val branches: List<SchematicPath> get() = paths.filter { it.role == PathRole.BRANCH }

    /** The highlighted route through the junction, bottom edge to exit. */
    public val routePath: List<Point> get() = approach.points + exit.points.drop(1)

    /** Direction of the route exit relative to the approach. */
    public val exitTurn: TurnDirection get() = exit.turn ?: TurnDirection.STRAIGHT
}

public object JunctionSchematics {
    public fun build(input: JunctionInput, options: SchematicOptions = SchematicOptions()): JunctionSchematic? {
        require(options.radiusMeters > 0)
        val proj = LocalProjection(input.center)
        val r = options.radiusMeters
        val half = 0.5 - options.margin
        val scale = half / r
        // The approach only has the room below the junction.
        val approachRadius = ((1 - options.centerY - options.margin) / scale).coerceAtMost(r)

        val inPts = input.routeIn.map(proj::toLocal)
        if (inPts.size < 2) return null
        // Approach: walk back from the junction, then reverse to point towards it.
        val approach = clipFromCenter(towardsCenterFirst(inPts.reversed()), approachRadius).reversed()
        if (approach.size < 2 || polylineLength(approach) < 1.0) return null
        val headingVec = Point(0.0, 0.0) - pointAlong(approach.reversed(), minOf(30.0, polylineLength(approach)))
        val heading = bearingOf(headingVec)

        val outPts = input.routeOut.map(proj::toLocal)
        if (outPts.size < 2) return null
        val exitLocal = clipFromCenter(towardsCenterFirst(outPts), r)
        if (exitLocal.size < 2) return null

        data class Raw(val role: PathRole, val pts: List<Point>, val lanes: Int?, val link: Boolean, val name: String?)
        val raws = mutableListOf(
            Raw(PathRole.ROUTE_EXIT, exitLocal, input.routeOutLanes, input.routeOutIsLink, input.routeOutName),
        )
        for (e in input.others) {
            val p = e.points.map(proj::toLocal)
            if (p.size < 2) continue
            val oriented = if (p.first().length() <= p.last().length()) p else p.reversed()
            if (oriented.first().length() > 25.0) continue // does not touch the junction
            val c = clipFromCenter(towardsCenterFirst(oriented), r)
            if (c.size >= 2 && polylineLength(c) > 5.0) raws += Raw(PathRole.BRANCH, c, e.lanes, e.isLink, e.name)
        }

        // Heading-up: rotate counter-clockwise by the heading so the approach points up (+y).
        val rot = heading.toRad()
        fun rotate(p: Point, a: Double) = Point(p.x * cos(a) - p.y * sin(a), p.x * sin(a) + p.y * cos(a))
        val approachR = approach.map { rotate(it, rot) }
        val rotated = raws.map { it.copy(pts = it.pts.map { p -> rotate(p, rot) }) }

        // Departure angle of each outgoing path, relative to straight ahead (0, + = right).
        fun departure(pts: List<Point>): Double = normDeg(bearingOf(pointAlong(pts, minOf(25.0, polylineLength(pts)))))
        var angles = rotated.map { departure(it.pts) }.toMutableList()

        // Drop branches that duplicate the approach or the route exit.
        val keep = rotated.indices.filter { i ->
            if (rotated[i].role != PathRole.BRANCH) return@filter true
            abs(normDeg(angles[i] - 180.0)) > 8.0 && abs(normDeg(angles[i] - angles[0])) > 4.0
        }
        val paths0 = keep.map { rotated[it] }
        angles = keep.map { angles[it] }.toMutableList()
        val trueAngles = angles.toList()
        val spread = if (options.minSeparationDeg > 0) spreadAngles(angles, options.minSeparationDeg) else angles

        fun toBox(p: Point) = Point(0.5 + p.x * scale, options.centerY - p.y * scale)
        fun width(lanes: Int?, link: Boolean): Double {
            val base = if (link) 0.032 else 0.04
            val l = (lanes ?: if (link) 1 else 2).coerceIn(1, 6)
            return (base + 0.011 * (l - 1)).coerceAtMost(0.095)
        }

        val out = mutableListOf<SchematicPath>()
        out += SchematicPath(
            PathRole.APPROACH,
            simplify(approachR.map(::toBox), options.simplifyTolerance),
            width(input.routeInLanes, false), null,
        )
        paths0.forEachIndexed { i, raw ->
            val delta = (spread[i] - angles[i]).toRad()
            // Positive compass delta = clockwise = negative math rotation.
            val pts = raw.pts.map { rotate(it, -delta) }.map(::toBox)
            out += SchematicPath(
                raw.role, simplify(pts, options.simplifyTolerance), width(raw.lanes, raw.link),
                TurnDirection.fromAngle(trueAngles[i]), raw.link, raw.name,
            )
        }
        // Branches first so the route draws on top.
        val ordered = out.filter { it.role == PathRole.BRANCH } + out.filter { it.role != PathRole.BRANCH }
        return JunctionSchematic(ordered, Point(0.5, options.centerY), heading, r)
    }

    /** Makes sure a polyline starts exactly at the junction (origin). */
    private fun towardsCenterFirst(pts: List<Point>): List<Point> {
        val origin = Point(0.0, 0.0)
        // Start from the vertex nearest the junction; prepend the origin if it is not on the line.
        var best = 0
        for (i in pts.indices) if (pts[i].length() < pts[best].length()) best = i
        val tail = pts.subList(best, pts.size)
        return if (tail.first().length() < 0.5) listOf(origin) + tail.drop(1) else listOf(origin) + tail
    }

    /** Keeps the part of a polyline (starting at the origin) inside the radius, cutting at the circle. */
    private fun clipFromCenter(pts: List<Point>, radius: Double): List<Point> {
        val out = mutableListOf(pts.first())
        for (i in 1 until pts.size) {
            val a = pts[i - 1]
            val b = pts[i]
            if (b.length() <= radius) {
                out += b
                continue
            }
            // Segment leaves the circle: solve |a + t(b-a)| = radius for t in [0,1].
            val d = b - a
            val qa = d.x * d.x + d.y * d.y
            val qb = 2 * (a.x * d.x + a.y * d.y)
            val qc = a.x * a.x + a.y * a.y - radius * radius
            val disc = qb * qb - 4 * qa * qc
            if (qa > 0 && disc >= 0) {
                val t = ((-qb + sqrt(disc)) / (2 * qa)).coerceIn(0.0, 1.0)
                out += a + d * t
            }
            break
        }
        return out
    }

    /**
     * Pushes angles apart until neighbours are at least [minSep] degrees apart
     * and clear of the approach (180°), preserving their order. The path
     * closest to straight ahead (within 20°) is the anchor and does not move,
     * so the main road stays straight and the diverging road bends away from it.
     */
    internal fun spreadAngles(angles: List<Double>, minSep: Double): List<Double> {
        if (angles.isEmpty()) return angles
        val order = angles.indices.sortedBy { angles[it] }
        val a = order.map { angles[it] }.toDoubleArray()
        val lo = -180.0 + minSep
        val hi = 180.0 - minSep
        val sep = minOf(minSep, (hi - lo) / maxOf(1, a.size - 1))
        val anchor = a.indices.minBy { abs(a[it]) }.takeIf { abs(a[it]) <= 20.0 } ?: -1
        for (iteration in 0 until 200) {
            var moved = false
            for (i in 0 until a.size - 1) {
                val gap = a[i + 1] - a[i]
                if (gap < sep - 1e-6) {
                    val push = sep - gap
                    when (anchor) {
                        i -> a[i + 1] += push
                        i + 1 -> a[i] -= push
                        else -> {
                            a[i] -= push / 2
                            a[i + 1] += push / 2
                        }
                    }
                    moved = true
                }
            }
            for (i in a.indices) {
                if (i == anchor) continue
                if (a[i] < lo) { a[i] = lo; moved = true }
                if (a[i] > hi) { a[i] = hi; moved = true }
            }
            if (!moved) break
        }
        val result = DoubleArray(angles.size)
        order.forEachIndexed { k, idx -> result[idx] = a[k] }
        return result.toList()
    }

    /** Douglas-Peucker. */
    internal fun simplify(pts: List<Point>, tol: Double): List<Point> {
        if (pts.size <= 2 || tol <= 0) return pts
        val keep = BooleanArray(pts.size)
        keep[0] = true
        keep[pts.size - 1] = true
        fun rec(s: Int, e: Int) {
            if (e <= s + 1) return
            val a = pts[s]
            val b = pts[e]
            var maxD = -1.0
            var idx = -1
            for (i in s + 1 until e) {
                val d = segDist(pts[i], a, b)
                if (d > maxD) { maxD = d; idx = i }
            }
            if (maxD > tol) {
                keep[idx] = true
                rec(s, idx)
                rec(idx, e)
            }
        }
        rec(0, pts.size - 1)
        return pts.filterIndexed { i, _ -> keep[i] }
    }

    private fun segDist(p: Point, a: Point, b: Point): Double {
        val ab = b - a
        val len2 = ab.x * ab.x + ab.y * ab.y
        if (len2 == 0.0) return (p - a).length()
        val t = (((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / len2).coerceIn(0.0, 1.0)
        return (p - (a + ab * t)).length()
    }
}
