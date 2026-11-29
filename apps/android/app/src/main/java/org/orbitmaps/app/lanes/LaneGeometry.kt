package org.orbitmaps.app.lanes

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.guidance.signs.GuideSignStyle
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/** How one lane's surface is drawn. */
enum class LaneFill(val id: String) {
    /** Preferred lane for the maneuver (Valhalla `active`): the route colour. */
    RECOMMENDED("rec"),

    /** Also leads where the route goes: the route colour, lighter. */
    VALID("valid"),

    /** Does not lead where the route goes: the road colour. */
    OTHER("other"),

    /** The data says this vehicle may not use it: tinted red, with a ✕. */
    CLOSED("closed"),

    /** Lane count only ([LaneMode.COUNT]): plain road, drawn under the route line. */
    PLAIN("plain"),
}

data class LanePolygon(val lane: Int, val ring: List<LngLat>, val fill: LaneFill)

/** A painted line: a lane divider (dashes) or the carriageway's edge (solid). */
data class MarkLine(val points: List<LngLat>, val edge: Boolean)

/**
 * One arrow on the road surface: [sprite] at [position], turned to the
 * road's [bearing] (degrees from north), [length] metres long.
 */
data class ArrowMark(val lane: Int, val position: LngLat, val bearing: Double, val arrow: LaneArrow, val highlighted: Boolean, val length: Double)

/** A red ✕ on a lane the vehicle may not use. */
data class CrossMark(val lane: Int, val position: LngLat, val bearing: Double, val size: Double)

/**
 * A signboard standing at the junction, facing the viewer.
 * [side] -1 puts it left of [position], 1 right, 0 centred on it.
 */
data class SignMark(val position: LngLat, val text: SignText, val emphasised: Boolean, val side: Int)

/** Everything the lane view draws for one maneuver. */
class LaneShapes(
    val maneuver: ManeuverLanes,
    val lanes: List<LanePolygon>,
    val lines: List<MarkLine>,
    val arrows: List<ArrowMark>,
    val crosses: List<CrossMark>,
    val signs: List<SignMark>,
    /** [LaneMode.COUNT]: the ribbon goes under the route line, which stays on top. */
    val under: Boolean,
) {
    val isEmpty: Boolean get() = lanes.isEmpty() && signs.isEmpty()
}

/** What to draw and how ([LaneGeometry.build]). */
data class LaneDrawing(
    /** Lane surfaces, markings and arrows (off in battery saver: only the sign is drawn). */
    val ribbon: Boolean = true,
    val country: String? = null,
    /** Glyph ranges beyond the bundled ones can be fetched ([GlyphSupport]). */
    val onlineGlyphs: Boolean = false,
)

/**
 * The lane ribbon's geometry for one maneuver, in metres around it (a local
 * flat projection, exact to well under a centimetre over a few hundred
 * metres): one polygon per lane, [RouteLanes.LANE_WIDTH_M] wide, along the
 * route line from [ManeuverLanes.start] to the maneuver point; dashed
 * dividers and solid edges; arrows on the lanes before the junction; and the
 * signboard at the gore. Lanes are counted from the left as the driver sees
 * them. On a one-way carriageway (or unknown) the route line is its middle;
 * on a two-way road the lanes lie on the driving side of the line (right in
 * right-hand traffic, left in left-hand traffic).
 *
 * Pure: computed when the maneuver changes, never per frame.
 */
object LaneGeometry {
    /** Dash and gap of lane dividers, metres (motorway / other: NL and most of Europe paint 3 + 9 and 3 + 3). */
    const val DASH_M = 3.0
    const val GAP_FAST_M = 9.0
    const val GAP_URBAN_M = 4.0

    /** Arrow rows before the junction, metres: motorway exits and forks / other junctions. */
    val ROWS_FAST_M = listOf(60.0, 150.0)
    val ROWS_URBAN_M = listOf(25.0, 60.0)

