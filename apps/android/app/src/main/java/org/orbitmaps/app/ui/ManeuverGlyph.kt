package org.orbitmaps.app.ui

import org.orbitmaps.app.nav.Maneuver
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/** One step of a glyph path on the 48-unit grid. */
sealed interface PathOp {
    data class Move(val x: Float, val y: Float) : PathOp
    data class Line(val x: Float, val y: Float) : PathOp

    /**
     * A circular arc, as `Path.arcTo(oval, start, sweep, false)`: joined to the current point by a
     * line. Angles in canvas degrees (0 = +x, clockwise, y down).
     */
    data class Arc(val cx: Float, val cy: Float, val r: Float, val start: Float, val sweep: Float) : PathOp
}

/** One stroke or fill of a maneuver glyph. [alpha] (0..255), when set, replaces the colour's alpha. */
sealed interface GlyphPart {
    data class Stroke(val ops: List<PathOp>, val width: Float, val alpha: Int? = null, val roundCap: Boolean = true) : GlyphPart
    /** A closed polygon. */
    data class Fill(val ops: List<PathOp>) : GlyphPart
    data class Dot(val cx: Float, val cy: Float, val r: Float) : GlyphPart
    data class Ring(val cx: Float, val cy: Float, val r: Float, val width: Float, val alpha: Int? = null) : GlyphPart
}

/** Ink extent of a glyph on the 48-unit grid, stroke widths included. */
data class GlyphBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val centerX: Float get() = (left + right) / 2
    val centerY: Float get() = (top + bottom) / 2
}

/**
 * The geometry of every maneuver glyph as plain data on a 48×48 grid, ported from
 * apps/web/src/ui/ManeuverIcon.tsx. [ManeuverPainter] draws it; kept free of Android so
 * the glyphs' extents are unit-tested: every glyph stays [PADDING] units inside the grid.
 */
object ManeuverGlyph {
    const val GRID = 48f
    /** Clear grid units every glyph keeps from each edge (junction cross excepted). */
    const val PADDING = 2f
    const val STROKE = 4.5f

    fun angleFor(modifier: String?): Double = when (modifier) {
        "sharp left" -> -135.0
        "left" -> -90.0
        "slight left" -> -40.0
        "slight right" -> 40.0
        "right" -> 90.0
        "sharp right" -> 135.0
        else -> 0.0
    }

    fun isRoundabout(type: String): Boolean = type.contains("rotary") || type.contains("roundabout")

    /** The parts of [m]'s glyph, back to front. [junction] adds the faint crossroads behind turns. */
    fun parts(m: Maneuver, junction: Boolean = false): List<GlyphPart> {
        val out = ArrayList<GlyphPart>()
        val type = m.type
        val roundabout = isRoundabout(type)
        if (junction && type != "arrive" && type != "depart" && !roundabout) {
            out += GlyphPart.Stroke(listOf(PathOp.Move(24f, 47f), PathOp.Line(24f, 1f)), 10f, alpha = 41, roundCap = false)
            out += GlyphPart.Stroke(listOf(PathOp.Move(1f, 24f), PathOp.Line(47f, 24f)), 10f, alpha = 41, roundCap = false)
        }
        when {
            type == "arrive" -> {
                out += GlyphPart.Stroke(listOf(PathOp.Move(14f, 42f), PathOp.Line(14f, 8f)), STROKE)
                out += GlyphPart.Fill(
                    listOf(
                        PathOp.Move(15f, 9f), PathOp.Line(36f, 9f), PathOp.Line(31f, 16f),
                        PathOp.Line(36f, 23f), PathOp.Line(15f, 23f),
                    ),
                )
            }
            type == "depart" -> {
                out += GlyphPart.Dot(24f, 38f, 5f)
                out += GlyphPart.Stroke(
                    listOf(
                        PathOp.Move(24f, 32f), PathOp.Line(24f, 10f),
                        PathOp.Move(16f, 18f), PathOp.Line(24f, 10f), PathOp.Line(32f, 18f),
                    ),
                    STROKE,
                )
            }
            roundabout -> roundabout(m, out)
            m.modifier == "uturn" -> out += uturn(!m.leftHandTraffic)
            else -> {
                var angle = angleFor(m.modifier)
                if (type == "fork" || type == "off ramp" || type == "on ramp" || type == "merge") {
                    angle = sign(angle) * min(abs(angle), 40.0)
                }
                if (type == "fork") {
                    out += GlyphPart.Stroke(listOf(PathOp.Move(24f, 24f), PathOp.Line(24f, 8f)), STROKE, alpha = 89)
                }
                bentArrow(angle, out)
            }
        }
        return out
    }

