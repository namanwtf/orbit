package org.orbitmaps.app.e2e

import android.graphics.RectF
import android.os.SystemClock
import androidx.test.uiautomator.By
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.SymbolLayer
import org.orbitmaps.app.map.LabelKeepOut
import java.util.Locale

/**
 * The map's names keep off the following car and its compass ring (map/LabelKeepOut): with the
 * follow camera on the car, MapLibre has placed the invisible box over the ring (box 0 of the
 * keep-out layer), and none of the map style's symbols (street, place and POI names, shields,
 * icons) is placed inside it.
 *
 * Both are read from MapLibre's latest placement, in the screen terms of that placement: the
 * box's edges by halving strips of the screen ([edges]), then the names inside it. So the check
 * holds however slow the frames are. The boxes are written with the puck once the car is back,
 * then laid out and placed by MapLibre over the next frames; on the CI emulator, whose frames take
 * seconds, the first frame begun after the car was back can still hold an older placement (on one
 * run it held 4 of the 15 boxes, and the two frames after it all 15). So the check reads the
 * placement of the first frame that has the ring's box, waiting frame by frame up to [PLACED_MS];
 * a box not placed by then fails, with what MapLibre holds of the boxes ([KeepOutState]) reported
 * next to it. A frame can place anew while the read runs (a read is some forty queries), so a read
 * only counts if the box is there from its start to its end ([read]). On the CI emulator a frame of the moving drive takes seconds
 * and the camera runs on between them, so where that placement put the box, relative to where
 * the car is drawn now, says little: it is reported ([what]_ring_box), not judged. That the box
 * is written at the follow camera's own point for the fix is unit-tested (MapPuckTest).
 *
 * Arrived, the app takes the following car and its boxes away (the map puck alone marks the
 * position), so the drive test runs this early in the trip, with most of it ahead; should the car
 * still arrive before the box is read, the check fails as that, not as a box MapLibre lost.
 */
object CarLabels {
    /** The following car at the camera's focal point (ui/MainScreen: "Your position", dimmed "Your estimated position"). */
    private val FOLLOWING_CAR = java.util.regex.Pattern.compile("Your (estimated )?position")

    /** How long to wait for the following car, and then for a frame drawn after it was back. */
    private const val CAR_MS = 30_000L
    private const val FRAME_MS = 40_000L

    /** How long, after that frame, the frames may take to place the ring's box (a few frames on the CI emulator). */
    private const val PLACED_MS = 40_000L

    /** Frames whose placements are sampled after the check, for the report. */
    private const val SAMPLE_FRAMES = 4

    /** Names are looked for this far inside the box's edges (dp), so one that only touches an edge is not counted. */
    const val INSET_DP = 2.0

    /** The box's edges, px in the map view: left, top, right, bottom. */
    class Edges(val left: Float, val top: Float, val right: Float, val bottom: Float)

    /**
     * The edges of what [hit] finds in a [w] × [h] px view, to a pixel: the smallest x with
     * something left of it, the largest with something right of it, and the same down the view.
     * [hit] (left, top, right, bottom) must be true for a strip that holds any of it. Null if none.
     */
    fun edges(w: Float, h: Float, hit: (Float, Float, Float, Float) -> Boolean): Edges? {
        if (!hit(0f, 0f, w, h)) return null
        // The least v in 0..size for which grows(v) holds (it holds at size), or the most for which shrinks(v) holds (at 0).
        fun least(size: Float, grows: (Float) -> Boolean): Float {
            var lo = 0f
            var hi = size
            while (hi - lo > 1f) {
                val mid = (lo + hi) / 2
                if (grows(mid)) hi = mid else lo = mid
            }
            return hi
        }
        fun most(size: Float, shrinks: (Float) -> Boolean): Float {
            var lo = 0f
            var hi = size
            while (hi - lo > 1f) {
                val mid = (lo + hi) / 2
                if (shrinks(mid)) lo = mid else hi = mid
            }
            return lo
        }
        return Edges(
            left = least(w) { hit(0f, 0f, it, h) },
            top = least(h) { hit(0f, 0f, w, it) },
            right = most(w) { hit(it, 0f, w, h) },
            bottom = most(h) { hit(0f, it, w, h) },
        )
    }

    /** The trip is over: the app then takes the following car, and with it the keep-out boxes, away (rightly). */
    private fun arrived(): Boolean = Device.ui.findObject(By.text("You have arrived")) != null

