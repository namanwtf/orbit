package org.orbitmaps.app.lanes

import org.junit.Assume.assumeTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.nav.RouteInfo
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draws the lane view the app computes for real fixtures as PNG previews (a
 * tilted camera like the navigation one, and a top view), for eyeballing
 * outside the phone: `ORBIT_LANE_PREVIEW_DIR=/some/dir ./gradlew
 * testDebugUnitTest --tests '*LanePreviewTest*'`. Skipped without the
 * variable. The geometry is the app's own (LaneGeometry); the renderer here
 * only stands in for MapLibre (flat fills, a pinhole camera, the sign as a
 * screen-facing panel), so colours and sizes are close, not identical.
 */
class LanePreviewTest {
    private val out = System.getenv("ORBIT_LANE_PREVIEW_DIR")?.takeIf { it.isNotBlank() }?.let(::File)

    @Test
    fun renderPreviews() {
        assumeTrue("ORBIT_LANE_PREVIEW_DIR not set", out != null)
        out!!.mkdirs()
        val ams = LaneFixtures.amsterdam()
        val amsView = LaneView(ams.second, ams.third)
        render("amsterdam-a10-exit14", ams.second, amsView.maneuvers[1]!!, LaneDrawing(country = "NL"))
        render("amsterdam-a4-fork", ams.second, amsView.maneuvers[3]!!, LaneDrawing(country = "NL"))
        render("amsterdam-a9-two-branches", ams.second, amsView.maneuvers[5]!!, LaneDrawing(country = "NL"))
        render("amsterdam-turn-left-urban", ams.second, amsView.maneuvers[0]!!, LaneDrawing(country = "NL"))
        // A made-up `lane_closed` row (bus lane on the exit's outer lane) through the real data path (LaneClosures).
        val exit = amsView.maneuvers[1]!!
        val busRow = LaneClosuresTest.row("----b", LaneClosuresTest.approach(ams.second.line, ams.second.cum, exit.along))
        val closures = LaneClosures.build(ams.first, ams.second.line, ams.second.cum, org.orbitmaps.app.features.RoadFeatures(listOf(busRow), setOf("lane_closed")))
        render("amsterdam-a10-exit14-bus-lane", ams.second, LaneView(ams.second, ams.third, closures = closures).maneuvers[1]!!, LaneDrawing(country = "NL"))
        val mo = LaneFixtures.macau()
        val moView = LaneView(mo.second, mo.third)
        render("macau-left-hand-turn", mo.second, moView.maneuvers[0]!!, LaneDrawing(country = "MO"))
        render("macau-bridge-sign-chinese", mo.second, moView.maneuvers[5]!!, LaneDrawing(country = "MO"))
        // Synthetic: a Chinese expressway exit (the data shape Valhalla gives for OSM destination tags) and
        // a Delhi NCR two-way road (left-hand traffic) with a U-turn lane and a bus-only lane.
        val (g, gm) = synthetic(LngLat(114.0579, 22.5431), 5, rightExit = true)
        render(
            "synthetic-cn-expressway-exit", g,
            gm.copy(sign = SignPost.parse("G4, G1508: 深圳, 广州", "12"), lanes = gm.lanes),
            LaneDrawing(country = "CN"),
        )
        val (d, dm) = synthetic(LngLat(77.2167, 28.6315), 3, rightExit = false)
        // Left-hand traffic: the kerb (a bus-only lane) on the left, the U-turn lane by the centre line on the right.
        val delhiLanes = listOf(
            RouteLane(listOf("straight", "left"), valid = false, active = false, validIndication = null, closed = true),
            RouteLane(listOf("straight"), valid = false, active = false, validIndication = null),
            RouteLane(listOf("uturn"), valid = true, active = true, validIndication = "uturn"),
        )
        render(
            "synthetic-delhi-uturn-bus-lane", d,
            dm.copy(lanes = delhiLanes, oneWay = false, leftHandTraffic = true, fast = false, start = dm.along - 120, turnSide = 1, sign = null),
            LaneDrawing(country = "IN"),
        )
    }