    private fun bentArrow(angle: Double, out: MutableList<GlyphPart>) {
        val rad = angle * PI / 180
        val len = 14.0
        val ex = (24 + sin(rad) * len).toFloat()
        val ey = (24 - cos(rad) * len).toFloat()
        out += GlyphPart.Stroke(listOf(PathOp.Move(24f, 42f), PathOp.Line(24f, 24f), PathOp.Line(ex, ey)), STROKE)
        val h = 7.0
        val a1 = rad + PI * 0.8
        val a2 = rad - PI * 0.8
        out += GlyphPart.Stroke(
            listOf(
                PathOp.Move((ex + sin(a1) * h).toFloat(), (ey - cos(a1) * h).toFloat()),
                PathOp.Line(ex, ey),
                PathOp.Line((ex + sin(a2) * h).toFloat(), (ey - cos(a2) * h).toFloat()),
            ),
            STROKE,
        )
    }

    /** Ring centre, radius and exit-arm length: a straight-on exit ends [PADDING] clear of the top. */
    private const val RING_Y = 23f
    private const val RING_R = 9f
    private const val EXIT_ARM = 18f

    private fun roundabout(m: Maneuver, out: MutableList<GlyphPart>) {
        // Clockwise in left-hand traffic, counter-clockwise otherwise.
        val cw = m.leftHandTraffic
        val exitAngle = angleFor(m.modifier).takeIf { it != 0.0 || m.modifier == "straight" } ?: if (cw) -90.0 else 90.0
        val r = RING_R
        val bottom = RING_Y + r
        out += GlyphPart.Ring(24f, RING_Y, r, 3f, alpha = 128)
        out += GlyphPart.Stroke(listOf(PathOp.Move(24f, 42f), PathOp.Line(24f, bottom)), STROKE)
        // Entry is the bottom of the ring (canvas 90°).
        val theta = (exitAngle - 90).toFloat()
        val sweep = if (cw) positiveMod(theta - 90f) else -positiveMod(90f - theta)
        val rad = exitAngle * PI / 180
        out += GlyphPart.Stroke(
            listOf(
                PathOp.Move(24f, bottom),
                PathOp.Arc(24f, RING_Y, r, 90f, sweep),
                PathOp.Line((24 + sin(rad) * EXIT_ARM).toFloat(), (RING_Y - cos(rad) * EXIT_ARM).toFloat()),
            ),
            STROKE,
        )
    }

    private fun positiveMod(x: Float): Float {
        val v = ((x % 360f) + 360f) % 360f
        return if (v == 0f) 360f else v
    }

    /** U-turn towards the centre of the road: to the left in right-hand traffic. */
    private fun uturn(toLeft: Boolean): GlyphPart = GlyphPart.Stroke(
        if (toLeft) {
            listOf(
                PathOp.Move(30f, 42f), PathOp.Line(30f, 20f), PathOp.Arc(22f, 20f, 8f, 0f, -180f), PathOp.Line(14f, 30f),
                PathOp.Move(8f, 24f), PathOp.Line(14f, 31f), PathOp.Line(20f, 24f),
            )
        } else {
            listOf(
                PathOp.Move(18f, 42f), PathOp.Line(18f, 20f), PathOp.Arc(26f, 20f, 8f, 180f, 180f), PathOp.Line(34f, 30f),
                PathOp.Move(28f, 24f), PathOp.Line(34f, 31f), PathOp.Line(40f, 24f),
            )
        },
        STROKE,
    )

