package org.orbitmaps.app.e2e

import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.RectF
import android.os.SystemClock
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.geojson.Point
import org.orbitmaps.app.map.BadgePill
import org.orbitmaps.app.map.MapTrace
import org.orbitmaps.app.map.RouteBadges
import org.orbitmaps.app.map.RouteExtras
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The time badge on another route option ("+3 min", map/RouteBadges) as a person sees it in the
 * route preview: rendered by MapLibre (its symbol layer read back, the badge on screen above the
 * route sheet, the camera moved to it when the fit left it under the sheet), its pill added to
 * this very style with its stretch zones (map/MapTrace: RouteExtras.install on the style's load),
 * and the pill read back from the screen's pixels ([PillShape]): a rim along its top and bottom
 * edges at the pill's own height and round ends where they should be, not a sprite scaled whole
 * into a squashed oval. The frame is taken after the checks.
 */
object RouteBadgeCheck {
    /** One badge on the map: its text, its point and where it is on the screen (px). */
    class Badge(val text: String, val at: LatLng, val screen: PointF)

    /** The badges MapLibre has rendered in the whole map view now. */
    fun rendered(frames: MapFrames): List<Badge> {
        val out = ArrayList<Badge>()
        Device.instrumentation.runOnMainSync {
            val m = frames.map ?: return@runOnMainSync
            val v = frames.view
            if (m.style?.getLayer(RouteBadges.SOURCE) == null) return@runOnMainSync
            val at = IntArray(2)
            v.getLocationOnScreen(at)
            for (f in m.queryRenderedFeatures(RectF(0f, 0f, v.width.toFloat(), v.height.toFloat()), RouteBadges.SOURCE)) {
                val p = f.geometry() as? Point ?: continue
                val ll = LatLng(p.latitude(), p.longitude())
                val s = m.projection.toScreenLocation(ll)
                out.add(Badge(runCatching { f.getStringProperty(RouteBadges.TEXT) }.getOrNull().orEmpty(), ll, PointF(at[0] + s.x, at[1] + s.y)))
            }
        }
        return out
    }

    /**
     * Checks the badges under [what] ("day", "night"): drawn, on screen above the sheet top
     * ([sheetTop], screen px), the pill added to the style loaded since [styleSinceMs], and its
     * shape on screen; then [shot] takes the frame [shotName].
     */
    fun run(
        report: E2eReport,
        frames: MapFrames,
        what: String,
        night: Boolean,
        styleSinceMs: Long,
        sheetTop: () -> Int,
        shot: (name: String, caption: String) -> Unit,
        shotName: String,
    ) {
        val pill = BadgePill.of(Device.instrumentation.targetContext.resources.displayMetrics.density)
        var badges = emptyList<Badge>()
        val started = SystemClock.uptimeMillis()
        val drawn = Device.waitFor(20_000, 250) { rendered(frames).also { badges = it }.isNotEmpty() }
        report.metric("route_badge_${what}_wait_ms", SystemClock.uptimeMillis() - started)
        report.check(
            "ui", "time badge drawn on the map ($what)", drawn, badges.joinToString(" | ") { it.text }.ifEmpty { "none rendered" },
            "≥ 1 rendered on the ${RouteBadges.SOURCE} layer", "MapLibre queryRenderedFeatures over the map view",
        )
        if (!drawn) throw StepFailed("no time badge rendered on the map ($what) although there are other route options")
        if (MapTrace.enabled) {
            val loads = MapTrace.between(styleSinceMs, SystemClock.uptimeMillis()).filter { it.what == "route-extras" }
            val added = loads.any { it.detail.contains("image ${RouteExtras.BADGE_IMAGE}") }
            report.check(
                "app", "badge pill added to the $what style with its stretch zones", added,
                loads.lastOrNull()?.detail?.take(160) ?: "no route-extras install since", "image ${RouteExtras.BADGE_IMAGE} in RouteExtras.install",
            )
        }

        // On screen, above the sheet, clear of the edges: else the camera is moved (zoom kept) to put it there.
        val top = sheetTop()
        val v = frames.view
        val at = IntArray(2)
        Device.instrumentation.runOnMainSync { v.getLocationOnScreen(at) }
        val minY = at[1] + v.height * 0.18f
        val maxY = top - pill.size * 1.5f
        fun visible(b: Badge) = b.screen.x in (at[0] + pill.size * 3f)..(at[0] + v.width - pill.size * 3f) && b.screen.y in minY..maxY
        var badge = badges.firstOrNull(::visible)
        if (badge == null) {
            val b = badges.first()
            val want = PointF(at[0] + v.width / 2f, (minY + maxY) / 2)
            Device.instrumentation.runOnMainSync {
                val m = frames.map ?: return@runOnMainSync
                val centre = PointF(v.width / 2f + (b.screen.x - want.x), v.height / 2f + (b.screen.y - want.y))
                m.moveCamera(CameraUpdateFactory.newLatLng(m.projection.fromScreenLocation(centre)))
            }
            frames.waitUntilIdle(1_500, 20_000)
            Device.waitFor(10_000, 250) { rendered(frames).also { badges = it }.any(::visible) }
            badge = badges.firstOrNull(::visible)
            report.metric("route_badge_${what}_camera", "moved to the badge (it was at ${b.screen.x.roundToInt()},${b.screen.y.roundToInt()} px, sheet top $top px)")
        }
        report.check(
            "ui", "time badge on screen above the sheet ($what)", badge != null,
            badge?.let { "\"${it.text}\" at ${it.screen.x.roundToInt()},${it.screen.y.roundToInt()} px" } ?: "none visible",
            "inside the map above y=${maxY.roundToInt()} px",
        )
        if (badge == null) throw StepFailed("no time badge on screen above the route sheet ($what)")

        // The pixels: once the map is at rest (a frame with the badge reached the screen).
        frames.waitUntilIdle(1_500, 20_000)
        Device.ui.waitForIdle(2_000)
        val b = rendered(frames).firstOrNull(::visible) ?: badge
        val screen = ScreenColours.grab()
        val shape = if (screen == null) PillShape.Result(false, "no screenshot") else PillShape.measure(screen, b.screen.x, b.screen.y, pill, night).also { screen.recycle() }
        report.check(
            "ui", "time badge is a round-ended pill at its own height ($what)", shape.ok, shape.detail,
            "rim along the top and bottom edges ${pill.size} px apart, round ends ${pill.radius.roundToInt()} px, cut corners",
            "screen pixels round \"${b.text}\" at ${b.screen.x.roundToInt()},${b.screen.y.roundToInt()} px",
        )
        shot(shotName, "Route options, $what: the time badge \"${b.text}\" on the other route, a rounded pill")
    }
}

/**
 * Reads a badge's pill ([BadgePill], as RouteExtras draws it) back from a picture of the screen,
 * centred on (cx, cy) px, by its fill and rim colours ([classify]):
 *
 *  - the rim runs along the pill's top edge (found within 3 px of where a pill of the sprite's own
 *    height has it) and along its bottom edge, the sprite's height apart, about as long: so the
 *    pill is not scaled up or down;
 *  - just inside the top rim is the fill;
 *  - at mid-height each end is round: the rim there lies one radius out from where the flat top
 *    edge turns into the curve (within 5 px), with fill between;
 *  - corners: of the four points just outside the round ends' arcs, at least two are neither fill
 *    nor rim (the map shows there; a light road can match the day fill, so not all four).
 *
 * A sprite scaled whole (the fault: a squashed oval) fails the first point.
 */
object PillShape {
    class Result(val ok: Boolean, val detail: String)

    enum class Kind { FILL, RIM, OTHER }

    /** Largest difference (any channel, 0 to 255) from the fill's or the rim's colour that still counts as it. */
    const val TOLERANCE = 12

    private fun over(top: Long, under: Int): Int {
        val a = ((top shr 24) and 0xFF) / 255.0
        fun ch(s: Int) = (((top shr s) and 0xFF) * a + ((under shr s) and 0xFF) * (1 - a)).roundToInt() and 0xFF
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun diff(a: Int, b: Int): Int = maxOf(abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)), abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)), abs((a and 0xFF) - (b and 0xFF)))

    /** The fill and rim as they show over the map (its background: Orbit day #f4f2ec, night #121826). */
    fun colours(night: Boolean): Pair<Int, Int> {
        val bg = if (night) 0xFF121826.toInt() else 0xFFF4F2EC.toInt()
        val fill = over(if (night) BadgePill.NIGHT_FILL else BadgePill.DAY_FILL, bg)
        return fill to over(if (night) BadgePill.NIGHT_RIM else BadgePill.DAY_RIM, fill)
    }

    /**
     * Fill, rim or something else (the map, the text). Tight: the day fill is near white and the day
     * map's land only 18 levels darker, the night fill 16 levels off the night map; the fill shows the
     * map through it by at most 3 % (5 % at night), a few levels.
     */
    fun classify(argb: Int, fill: Int, rim: Int): Kind {
        val tol = minOf(TOLERANCE, diff(fill, rim) * 4 / 10)
        val f = diff(argb, fill)
        val r = diff(argb, rim)
        return when {
            f <= tol && f < r -> Kind.FILL
            r <= tol && r < f -> Kind.RIM
            else -> Kind.OTHER
        }
    }

    fun measure(b: Bitmap, cx: Float, cy: Float, g: BadgePill, night: Boolean): Result {
        val (fill, rim) = colours(night)
        fun kind(x: Int, y: Int): Kind = if (x !in 0 until b.width || y !in 0 until b.height) Kind.OTHER else classify(b.getPixel(x, y), fill, rim)
        val notes = ArrayList<String>()
        val s = g.size
        val m = g.margin
        val t = g.rim
        val r = g.radius
        val x0 = cx.roundToInt()

        /** The run of rim pixels along row [y] through the middle (it may start up to 2 px off it): left, right. */
        fun run(y: Int): IntArray? {
            val start = (0..2).flatMap { listOf(x0 + it, x0 - it) }.firstOrNull { kind(it, y) == Kind.RIM } ?: return null
            var l = start
            var rr = start
            while (kind(l - 1, y) == Kind.RIM) l--
            while (kind(rr + 1, y) == Kind.RIM) rr++
            return intArrayOf(l, rr)
        }
        fun len(a: IntArray?) = if (a == null) 0 else a[1] - a[0] + 1

        // The arc's rim reaches this far past the flat edge along the rim's middle row.
        val e = sqrt(r * t - t * t / 4)
        val topExp = (cy - s / 2f + m + t / 2).toInt()
        val topRow = (topExp - 3..topExp + 3).maxByOrNull { len(run(it)) }!!
        val topRun = run(topRow)
        val minRun = max(6, (2 * e - 4).roundToInt())
        if (topRun == null || len(topRun) < minRun) {
            return Result(false, "no rim along the top edge within 3 px of y=$topExp (longest ${len(topRun)} px, want ≥ $minRun): not a pill of the sprite's height")
        }
        notes += "top rim y=$topRow, ${len(topRun)} px (expected y≈$topExp)"
        val bodyTop = topRow + 0.5f - t / 2
        val botExp = (bodyTop + s - 2 * m - t / 2).toInt()
        val botRow = (botExp - 1..botExp + 1).maxByOrNull { len(run(it)) }!!
        val botRun = run(botRow)
        val sameHeight = botRun != null && abs(len(botRun) - len(topRun)) <= 6
        notes += "bottom rim y=$botRow, ${len(botRun)} px (expected y≈$botExp)"
        val fillBelow = (1..2).any { kind(x0, topRow + t.roundToInt() + it) == Kind.FILL }
        notes += if (fillBelow) "fill inside the top rim" else "no fill inside the top rim at x=$x0"

        // The ends at mid-height: fill, then the rim, about one radius past where the top edge curves.
        val mid = (bodyTop + (s - 2 * m) / 2f).toInt()
        fun end(fromX: Int, step: Int): Pair<Boolean, String> {
            val flatEdge = fromX - step * e // where the top edge turns into the curve
            val want = flatEdge + step * (r - t / 2)
            var x = fromX
            var sawFill = false
            var guard = 0
            while (kind(x, mid) != Kind.RIM && guard < (r * 2).toInt()) {
                if (kind(x, mid) == Kind.FILL) sawFill = true
                x += step
                guard++
            }
            if (kind(x, mid) != Kind.RIM) return false to "no rim at mid-height past x=$fromX"
            var out = x
            while (kind(out + step, mid) == Kind.RIM) out += step
            val rimMid = (x + out) / 2f
            val ok = sawFill && abs(rimMid - want) <= 5
            return ok to String.format(Locale.ROOT, "rim at x=%.0f, want %.0f ± 5%s", rimMid, want, if (sawFill) "" else ", no fill before it")
        }
        val (leftOk, leftNote) = end(topRun[0], -1)
        val (rightOk, rightNote) = end(topRun[1], +1)
        notes += "left end $leftNote"
        notes += "right end $rightNote"

        // Just outside each arc, inside the pill's box: the map, not the pill.
        val leftTip = topRun[0] + e - r
        val rightTip = topRun[1] - e + r
        val c = 0.22f * r
        val corners = listOf(
            leftTip + c to bodyTop + c, rightTip - c to bodyTop + c,
            leftTip + c to bodyTop + s - 2 * m - c, rightTip - c to bodyTop + s - 2 * m - c,
        ).map { (x, y) -> kind(x.toInt(), y.toInt()) }
        val clear = corners.count { it == Kind.OTHER }
        notes += "corners ${corners.joinToString("/") { it.name.lowercase(Locale.ROOT) }}"
        val ok = sameHeight && fillBelow && leftOk && rightOk && clear >= 2
        return Result(ok, notes.joinToString("; ") + String.format(Locale.ROOT, "; pill ≈ %.0f × %d px", rightTip - leftTip, s - 2 * m.toInt()))
    }
}