    fun check(report: E2eReport, frames: MapFrames, what: String) {
        if (arrived()) {
            report.note("$what: names off the car not checked: already arrived")
            return
        }
        val car = Device.find(By.desc(FOLLOWING_CAR), CAR_MS)
        if (car == null) {
            report.note("$what: names off the car not checked: the following car was not shown within ${CAR_MS / 1000} s")
            return
        }
        val bounds = car.visibleBounds
        // A frame begun after the car was back: its placement has the keep-out box written for it.
        val since = SystemClock.uptimeMillis() + 1_000
        val drawn = Device.waitFor(FRAME_MS, 250) {
            if (frames.lastDoneFrameStart() >= since) return@waitFor true
            var underWay = false
            Device.instrumentation.runOnMainSync { underWay = frames.frameUnderWay() }
            if (!underWay && frames.quietMs() >= DriveLabels.REPAINT_QUIET_MS && SystemClock.uptimeMillis() >= since) {
                Device.instrumentation.runOnMainSync { frames.map?.triggerRepaint() }
            }
            false
        }
        if (!drawn) {
            report.note("$what: names off the car not checked: no frame drawn within ${FRAME_MS / 1000} s after the following car was back")
            return
        }
        val ring = Expression.eq(Expression.get(LabelKeepOut.BOX_PROP), Expression.literal(0))
        // Read on this frame's placement and, while the box is not placed or the read is not whole,
        // on each next one, up to PLACED_MS.
        val started = SystemClock.uptimeMillis()
        val tries = ArrayList<String>()
        var got: Read? = null
        var arrivedMeanwhile = false
        var seen = frames.lastDoneFrameStart()
        while (true) {
            val r = read(frames, bounds, ring) ?: run {
                report.note("$what: names off the car not checked: no map or style")
                return
            }
            tries += String.format(Locale.ROOT, "+%.1f s %s", (SystemClock.uptimeMillis() - started) / 1000.0, r.outcome)
            got = r
            if (r.box != null) break
            // Arrived since the following car was found: no box is written any more, so none can be read.
            // Still a failure (the box was not read), named as what it is.
            if (arrived()) {
                arrivedMeanwhile = true
                tries += "arrived"
                break
            }
            if (!nextFrame(frames, seen, PLACED_MS - (SystemClock.uptimeMillis() - started))) break
            seen = frames.lastDoneFrameStart()
        }
        val r = got!!
        report.metric("${what}_ring_box_reads", tries.joinToString("; "))
        val placed = r.box?.let { e ->
            fun dp(v: Float) = v / r.density
            String.format(
                Locale.ROOT, "%.0f × %.0f dp, from %.0f, %.0f to %.0f, %.0f dp off the car drawn now (pitch %.0f°; the ring's box is %.0f × %.0f dp before the car's travel)",
                dp(e.right - e.left), dp(e.bottom - e.top), dp(e.left - r.carX), dp(e.top - r.carY), dp(e.right - r.carX), dp(e.bottom - r.carY),
                r.pitch, LabelKeepOut.ring(r.pitch, org.orbitmaps.app.ui.COMPASS_RING_DP.toDouble()).w, LabelKeepOut.ring(r.pitch, org.orbitmaps.app.ui.COMPASS_RING_DP.toDouble()).h,
            )
        }
        report.metric("${what}_ring_box", placed ?: "not placed")
        report.metric("${what}_ring_box_read_ms", r.tookMs)
        r.diag?.report(report, what)
        report.metric("${what}_names_in_ring_box", if (r.names.isEmpty()) "none" else r.names.take(10).joinToString("; "))
        // Whether the next placements keep the boxes (reported, not judged).
        report.metric("${what}_keep_out_frames", if (arrivedMeanwhile) "not sampled: arrived" else sample(frames, ring))
        report.check(
            "ui", "$what: map names keep off the car and its compass ring", r.box != null && r.names.isEmpty(),
            if (r.box == null && arrivedMeanwhile) "the drive arrived before the ring's keep-out box was read"
            else if (r.box == null) "no keep-out box over the ring placed" else "${r.names.size} name(s) inside the ring's keep-out box",
            "the ring's keep-out box placed, 0 names inside it",
            "MapLibre's placement: the keep-out layer's box 0, its edges found by halving strips of the map, and the map style's symbols placed inside it, $INSET_DP dp in from its edges, on the first frame whose placement holds the box for the whole read (CarLabels)",
        )
    }

    /** One read of the latest placement ([box] null: the ring's box not placed, or not for the whole read). */
    private class Read(
        val box: Edges?,
        val names: List<String>,
        val outcome: String,
        val pitch: Double,
        val density: Float,
        val carX: Float,
        val carY: Float,
        val tookMs: Long,
        val diag: KeepOutState?,
    )