    /** Arrow length on the road, metres (motorway markings are longer). */
    const val ARROW_FAST_M = 7.5
    const val ARROW_URBAN_M = 5.0

    /** No arrow closer than this to either end of the ribbon. */
    const val ARROW_MARGIN_M = 8.0

    fun build(m: ManeuverLanes, line: List<LngLat>, cum: DoubleArray, drawing: LaneDrawing = LaneDrawing()): LaneShapes {
        val signs = signs(m, line, cum, drawing)
        if (!drawing.ribbon || m.count < 2 || m.length < RouteLanes.MIN_M) {
            return LaneShapes(m, emptyList(), emptyList(), emptyList(), emptyList(), signs, under = m.mode == LaneMode.COUNT)
        }
        val origin = pointAt(line, cum, m.along)
        val proj = Local(origin)
        val centre = proj.slice(line, cum, m.start, m.along)
        if (centre.size < 2) return LaneShapes(m, emptyList(), emptyList(), emptyList(), emptyList(), signs, m.mode == LaneMode.COUNT)
        val w = RouteLanes.LANE_WIDTH_M
        val n = m.count
        val base = baseOffset(n, m.oneWay, m.leftHandTraffic)

        val polygons = (0 until n).map { i ->
            val left = proj.offset(centre, base + i * w)
            val right = proj.offset(centre, base + (i + 1) * w)
            LanePolygon(i, (left + right.asReversed() + left.first()).map(proj::toLngLat), fillOf(m, i))
        }
        val lines = ArrayList<MarkLine>()
        lines.add(MarkLine(proj.offset(centre, base).map(proj::toLngLat), edge = true))
        lines.add(MarkLine(proj.offset(centre, base + n * w).map(proj::toLngLat), edge = true))
        val gap = if (m.fast) GAP_FAST_M else GAP_URBAN_M
        for (k in 1 until n) {
            for ((a, b) in dashes(m.length, DASH_M, gap)) {
                val piece = proj.slice(line, cum, m.along - b, m.along - a)
                if (piece.size >= 2) lines.add(MarkLine(proj.offset(piece, base + k * w).map(proj::toLngLat), edge = false))
            }
        }

        val arrows = ArrayList<ArrowMark>()
        val crosses = ArrayList<CrossMark>()
        val length = if (m.fast) ARROW_FAST_M else ARROW_URBAN_M
        for (d in arrowRows(m)) {
            val (p, bearing) = proj.at(line, cum, m.along - d)
            for ((i, lane) in m.lanes.withIndex()) {
                val c = proj.toLngLat(proj.shift(p, bearing, base + (i + 0.5) * w))
                if (lane.closed) {
                    crosses.add(CrossMark(i, c, bearing, w * 0.6))
                    continue
                }
                val marks = lane.indications.mapNotNull { ind -> LaneArrow.of(ind, m.leftHandTraffic)?.let { ind to it } }.distinctBy { it.second }
                // Highlighted: the arrow of the route's direction on a lane that leads there.
                val wanted = lane.validIndication?.let { LaneArrow.of(it, m.leftHandTraffic) }
                for ((_, arrow) in marks.sortedBy { (_, a) -> if (a == wanted) 1 else 0 }) {
                    val hl = lane.valid && (arrow == wanted || (wanted == null && marks.size == 1))
                    arrows.add(ArrowMark(i, c, bearing, arrow, hl, length))
                }
            }
        }
        return LaneShapes(m, polygons, lines, arrows, crosses, signs, under = m.mode == LaneMode.COUNT)
    }

    /**
     * Lateral offset (metres, + to the right of the direction of travel) of
     * the leftmost lane's left edge: centred on a one-way carriageway (and
     * when unknown), on the driving side of the line on a two-way road.
     */
    fun baseOffset(n: Int, oneWay: Boolean?, leftHandTraffic: Boolean): Double {
        val w = RouteLanes.LANE_WIDTH_M
        return when {
            oneWay != false -> -n * w / 2
            leftHandTraffic -> -n * w
            else -> 0.0
        }
    }

