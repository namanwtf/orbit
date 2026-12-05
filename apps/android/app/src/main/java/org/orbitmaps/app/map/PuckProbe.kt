package org.orbitmaps.app.map

import android.graphics.PointF
import android.os.SystemClock
import android.util.Log
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.orbitmaps.app.geo.LngLat
import java.util.Locale

/** QA-only probe (never merged): logs where the drive car is drawn vs where its position projects, per map frame. */
object PuckProbe {
    @Volatile var on = false
    @Volatile var following = false

    /** Back to following, as the Re-center button does (set by MainScreen). */
    @Volatile var recenter: (() -> Unit)? = null

    /** Where the Compose car overlay is drawn (map view px), null when not drawn. */
    @Volatile var overlay: PointF? = null

    /** The shown position (nav HUD / free drive). */
    @Volatile var shown: LngLat? = null

    /** The map puck feature (position, kind). */
    @Volatile var mapPuck: LngLat? = null
    @Volatile var mapPuckKind: String = "none"

    fun log(msg: String) {
        if (on) Log.i("PuckProbe", "t=${SystemClock.uptimeMillis()} $msg")
    }

    private fun p(m: MapLibreMap, l: LngLat?): String {
        l ?: return "-"
        val s = m.projection.toScreenLocation(LatLng(l.lat, l.lon))
        return String.format(Locale.ROOT, "%.0f,%.0f", s.x, s.y)
    }

    fun frame(m: MapLibreMap, what: String) {
        if (!on) return
        val c = m.cameraPosition
        val tgt = c.target?.let { LngLat(it.longitude, it.latitude) }
        val o = overlay
        log(
            String.format(
                Locale.ROOT,
                "%s fol=%s ovl=%s shown@%s mapPuck(%s)@%s tgt@%s b=%.1f p=%.1f z=%.2f",
                what, following, o?.let { String.format(Locale.ROOT, "%.0f,%.0f", it.x, it.y) } ?: "-",
                p(m, shown), mapPuckKind, p(m, mapPuck), p(m, tgt), c.bearing, c.tilt, c.zoom,
            ),
        )
    }
}