    /** Maneuver used to draw one lane marking ("left", "slight right", "merge_to_left", …). */
    fun laneManeuver(indication: String, leftHandTraffic: Boolean): Maneuver {
        val ind = indication.replace('_', ' ')
        return when {
            ind == "uturn" || ind == "reverse" -> Maneuver("turn", "uturn", leftHandTraffic)
            ind == "none" || ind.isEmpty() || ind == "straight" || ind == "through" -> Maneuver("continue", "straight")
            ind.startsWith("merge to") -> Maneuver("merge", if (ind.endsWith("left")) "slight left" else "slight right")
            else -> Maneuver("turn", ind)
        }
    }

    /** The points a path passes through: its vertices and each arc's ends and outermost points. */
    fun points(ops: List<PathOp>): List<Pair<Float, Float>> {
        val pts = ArrayList<Pair<Float, Float>>()
        for (op in ops) when (op) {
            is PathOp.Move -> pts += op.x to op.y
            is PathOp.Line -> pts += op.x to op.y
            is PathOp.Arc -> {
                val a0 = min(op.start, op.start + op.sweep)
                val a1 = max(op.start, op.start + op.sweep)
                fun at(deg: Float) = (op.cx + op.r * cos(deg * PI / 180).toFloat()) to (op.cy + op.r * sin(deg * PI / 180).toFloat())
                pts += at(op.start)
                pts += at(op.start + op.sweep)
                var k = ceil(a0 / 90f)
                while (k * 90f <= a1) { pts += at(k * 90f); k += 1f }
            }
        }
        return pts
    }

    /** Ink extent of [parts]: strokes widened by half their width (sideways only at butt caps). */
    fun bounds(parts: List<GlyphPart>): GlyphBounds {
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        fun add(x: Float, y: Float, pad: Float) {
            l = min(l, x - pad); t = min(t, y - pad); r = max(r, x + pad); b = max(b, y + pad)
        }
        for (p in parts) when (p) {
            is GlyphPart.Stroke -> if (p.roundCap) {
                for ((x, y) in points(p.ops)) add(x, y, p.width / 2)
            } else {
                // Butt caps end flat at the end points: widen each segment across its direction only.
                val pts = points(p.ops)
                for (i in 0 until pts.size - 1) {
                    val (x0, y0) = pts[i]; val (x1, y1) = pts[i + 1]
                    val len = hypot(x1 - x0, y1 - y0).takeIf { it > 0f } ?: continue
                    val nx = -(y1 - y0) / len * p.width / 2
                    val ny = (x1 - x0) / len * p.width / 2
                    add(x0 + nx, y0 + ny, 0f); add(x0 - nx, y0 - ny, 0f)
                    add(x1 + nx, y1 + ny, 0f); add(x1 - nx, y1 - ny, 0f)
                }
            }
            is GlyphPart.Fill -> for ((x, y) in points(p.ops)) add(x, y, 0f)
            is GlyphPart.Dot -> add(p.cx, p.cy, p.r)
            is GlyphPart.Ring -> add(p.cx, p.cy, p.r + p.width / 2)
        }
        return GlyphBounds(l, t, r, b)
    }

    /**
     * Where the 48-unit glyph lands in a [sizePx] square notification tile: scaled so the grid takes
     * [fraction] of the tile, and moved so the glyph's ink is centred. Returns (scale, dx, dy): a
     * grid point (x, y) is drawn at (dx + x × scale, dy + y × scale), pixel-snapped.
     */
    fun tilePlacement(bounds: GlyphBounds, sizePx: Int, fraction: Float): Triple<Float, Float, Float> {
        val scale = sizePx * fraction / GRID
        val dx = floor(sizePx / 2f - bounds.centerX * scale + 0.5f)
        val dy = floor(sizePx / 2f - bounds.centerY * scale + 0.5f)
        return Triple(scale, dx, dy)
    }
}
