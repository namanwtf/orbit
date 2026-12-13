package org.orbitmaps.app.e2e

import android.graphics.RectF
import android.os.SystemClock
import androidx.test.uiautomator.By
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Point
import org.orbitmaps.app.map.LabelKeepOut
import org.orbitmaps.app.map.OrbitStyle
import org.orbitmaps.app.ui.COMPASS_RING_DP
import java.util.Locale

/**
 * The map's names keep off the following car and its compass ring (map/LabelKeepOut): with the
 * follow camera on the car, MapLibre has placed the invisible keep-out box at the car, and none of
 * the map style's symbols (street, place and POI names, shields, icons) lies over the car and the
 * inner part of its ring.
 *
 * MapLibre answers both queries from its latest placement, in the screen terms of that placement,
 * so slow frames do not matter. The box is written once per fix while the camera glides on, so on
 * CI's 4× simulated drive it can sit up to a couple of fixes' travel from the car; the area judged
 * is the ring's box less [SLACK_DP] on each side ([area]), which such a lag never uncovers.
 */
object CarLabels {
    /** The following car at the camera's focal point (ui/MainScreen: "Your position", dimmed "Your estimated position"). */
    private val FOLLOWING_CAR = java.util.regex.Pattern.compile("Your (estimated )?position")

    /** Left out of the ring's box on each side: two fixes at 4× (about 110 m) at the follow zoom 15, foreshortened by the tilt. */
    const val SLACK_DP = 40.0

    /** The judged area is never thinner than this (dp each way from the car). */
    const val MIN_HALF_DP = 20.0

    /** How long to wait for the following car, and then for a frame drawn after it was back. */
    private const val CAR_MS = 30_000L
    private const val FRAME_MS = 40_000L

    /** The area judged round the car (dp from it: left, top, right, bottom) on a map tilted [pitchDeg]. */
    fun area(pitchDeg: Double): DoubleArray {
        val ring = LabelKeepOut.ring(pitchDeg, COMPASS_RING_DP.toDouble())
        val hw = maxOf(MIN_HALF_DP, ring.w / 2 - SLACK_DP)
        val hh = maxOf(MIN_HALF_DP, ring.h / 2 - SLACK_DP)
        return doubleArrayOf(-hw, -hh, hw, hh)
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
        var names = emptyList<String>()
        var boxes = 0
        var pitch = Double.NaN
        var read = false
        var diag = ""
        Device.instrumentation.runOnMainSync {
            val map = frames.map ?: return@runOnMainSync
            val style = map.style ?: return@runOnMainSync
            val at = IntArray(2)
            frames.view.getLocationOnScreen(at)
            val d = frames.view.resources.displayMetrics.density
            pitch = map.cameraPosition.tilt
            val cx = bounds.exactCenterX() - at[0]
            val cy = bounds.exactCenterY() - at[1]
            val a = area(pitch)
            val rect = RectF((cx + a[0] * d).toFloat(), (cy + a[1] * d).toFloat(), (cx + a[2] * d).toFloat(), (cy + a[3] * d).toFloat())
            val layers = style.layers.filterIsInstance<SymbolLayer>()
                .filter { it.visibility.value != "none" && !DriveLabelInk.appLayer(it.id) }.map { it.id }.toTypedArray()
            if (layers.isNotEmpty()) {
                names = map.queryRenderedFeatures(rect, *layers).map { f ->
                    val name = runCatching { f.getStringProperty("name") }.getOrNull()
                    "${f.properties()?.let { runCatching { it.get("class")?.asString }.getOrNull() } ?: "symbol"}${name?.let { " \"$it\"" } ?: ""}"
                }
            }
            boxes = map.queryRenderedFeatures(RectF(cx - 10 * d, cy - 10 * d, cx + 10 * d, cy + 10 * d), LabelKeepOut.LAYER).size
            // Where it went when it is not at the car: the layer, its images, the source's boxes, the boxes placed anywhere.
            val inSource = (style.getSource(OrbitStyle.PUCK) as? GeoJsonSource)
                ?.querySourceFeatures(Expression.eq(Expression.get(OrbitStyle.PUCK_KIND), LabelKeepOut.KIND)).orEmpty()
            val anywhere = map.queryRenderedFeatures(RectF(0f, 0f, frames.view.width.toFloat(), frames.view.height.toFloat()), LabelKeepOut.LAYER)
            val target = map.cameraPosition.target
            val first = inSource.firstOrNull()
            val from = (first?.geometry() as? Point)?.let { pt ->
                val ll = LatLng(pt.latitude(), pt.longitude())
                val on = map.projection.toScreenLocation(ll)
                String.format(
                    Locale.ROOT, "%.0f m from the camera target, drawn at %.0f,%.0f px",
                    target?.distanceTo(ll) ?: Double.NaN, on.x, on.y,
                )
            }
            diag = String.format(
                Locale.ROOT, "layer %s, image %s, %d box(es) in the source (first: %s%s), %d placed in the whole view, car at %.0f,%.0f px of %dx%d",
                if (style.getLayer(LabelKeepOut.LAYER) != null) "there" else "missing",
                if (style.getImage(LabelKeepOut.imageName(1, 1)) != null) "there" else "missing",
                inSource.size, first?.properties()?.toString() ?: "none", from?.let { ", $it" } ?: "",
                anywhere.size, cx, cy, frames.view.width, frames.view.height,
            )
            read = true
        }
        if (!read) {
            report.note("$what: names off the car not checked: no map or style")
            return
        }
        val a = area(pitch)
        val areaText = String.format(Locale.ROOT, "%.0f × %.0f dp round the car at pitch %.0f°", a[2] - a[0], a[3] - a[1], pitch)
        report.metric("${what}_names_on_car", if (names.isEmpty()) "none" else names.take(10).joinToString("; "))
        report.metric("${what}_keep_out", diag)
        report.check(
            "ui", "$what: map names keep off the car and its compass ring", boxes > 0 && names.isEmpty(),
            "${names.size} name(s) over the car, keep-out box ${if (boxes > 0) "placed" else "missing"}",
            "keep-out box placed at the car, 0 names in the $areaText",
            "MapLibre's placed symbols of the map style inside the ring's box less $SLACK_DP dp each side (CarLabels); $diag",
        )
    }
}