    /** Lateral offset of lane [i]'s middle (metres, + right). */
    fun laneCentre(m: ManeuverLanes, i: Int): Double = baseOffset(m.count, m.oneWay, m.leftHandTraffic) + (i + 0.5) * RouteLanes.LANE_WIDTH_M

    fun fillOf(m: ManeuverLanes, i: Int): LaneFill {
        if (m.mode == LaneMode.COUNT) return LaneFill.PLAIN
        val lane = m.lanes.getOrNull(i) ?: return LaneFill.OTHER
        return when {
            lane.closed -> LaneFill.CLOSED
            lane.active -> LaneFill.RECOMMENDED
            lane.valid -> LaneFill.VALID
            else -> LaneFill.OTHER
        }
    }

    /**
     * Distances before the maneuver where a row of arrows is painted: only
     * with a lane list that has markings, and only where the ribbon reaches.
     * A ribbon too short for the usual rows gets one row in its middle.
     */
    fun arrowRows(m: ManeuverLanes): List<Double> {
        if (m.mode != LaneMode.LANES || m.lanes.none { l -> l.closed || l.indications.any { LaneArrow.of(it, m.leftHandTraffic) != null } }) return emptyList()
        val reach = m.length - ARROW_MARGIN_M
        val rows = (if (m.fast) ROWS_FAST_M else ROWS_URBAN_M).filter { it in ARROW_MARGIN_M..reach }
        if (rows.isNotEmpty()) return rows
        return if (reach > ARROW_MARGIN_M) listOf(m.length / 2) else emptyList()
    }