    /** A straight approach north for 600 m, then a branch: 5 lanes, the right two exit. */
    private fun synthetic(at: LngLat, n: Int, rightExit: Boolean): Pair<RouteInfo, ManeuverLanes> {
        val dLat = 1 / 110_540.0
        val dLon = 1 / (111_320.0 * cos(at.lat * PI / 180))
        val side = if (rightExit) 1 else -1
        val line = (0..60).map { LngLat(at.lon, at.lat - (600 - it * 10) * dLat) } +
            (1..20).map { LngLat(at.lon + side * it * it * 0.4 * dLon, at.lat + it * 10 * dLat) }
        val route = uniffi.ferrostar.Route(
            line.map { uniffi.ferrostar.GeographicCoordinate(it.lat, it.lon) },
            uniffi.ferrostar.BoundingBox(uniffi.ferrostar.GeographicCoordinate(at.lat - 0.01, at.lon - 0.01), uniffi.ferrostar.GeographicCoordinate(at.lat + 0.01, at.lon + 0.01)),
            800.0, emptyList(), emptyList(),
        )
        val info = RouteInfo(route, 0)
        val cum = cumulative(line)
        val lanes = (0 until n).map { i ->
            val exit = i >= n - 2
            RouteLane(listOf(if (exit) "slight right" else "straight"), valid = exit, active = exit, validIndication = if (exit) "slight right" else null)
        }
        val m = ManeuverLanes(0, cum[60], cum[60] - 300, LaneMode.LANES, lanes, n, true, true, false, 1, null)
        return info to m
    }

    // ---- A small renderer --------------------------------------------------------

    private class Camera(val x0: Double, val y0: Double, heading: Double, val height: Double, val w: Int, val h: Int) {
        private val hx = sin(heading * PI / 180)
        private val hy = cos(heading * PI / 180)
        private val down = 30.0 * PI / 180 // MapLibre pitch 60°
        private val f = w * 0.95

        /** Camera space: right, up, depth. */
        fun cam(x: Double, y: Double): DoubleArray {
            val dx = x - x0
            val dy = y - y0
            val fwd = dx * hx + dy * hy
            val right = dx * hy - dy * hx
            val vz = -height
            val depth = fwd * cos(down) - vz * sin(down)
            val up = fwd * sin(down) + vz * cos(down)
            return doubleArrayOf(right, up, depth)
        }

        fun screen(c: DoubleArray): DoubleArray = doubleArrayOf(w / 2 + f * c[0] / c[2], h * 0.42 - f * c[1] / c[2])
    }