    /**
     * The ring's box ([ring]) and the names inside it, read on the main thread from the latest
     * placement; null without a map or style. MapLibre answers each query from the placement of
     * the moment, and a frame can place anew between two queries: the box only counts if it is
     * there when the read starts, its edges make a box, and it is still there inside them once the
     * names were read. Otherwise [Read.box] is null, and [Read.diag] says what MapLibre holds.
     */
    private fun read(frames: MapFrames, bounds: android.graphics.Rect, ring: Expression): Read? {
        var result: Read? = null
        Device.instrumentation.runOnMainSync {
            val map = frames.map ?: return@runOnMainSync
            val style = map.style ?: return@runOnMainSync
            val started = SystemClock.uptimeMillis()
            val at = IntArray(2)
            frames.view.getLocationOnScreen(at)
            val density = frames.view.resources.displayMetrics.density
            val pitch = map.cameraPosition.tilt
            fun hit(l: Float, t: Float, r: Float, b: Float) = map.queryRenderedFeatures(RectF(l, t, r, b), ring, LabelKeepOut.LAYER).isNotEmpty()
            val w = frames.view.width.toFloat()
            val h = frames.view.height.toFloat()
            var names = emptyList<String>()
            var box = edges(w, h, ::hit)
            val outcome: String
            if (box == null) {
                outcome = "not placed"
            } else if (box.right <= box.left || box.bottom <= box.top) {
                outcome = "placed, gone during the read"
                box = null
            } else {
                val inset = (INSET_DP * density).toFloat()
                if (box.right - box.left > 2 * inset && box.bottom - box.top > 2 * inset) {
                    names = names(map, style.layers, RectF(box.left + inset, box.top + inset, box.right - inset, box.bottom - inset))
                }
                if (hit(box.left, box.top, box.right, box.bottom)) {
                    outcome = "read"
                } else {
                    outcome = "placed, gone during the read"
                    box = null
                    names = emptyList()
                }
            }
            val tookMs = SystemClock.uptimeMillis() - started
            result = Read(
                box, names, outcome, pitch, density, bounds.exactCenterX() - at[0], bounds.exactCenterY() - at[1], tookMs,
                if (box == null) KeepOutState.read(map, style, frames.view) else null,
            )
        }
        return result
    }

    /** Waits up to [leftMs] for a frame begun after [seen] ended, asking for a repaint when the map is quiet. */
    private fun nextFrame(frames: MapFrames, seen: Long, leftMs: Long): Boolean = leftMs > 0 && Device.waitFor(leftMs, 250) {
        if (frames.lastDoneFrameStart() > seen) return@waitFor true
        var underWay = false
        Device.instrumentation.runOnMainSync { underWay = frames.frameUnderWay() }
        if (!underWay && frames.quietMs() >= DriveLabels.REPAINT_QUIET_MS) Device.instrumentation.runOnMainSync { frames.map?.triggerRepaint() }
        false
    }

    /** The keep-out boxes in the placements of the next [SAMPLE_FRAMES] frames: how many placed, and whether the ring's. */
    private fun sample(frames: MapFrames, ring: Expression): String {
        val started = SystemClock.uptimeMillis()
        var seen = frames.lastDoneFrameStart()
        val out = ArrayList<String>()
        repeat(SAMPLE_FRAMES) {
            if (!nextFrame(frames, seen, FRAME_MS - (SystemClock.uptimeMillis() - started))) return out.joinToString("; ").ifEmpty { "no frame" }
            seen = frames.lastDoneFrameStart()
            var line = "no map"
            Device.instrumentation.runOnMainSync {
                val map = frames.map ?: return@runOnMainSync
                val whole = RectF(0f, 0f, frames.view.width.toFloat(), frames.view.height.toFloat())
                val all = map.queryRenderedFeatures(whole, LabelKeepOut.LAYER).size
                val inSource = map.style?.getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>(org.orbitmaps.app.map.OrbitStyle.PUCK)
                    ?.querySourceFeatures(Expression.eq(Expression.get(org.orbitmaps.app.map.OrbitStyle.PUCK_KIND), Expression.literal(LabelKeepOut.KIND)))?.size
                line = "$all placed of $inSource in the loaded tiles, ring's " + if (map.queryRenderedFeatures(whole, ring, LabelKeepOut.LAYER).isNotEmpty()) "placed" else "NOT placed"
            }
            out += String.format(Locale.ROOT, "+%.1f s %s", (SystemClock.uptimeMillis() - started) / 1000.0, line)
        }
        return out.joinToString("; ")
    }

    /** The map style's symbols (not the app's own layers) placed in [rect]: their class and name. */
    private fun names(map: MapLibreMap, layers: List<org.maplibre.android.style.layers.Layer>, rect: RectF): List<String> {
        val ids = layers.filterIsInstance<SymbolLayer>()
            .filter { it.visibility.value != "none" && !DriveLabelInk.appLayer(it.id) }.map { it.id }.toTypedArray()
        if (ids.isEmpty()) return emptyList()
        return map.queryRenderedFeatures(rect, *ids).map { f ->
            val name = runCatching { f.getStringProperty("name") }.getOrNull()
            "${f.properties()?.let { runCatching { it.get("class")?.asString }.getOrNull() } ?: "symbol"}${name?.let { " \"$it\"" } ?: ""}"
        }
    }
}
