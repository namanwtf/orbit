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
 * next to it. On the CI emulator a frame of the moving drive takes seconds
 * and the camera runs on between them, so where that placement put the box, relative to where
 * the car is drawn now, says little: it is reported ([what]_ring_box), not judged. That the box
 * is written at the follow camera's own point for the fix is unit-tested (MapPuckTest).
 */
object CarLabels {
    /** The following car at the camera's focal point (ui/MainScreen: "Your position", dimmed "Your estimated position"). */
    private val FOLLOWING_CAR = java.util.regex.Pattern.compile("Your (estimated )?position")

    /** How long to wait for the following car, and then for a frame drawn after it was back. */
    private const val CAR_MS = 30_000L
    private const val FRAME_MS = 40_000L

    /** How long, after that frame, the frames may take to place the ring's box (a few frames on the CI emulator). */
    private const val PLACED_MS = 40_000L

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

    fun check(report: E2eReport, frames: MapFrames, what: String) {
        if (Device.ui.findObject(By.text("You have arrived")) != null) {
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
        report.metric("${what}_ring_box_wait", placedWait(frames, ring))
        var names = emptyList<String>()
        var box: Edges? = null
        var pitch = Double.NaN
        var density = 1f
        var carX = 0f
        var carY = 0f
        var read = false
        var tookMs = 0L
        var diag: KeepOutState? = null
        Device.instrumentation.runOnMainSync {
            val map = frames.map ?: return@runOnMainSync
            val style = map.style ?: return@runOnMainSync
            val started = SystemClock.uptimeMillis()
            val at = IntArray(2)
            frames.view.getLocationOnScreen(at)
            density = frames.view.resources.displayMetrics.density
            pitch = map.cameraPosition.tilt
            carX = bounds.exactCenterX() - at[0]
            carY = bounds.exactCenterY() - at[1]
            box = edges(frames.view.width.toFloat(), frames.view.height.toFloat()) { l, t, r, b ->
                map.queryRenderedFeatures(RectF(l, t, r, b), ring, LabelKeepOut.LAYER).isNotEmpty()
            }
            box?.let { e ->
                val inset = (INSET_DP * density).toFloat()
                if (e.right - e.left > 2 * inset && e.bottom - e.top > 2 * inset) {
                    names = names(map, style.layers, RectF(e.left + inset, e.top + inset, e.right - inset, e.bottom - inset))
                }
            }
            tookMs = SystemClock.uptimeMillis() - started
            if (box == null) diag = KeepOutState.read(map, style, frames.view)
            read = true
        }
        if (!read) {
            report.note("$what: names off the car not checked: no map or style")
            return
        }
        val placed = box?.let { e ->
            fun dp(v: Float) = v / density
            String.format(
                Locale.ROOT, "%.0f × %.0f dp, from %.0f, %.0f to %.0f, %.0f dp off the car drawn now (pitch %.0f°; the ring's box is %.0f × %.0f dp before the car's travel)",
                dp(e.right - e.left), dp(e.bottom - e.top), dp(e.left - carX), dp(e.top - carY), dp(e.right - carX), dp(e.bottom - carY),
                pitch, LabelKeepOut.ring(pitch, org.orbitmaps.app.ui.COMPASS_RING_DP.toDouble()).w, LabelKeepOut.ring(pitch, org.orbitmaps.app.ui.COMPASS_RING_DP.toDouble()).h,
            )
        }
        report.metric("${what}_ring_box", placed ?: "not placed")
        report.metric("${what}_ring_box_read_ms", tookMs)
        diag?.report(report, what)
        report.metric("${what}_names_in_ring_box", if (names.isEmpty()) "none" else names.take(10).joinToString("; "))
        report.check(
            "ui", "$what: map names keep off the car and its compass ring", box != null && names.isEmpty(),
            if (box == null) "no keep-out box over the ring placed" else "${names.size} name(s) inside the ring's keep-out box",
            "the ring's keep-out box placed, 0 names inside it",
            "MapLibre's latest placement: the keep-out layer's box 0, its edges found by halving strips of the map, and the map style's symbols placed inside it, $INSET_DP dp in from its edges (CarLabels)",
        )
    }

    /**
     * Waits, frame by frame, until MapLibre's latest placement has the ring's box ([ring]) anywhere
     * on the map, for up to [PLACED_MS]; asks for a repaint when the map is quiet, as the frame wait
     * before it does. Says how long it took and over how many frames, or that it was not placed.
     */
    private fun placedWait(frames: MapFrames, ring: Expression): String {
        val started = SystemClock.uptimeMillis()
        var seen = frames.lastDoneFrameStart()
        var more = 0
        while (true) {
            var placed = false
            Device.instrumentation.runOnMainSync {
                val map = frames.map ?: return@runOnMainSync
                placed = map.queryRenderedFeatures(RectF(0f, 0f, frames.view.width.toFloat(), frames.view.height.toFloat()), ring, LabelKeepOut.LAYER)
                    .isNotEmpty()
            }
            val s = (SystemClock.uptimeMillis() - started) / 1000.0
            if (placed) return String.format(Locale.ROOT, "placed in the frame read after %.1f s, %d frame(s) after the first one read", s, more)
            val left = PLACED_MS - (SystemClock.uptimeMillis() - started)
            val next = left > 0 && Device.waitFor(left, 250) {
                if (frames.lastDoneFrameStart() > seen) return@waitFor true
                var underWay = false
                Device.instrumentation.runOnMainSync { underWay = frames.frameUnderWay() }
                if (!underWay && frames.quietMs() >= DriveLabels.REPAINT_QUIET_MS) Device.instrumentation.runOnMainSync { frames.map?.triggerRepaint() }
                false
            }
            if (!next) {
                return String.format(Locale.ROOT, "not placed in %d frame(s) over %.1f s", more + 1, (SystemClock.uptimeMillis() - started) / 1000.0)
            }
            seen = frames.lastDoneFrameStart()
            more++
        }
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
