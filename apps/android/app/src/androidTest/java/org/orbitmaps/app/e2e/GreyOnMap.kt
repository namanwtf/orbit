package org.orbitmaps.app.e2e

import org.json.JSONArray
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.map.RouteExtras
import org.orbitmaps.app.map.RouteTrail
import org.orbitmaps.app.map.TrailLayers
import org.orbitmaps.app.map.TrailPlan

/**
 * The driven (grey) part of the route as MapLibre's layers draw it (map/TrailLayers), read back
 * from the style, not from the app's bookkeeping: the cells the driven layers' filters keep (over
 * the loaded tiles), and how far the slot layers' line gradients grey the car's cell. Main thread.
 */
object GreyOnMap {
    /** Coordinates of the cells the driven layers draw grey whole (their filters as the style holds them). */
    fun doneCoordinates(style: Style): List<LngLat> {
        val source = style.getSourceAs<GeoJsonSource>(RouteExtras.TRAVELLED) ?: return emptyList()
        return TrailLayers.LEVELS.flatMap { level ->
            val filter = style.getLayerAs<LineLayer>(TrailLayers.done(level))?.filter ?: return@flatMap emptyList()
            source.querySourceFeatures(filter).flatMap { f ->
                when (val g = f.geometry()) {
                    is LineString -> g.coordinates().map { LngLat(it.longitude(), it.latitude()) }
                    is MultiLineString -> g.coordinates().flatten().map { LngLat(it.longitude(), it.latitude()) }
                    else -> emptyList()
                }
            }
        }
    }

    /** Where the grey ends, in metres along [trail]'s line, as the layers draw it; null when a layer cannot be read. */
    fun end(style: Style, trail: RouteTrail): Double? {
        var end = 0.0
        for (level in TrailLayers.LEVELS) {
            val filter = style.getLayerAs<LineLayer>(TrailLayers.done(level))?.filter?.toString() ?: return null
            val done = number(filter, "<")?.toInt() ?: return null
            if (done > 0) end = maxOf(end, trail.cells[minOf(done, trail.cells.size) - 1].end)
            for (s in 0 until TrailPlan.SLOTS) {
                val layer = style.getLayerAs<LineLayer>(TrailLayers.slot(level, s)) ?: return null
                val c = number(layer.filter?.toString() ?: return null, "==", RouteTrail.INDEX)?.toInt() ?: return null
                val cell = trail.cells.getOrNull(c)?.takeIf { it.level == level } ?: continue
                val f = greyFraction(layer.lineGradient?.expression?.toString() ?: return null) ?: return null
                if (f > 0) end = maxOf(end, cell.start + f * cell.length)
            }
        }
        return end
    }

    /** The number compared by [op] with `["get", key]` (or a type assertion of it) in a filter's text. */
    fun number(filter: String, op: String, key: String = RouteTrail.INDEX): Double? {
        val compact = filter.replace(" ", "")
        val get = """(?:\["[a-z-]+",)?\["get","$key"\]\]?"""
        val m = Regex("""\["${Regex.escape(op)}",$get,(-?[0-9]+(?:\.[0-9]+)?)]""").find(compact) ?: return null
        return m.groupValues[1].toDouble()
    }

    /** How much of its cell a slot's `step` gradient greys: 0 none, 1 all; null when it is not one. */
    fun greyFraction(gradient: String): Double? {
        val a = runCatching { JSONArray(gradient) }.getOrNull() ?: return null
        if (a.optString(0) != "step" || a.length() < 5) return null
        val first = alpha(a.get(2)) ?: return null
        val stop = a.optDouble(3, Double.NaN).takeIf { it.isFinite() } ?: return null
        val next = alpha(a.get(4)) ?: return null
        return when {
            first <= 0.0 -> 0.0
            next > 0.0 -> 1.0
            else -> stop
        }
    }

    /** The alpha of a colour as the style gives it back: `["rgba", r, g, b, a]` or "rgba(r, g, b, a)". */
    private fun alpha(c: Any?): Double? = when (c) {
        is JSONArray -> c.optDouble(c.length() - 1, Double.NaN).takeIf { it.isFinite() }
        is String -> Regex("""(-?[0-9.]+)\s*\)\s*$""").find(c)?.groupValues?.get(1)?.toDoubleOrNull()
        else -> null
    }
}
