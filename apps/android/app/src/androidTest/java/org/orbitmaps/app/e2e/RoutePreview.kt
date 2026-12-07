package org.orbitmaps.app.e2e

import android.graphics.RectF
import android.os.SystemClock
import androidx.test.uiautomator.By
import org.maplibre.android.geometry.LatLng
import org.orbitmaps.app.AppViewModel
import org.orbitmaps.app.map.MapGate
import org.orbitmaps.app.map.MapTrace
import org.orbitmaps.app.map.OrbitStyle
import java.util.Locale

/**
 * Waits until a route preview is really on screen before its screenshot is
 * taken: the conditions, not a sleep.
 *
 *  1. The options are complete: for a mode that counts road features, the
 *     cameras and tolls of each option have been read (that row makes the sheet
 *     taller, and the app fits the route above the sheet again when it grows).
 *  2. The app fitted the camera to the route: the latest camera change in its
 *     map change log (map/MapTrace, debug builds) since [Directions was
 *     tapped][sinceMs] is a fit, so no later move (a fly-to, a follow) took
 *     the camera away from it.
 *  3. MapLibre drew a frame after that fit and is idle again, with no camera
 *     move asked for since ([MapFrames.idle]).
 *  4. The route's line layers have features rendered in the map.
 *  5. Every point of the shown route lies in the map above the sheet: inside
 *     the map's width, and above the top of the sheet as the screen shows it
 *     (the "Search along route" chip over it, else the destination's title).
 *
 * The state at the end (met or timed out) goes into the report as checks, so
 * a run where the screenshot would show the sheet over an empty map fails
 * with the reason instead of passing with a wrong picture.
 */
class RoutePreview(private val report: E2eReport, private val frames: MapFrames, private val vm: AppViewModel) {
    data class State(
        /** Uptime of the fit when it is the latest camera change since the tap, else null. */
        val fitAt: Long?,
        /** The latest camera change since the tap, for the report. */
        val lastCamera: String,
        val drawn: Int,
        val rested: Boolean,
        val points: Int,
        val outside: Int,
        val sheetTop: Int,
    ) {
        val framed: Boolean get() = (fitAt != null || !MapTrace.enabled) && drawn > 0 && rested && points > 0 && outside == 0
    }

    /** Waits for the conditions above (at most [timeoutMs]); records the checks under [what]; returns whether they were met. */
    fun await(what: String, destination: String, sinceMs: Long, timeoutMs: Long = 20_000): Boolean {
        val started = SystemClock.uptimeMillis()
        val r0 = vm.routing.value
        if (r0.choice.mode.countsRoadFeatures) {
            // Not fatal: a region without road features never fills them.
            val counted = Device.waitFor(10_000, 200) { vm.routing.value.let { r -> r.stats.isNotEmpty() && r.stats.all { it.cameras != null } } }
            report.metric("${what}_stats_ready", counted)
        }
        var last: State? = null
        val met = Device.waitFor(timeoutMs, 200) {
            val s = sample(destination, sinceMs)
            last = s
            s.framed
        }
        val s = last ?: sample(destination, sinceMs)
        report.metric("${what}_wait_ms", SystemClock.uptimeMillis() - started)
        if (MapTrace.enabled) {
            report.check("ui", "$what: camera fitted to the route", s.fitAt != null, s.lastCamera, "a fit, the latest camera move")
        }
        report.check("ui", "$what: route line drawn", s.drawn > 0, s.drawn, "> 0 rendered features", OrbitStyle.ROUTE_LINE_IDS.joinToString(", "))
        report.check("ui", "$what: map at rest after the fit", s.rested, s.rested, "true")
        report.check(
            "ui", "$what: whole route above the sheet", s.points > 0 && s.outside == 0,
            "${s.outside} of ${s.points} points outside", "0 outside",
            "map above y=${s.sheetTop} px (the sheet's top on screen)",
        )
        return met
    }

    /** The top (screen px) of what covers the map at the bottom: the "Search along route" chip, else the destination's title in the sheet. */
    private fun sheetTop(destination: String): Int {
        val chip = Device.find(By.text("Search along route"), 0)?.visibleBounds?.top
        if (chip != null) return chip
        return Device.find(By.text(destination), 0)?.visibleBounds?.top ?: Device.ui.displayHeight
    }

    private fun sample(destination: String, sinceMs: Long): State {
        val top = sheetTop(destination)
        val camera = MapTrace.between(sinceMs, SystemClock.uptimeMillis()).lastOrNull { it.what == MapGate.CAMERA }
        val fitAt = camera?.takeIf { it.detail.startsWith("fit") }?.atMs
        val r = vm.routing.value
        val line = r.routes.getOrNull(r.selected)?.line.orEmpty()
        var drawn = 0
        var outside = 0
        Device.instrumentation.runOnMainSync {
            val m = frames.map ?: return@runOnMainSync
            val v = frames.view
            val at = IntArray(2)
            v.getLocationOnScreen(at)
            val ids = OrbitStyle.ROUTE_LINE_IDS.filter { m.style?.getLayer(it) != null }.toTypedArray()
            if (ids.isNotEmpty()) drawn = m.queryRenderedFeatures(RectF(0f, 0f, v.width.toFloat(), v.height.toFloat()), *ids).size
            for (p in line) {
                val s = m.projection.toScreenLocation(LatLng(p.lat, p.lon))
                val x = at[0] + s.x
                val y = at[1] + s.y
                if (x < at[0] || x > at[0] + v.width || y < at[1] || y > top) outside++
            }
        }
        val rested = frames.idle() && frames.quietMs() >= 500 && (fitAt == null || frames.lastFrameUptime() > fitAt)
        val lastCamera = camera?.let { String.format(Locale.ROOT, "%s %+.1f s after the tap", it.detail, (it.atMs - sinceMs) / 1000.0) } ?: "no camera change"
        return State(fitAt, lastCamera, drawn, rested, line.size, outside, top)
    }

    companion object {
        /** The app's view model, from the resumed activity (null when none is resumed). */
        fun viewModel(): AppViewModel? {
            val activity = Device.resumedActivity() as? androidx.activity.ComponentActivity ?: return null
            var model: AppViewModel? = null
            Device.instrumentation.runOnMainSync { model = androidx.lifecycle.ViewModelProvider(activity)[AppViewModel::class.java] }
            return model
        }
    }
}