    /** Dashes as (from, to) metres before the maneuver, the pattern anchored at the maneuver. */
    fun dashes(length: Double, dash: Double, gap: Double): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>()
        var a = gap / 2
        while (a < length) {
            out.add(a to minOf(length, a + dash))
            a += dash + gap
        }
        return out
    }

    private fun signs(m: ManeuverLanes, line: List<LngLat>, cum: DoubleArray, drawing: LaneDrawing): List<SignMark> {
        val own = m.sign?.let { SignBoard.text(it, drawing.country, m.fast, drawing.onlineGlyphs) } ?: return emptyList()
        val other = m.otherSign?.let { SignBoard.text(it, drawing.country, m.fast, drawing.onlineGlyphs) }
        val proj = Local(pointAt(line, cum, m.along))
        val (gore, bearing) = proj.at(line, cum, m.along)
        fun over(lanes: List<Int>): LngLat {
            if (lanes.isEmpty() || m.count < 2) return proj.toLngLat(gore)
            val off = lanes.map { laneCentre(m, it) }.average()
            return proj.toLngLat(proj.shift(gore, bearing, off))
        }
        val rec = m.lanes.indices.filter { m.lanes[it].active }.ifEmpty { m.lanes.indices.filter { m.lanes[it].valid } }
        if (other == null) return listOf(SignMark(over(rec), own, emphasised = true, side = 0))
        // Two branches: the route's on the side it turns to, the other beside it.
        val side = if (m.turnSide != 0) m.turnSide else -1
        val rest = m.lanes.indices.filter { it !in rec }
        return listOf(
            SignMark(over(rec), own, emphasised = true, side = side),
            SignMark(over(rest), other, emphasised = false, side = -side),
        )
    }

    private fun pointAt(line: List<LngLat>, cum: DoubleArray, d: Double): LngLat = org.orbitmaps.app.geo.pointAlong(line, cum, d).first

    /** A flat projection in metres around [origin] (x east, y north). */
    class Local(private val origin: LngLat) {
        private val kx = 111_320.0 * cos(origin.lat * PI / 180)
        private val ky = 110_540.0

        fun toXY(p: LngLat): DoubleArray = doubleArrayOf((p.lon - origin.lon) * kx, (p.lat - origin.lat) * ky)
        fun toLngLat(xy: DoubleArray): LngLat = LngLat(origin.lon + xy[0] / kx, origin.lat + xy[1] / ky)

        /** The line between [from] and [to] metres along it, in local metres (near-duplicate points dropped). */
        fun slice(line: List<LngLat>, cum: DoubleArray, from: Double, to: Double): List<DoubleArray> {
            if (to <= from || line.size < 2) return emptyList()
            val out = ArrayList<DoubleArray>()
            fun add(xy: DoubleArray) {
                val last = out.lastOrNull()
                if (last == null || hypot(xy[0] - last[0], xy[1] - last[1]) > 0.3) out.add(xy)
            }
            add(toXY(pointAt(line, cum, from)))
            for (i in line.indices) if (cum[i] > from && cum[i] < to) add(toXY(line[i]))
            val end = toXY(pointAt(line, cum, to))
            if (out.size >= 2 && hypot(end[0] - out.last()[0], end[1] - out.last()[1]) <= 0.3) out[out.size - 1] = end else add(end)
            return out
        }

        /** Point [d] metres along the line and the line's bearing there (degrees from north). */
        fun at(line: List<LngLat>, cum: DoubleArray, d: Double): Pair<DoubleArray, Double> {
            val (p, _) = org.orbitmaps.app.geo.pointAlong(line, cum, d)
            // The bearing over a few metres around the point: steadier than one short segment.
            val a = toXY(pointAt(line, cum, d - 4.0))
            val b = toXY(pointAt(line, cum, d + 1.0))
            val bearing = (atan2(b[0] - a[0], b[1] - a[1]) * 180 / PI + 360) % 360
            return toXY(p) to bearing
        }

        /** [p] moved [offset] metres to the right of [bearingDeg] (left when negative). */
        fun shift(p: DoubleArray, bearingDeg: Double, offset: Double): DoubleArray {
            val h = bearingDeg * PI / 180
            // Right of heading (sin h, cos h) is (cos h, -sin h).
            return doubleArrayOf(p[0] + cos(h) * offset, p[1] - kotlin.math.sin(h) * offset)
        }

        /** [pts] offset sideways by [d] metres (+ right of the direction of travel), mitred, the mitre capped at 2×. */
        fun offset(pts: List<DoubleArray>, d: Double): List<DoubleArray> {
            if (d == 0.0) return pts.map { it.copyOf() }
            val n = pts.size
            val normals = (0 until n - 1).map { i ->
                val dx = pts[i + 1][0] - pts[i][0]
                val dy = pts[i + 1][1] - pts[i][1]
                val len = hypot(dx, dy).coerceAtLeast(1e-9)
                doubleArrayOf(dy / len, -dx / len)
            }
            return (0 until n).map { i ->
                val nv = when (i) {
                    0 -> normals[0]
                    n - 1 -> normals[n - 2]
                    else -> {
                        val a = normals[i - 1]
                        val b = normals[i]
                        val mx = a[0] + b[0]
                        val my = a[1] + b[1]
                        val ml = hypot(mx, my)
                        if (ml < 1e-6) a else {
                            val ux = mx / ml
                            val uy = my / ml
                            val cosHalf = (ux * a[0] + uy * a[1]).coerceAtLeast(0.5)
                            doubleArrayOf(ux / cosHalf, uy / cosHalf)
                        }
                    }
                }
                doubleArrayOf(pts[i][0] + nv[0] * d, pts[i][1] + nv[1] * d)
            }
        }
    }

    /** The signboard's colours as CSS for the map style. */
    fun css(argb: Long): String = String.format(java.util.Locale.ROOT, "#%06X", argb and 0xFFFFFF)

    /** Sprite name of a sign background ([GuideSignStyle.background]). */
    fun signSprite(style: GuideSignStyle): String = "orbit-sign-" + css(style.background).removePrefix("#").lowercase()
}