    private fun clip(poly: List<DoubleArray>, near: Double, closed: Boolean): List<List<DoubleArray>> {
        if (closed) {
            val out = ArrayList<DoubleArray>()
            for (i in poly.indices) {
                val a = poly[i]
                val b = poly[(i + 1) % poly.size]
                val ain = a[2] >= near
                val bin = b[2] >= near
                if (ain) out.add(a)
                if (ain != bin) {
                    val t = (near - a[2]) / (b[2] - a[2])
                    out.add(doubleArrayOf(a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1]), near))
                }
            }
            return if (out.size >= 3) listOf(out) else emptyList()
        }
        val pieces = ArrayList<List<DoubleArray>>()
        var cur = ArrayList<DoubleArray>()
        for (i in poly.indices) {
            val a = poly[i]
            if (a[2] >= near) cur.add(a)
            if (i + 1 < poly.size) {
                val b = poly[i + 1]
                if ((a[2] >= near) != (b[2] >= near)) {
                    val t = (near - a[2]) / (b[2] - a[2])
                    cur.add(doubleArrayOf(a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1]), near))
                    if (b[2] < near) {
                        pieces.add(cur)
                        cur = ArrayList()
                    }
                }
            }
        }
        if (cur.size >= 2) pieces.add(cur)
        return pieces.filter { it.size >= 2 }
    }

    private fun render(name: String, info: RouteInfo, m: ManeuverLanes, drawing: LaneDrawing) {
        val shapes = LaneGeometry.build(m, info.line, info.cum, drawing)
        val local = LaneGeometry.Local(org.orbitmaps.app.geo.pointAlong(info.line, info.cum, m.along).first)
        val (camAt, heading) = local.at(info.line, info.cum, m.along - if (m.fast) 150.0 else 75.0)
        tilted(name, info, shapes, local, camAt, heading, if (m.fast) 55.0 else 28.0)
        top(name, info, shapes, local, m)
    }

    private fun Graphics2D.setup() {
        setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
    }

    private val routeBlue = Color(0x3b, 0x82, 0xf6)

    private fun fill(f: LaneFill): Color = when (f) {
        LaneFill.RECOMMENDED -> Color(0x3b, 0x82, 0xf6, 235)
        LaneFill.VALID -> Color(0x3b, 0x82, 0xf6, 128)
        LaneFill.CLOSED -> Color(0xef, 0x44, 0x44, 115)
        LaneFill.PLAIN -> Color(0x35, 0x3c, 0x4a, 204)
        LaneFill.OTHER -> Color(0x35, 0x3c, 0x4a, 242)
    }

    /** Arrow sprite outline (stroke as a polygon-ish path plus its head) on the ground, in local metres. */
    private fun arrowGround(a: ArrowMark, local: LaneGeometry.Local): Pair<List<DoubleArray>, List<DoubleArray>> {
        val c = local.toXY(a.position)
        val l = a.length
        val wM = l / LaneArrow.H * LaneArrow.W
        val h = a.bearing * PI / 180
        fun g(u: Double, v: Double): DoubleArray {
            val fwd = (LaneArrow.H / 2 - v) / LaneArrow.H * l
            val right = (u - LaneArrow.W / 2) / LaneArrow.W * wM
            return doubleArrayOf(c[0] + sin(h) * fwd + cos(h) * right, c[1] + cos(h) * fwd - sin(h) * right)
        }
        val s = a.arrow.shape
        return s.stroke.map { (u, v) -> g(u, v) } to s.head.map { (u, v) -> g(u, v) }
    }

    private fun tilted(name: String, info: RouteInfo, shapes: LaneShapes, local: LaneGeometry.Local, camAt: DoubleArray, heading: Double, height: Double) {
        val w = 1080
        val h = 1280
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setup()
        g.color = Color(0x0b, 0x10, 0x1a)
        g.fillRect(0, 0, w, h)
        val cam = Camera(camAt[0], camAt[1], heading, height, w, h)
        val near = 2.0
        fun path(pts: List<DoubleArray>, closed: Boolean): List<Path2D.Double> =
            clip(pts.map { cam.cam(it[0], it[1]) }, near, closed).map { piece ->
                Path2D.Double().apply {
                    piece.forEachIndexed { i, c -> val s = cam.screen(c); if (i == 0) moveTo(s[0], s[1]) else lineTo(s[0], s[1]) }
                    if (closed) closePath()
                }
            }
        // Ground: the route as a wide road and the route line (metres turned into polygons by offsetting).
        val m = shapes.maneuver
        val around = local.slice(info.line, info.cum, m.along - 700, m.along + 400)
        fun band(width: Double, offset: Double = 0.0) = local.offset(around, offset - width / 2) + local.offset(around, offset + width / 2).asReversed()
        g.color = Color(0x2a, 0x30, 0x3c)
        path(band(maxOf(m.count, 2) * RouteLanes.LANE_WIDTH_M + 2.0, if (m.oneWay == false) (if (m.leftHandTraffic) -1 else 1) * maxOf(m.count, 2) * 1.75 else 0.0), true).forEach(g::fill)
        // A lane count alone is drawn under the route line, lane lists over it (as map/LaneLayers orders them).
        if (shapes.under) drawShapes(g, shapes, local) { pts, closed -> path(pts, closed) }
        g.color = Color(0x1e, 0x3a, 0x8a)
        path(band(5.5), true).forEach(g::fill)
        g.color = routeBlue
        path(band(4.0), true).forEach(g::fill)
        if (!shapes.under) drawShapes(g, shapes, local) { pts, closed -> path(pts, closed) }
        // The signboard: viewport-aligned above the gore, as MapLibre draws a viewport-aligned symbol.
        val font = Font("WenQuanYi Zen Hei", Font.BOLD, 30)
        for (s in shapes.signs) {
            val c = cam.cam(local.toXY(s.position)[0], local.toXY(s.position)[1])
            if (c[2] < near) continue
            val p = cam.screen(c)
            sign(g, s, p[0], p[1], font)
        }
        legend(g, name, shapes, w)
        g.dispose()
        ImageIO.write(img, "png", File(out, "$name-tilted.png"))
    }

    private fun drawShapes(g: Graphics2D, shapes: LaneShapes, local: LaneGeometry.Local, path: (List<DoubleArray>, Boolean) -> List<Path2D.Double>) {
        for (p in shapes.lanes) {
            g.color = fill(p.fill)
            path(p.ring.map(local::toXY), true).forEach(g::fill)
        }
        for (l in shapes.lines) {
            g.color = if (shapes.under) Color(248, 250, 252, 215) else Color.WHITE
            // Painted lines are 0.15–0.3 m: drawn as thin ground polygons.
            val pts = l.points.map(local::toXY)
            val width = if (l.edge) 0.3 else 0.22
            path(local.offset(pts, -width / 2) + local.offset(pts, width / 2).asReversed(), true).forEach(g::fill)
        }
        for (a in shapes.arrows.sortedBy { if (it.highlighted) 1 else 0 }) {
            val (stroke, head) = arrowGround(a, local)
            g.color = if (a.highlighted) Color.WHITE else Color(255, 255, 255, 128)
            val sw = a.length / LaneArrow.H * LaneArrow.STROKE
            path(local.offset(stroke, -sw / 2) + local.offset(stroke, sw / 2).asReversed(), true).forEach(g::fill)
            path(head, true).forEach(g::fill)
        }
        for (x in shapes.crosses) {
            val c = local.toXY(x.position)
            val r = x.size / 2
            for ((dx, dy) in listOf(1.0 to 1.0, 1.0 to -1.0)) {
                val a = doubleArrayOf(c[0] - dx * r, c[1] - dy * r)
                val b = doubleArrayOf(c[0] + dx * r, c[1] + dy * r)
                g.color = Color.WHITE
                path(local.offset(listOf(a, b), -0.45) + local.offset(listOf(a, b), 0.45).asReversed(), true).forEach(g::fill)
                g.color = Color(0xef, 0x44, 0x44)
                path(local.offset(listOf(a, b), -0.28) + local.offset(listOf(a, b), 0.28).asReversed(), true).forEach(g::fill)
            }
        }
    }

    private fun sign(g: Graphics2D, s: SignMark, x: Double, y: Double, base: Font) {
        val font = base.deriveFont(if (s.emphasised) 30f else 25f)
        g.font = font
        val fm = g.fontMetrics
        val lines = s.text.lines
        val tw = lines.maxOf { fm.stringWidth(it) }
        val lh = (fm.height * 1.1).toInt()
        val padX = 16
        val padY = 10
        val bw = tw + 2 * padX
        val bh = lines.size * lh + 2 * padY
        val lift = (2.2 * font.size).toInt()
        val left = when (s.side) {
            -1 -> x - bw - font.size * 0.5
            1 -> x + font.size * 0.5
            else -> x - bw / 2
        }
        val top = y - lift - bh
        val alpha = if (s.emphasised) 255 else 205
        g.color = Color(0x9c, 0xa3, 0xaf)
        g.stroke = BasicStroke(3f)
        g.drawLine(x.toInt(), y.toInt(), (left + bw / 2).toInt(), (top + bh).toInt())
        val st = s.text.style
        g.color = Color(((st.border shr 16) and 0xFF).toInt(), ((st.border shr 8) and 0xFF).toInt(), (st.border and 0xFF).toInt(), alpha)
        g.fillRoundRect(left.toInt() - 3, top.toInt() - 3, bw + 6, bh + 6, 16, 16)
        g.color = Color(((st.background shr 16) and 0xFF).toInt(), ((st.background shr 8) and 0xFF).toInt(), (st.background and 0xFF).toInt(), alpha)
        g.fillRoundRect(left.toInt(), top.toInt(), bw, bh, 12, 12)
        g.color = Color(((st.text shr 16) and 0xFF).toInt(), ((st.text shr 8) and 0xFF).toInt(), (st.text and 0xFF).toInt(), alpha)
        lines.forEachIndexed { i, line ->
            val lw = fm.stringWidth(line)
            g.drawString(line, (left + (bw - lw) / 2).toFloat(), (top + padY + fm.ascent + i * lh).toFloat())
        }
    }

    private fun legend(g: Graphics2D, name: String, shapes: LaneShapes, w: Int) {
        g.font = Font("DejaVu Sans", Font.PLAIN, 24)
        g.color = Color(255, 255, 255, 200)
        val m = shapes.maneuver
        val info = "$name — ${m.mode}, ${m.count} lanes, ribbon ${"%.0f".format(m.length)} m, " +
            (if (m.oneWay == false) "two-way" else "one-way/centred") + (if (m.leftHandTraffic) ", left-hand traffic" else "")
        g.drawString(info, 24, 40)
        g.drawString("Preview of Orbit's lane view geometry (JVM renderer, not MapLibre)", 24, 72)
    }

    private fun top(name: String, info: RouteInfo, shapes: LaneShapes, local: LaneGeometry.Local, m: ManeuverLanes) {
        val w = 900
        val h = 1200
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setup()
        g.color = Color(0x0b, 0x10, 0x1a)
        g.fillRect(0, 0, w, h)
        // Heading-up: rotate so the approach points up; 2.5 px per metre.
        val (_, heading) = local.at(info.line, info.cum, m.along - 20)
        val k = if (m.fast) 2.2 else 4.0
        val hr = heading * PI / 180
        fun s(xy: DoubleArray): DoubleArray {
            val rx = xy[0] * cos(hr) - xy[1] * sin(hr)
            val ry = xy[0] * sin(hr) + xy[1] * cos(hr)
            return doubleArrayOf(w / 2 + rx * k, h * 0.28 - ry * k)
        }
        fun path(pts: List<DoubleArray>, closed: Boolean) = listOf(
            Path2D.Double().apply {
                pts.forEachIndexed { i, p -> val q = s(p); if (i == 0) moveTo(q[0], q[1]) else lineTo(q[0], q[1]) }
                if (closed) closePath()
            },
        )
        val around = local.slice(info.line, info.cum, m.along - 450, m.along + 250)
        g.color = routeBlue
        g.stroke = BasicStroke((4.0 * k).toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        if (shapes.under) drawShapes(g, shapes, local, ::path)
        path(around, false).forEach(g::draw)
        if (!shapes.under) drawShapes(g, shapes, local, ::path)
        val font = Font("WenQuanYi Zen Hei", Font.BOLD, 26)
        for (sm in shapes.signs) {
            val p = s(local.toXY(sm.position))
            sign(g, sm, p[0], p[1], font)
        }
        legend(g, "$name (top)", shapes, w)
        g.dispose()
        ImageIO.write(img, "png", File(out, "$name-top.png"))
    }
}
