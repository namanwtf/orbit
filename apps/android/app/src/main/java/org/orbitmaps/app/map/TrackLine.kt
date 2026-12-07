package org.orbitmaps.app.map

import androidx.compose.ui.graphics.toArgb
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.ui.theme.DayColors
import org.orbitmaps.app.ui.theme.NightColors
import java.util.Locale

/**
 * A recorded or imported track shown as a calm line on the map, added at
 * runtime next to the route extras ([RouteExtras]) and the saved pins
 * ([SavedPins]) without touching the exported style or its layer plan: one
 * GeoJSON source and one line layer in the theme's [OrbitColors.track] colour —
 * a violet distinct from the route's blue and the destination's rose.
 *
 * The source is set through [MapController.setRuntimeSource] like the route's:
 * recorded, sent through the map gate and applied again after a style reload
 * ([install] runs on every load, before the data goes back in). Nothing
 * animates and nothing runs in the background — the source changes only when
 * the shown track does, and it is cleared while navigating and when no track is
 * shown (no layer work when the line is empty).
 */
object TrackLine {
    const val SOURCE = "orbit-track"
    const val CASING = "orbit-track-casing"
    const val LAYER = "orbit-track"

    /** The same empty collection as the other runtime sources, so a load skips re-sending it. */
    const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

    /** The theme's track colour (OrbitColors.track) as #rrggbb. */
    fun trackColor(theme: MapTheme): String = hex((if (theme == MapTheme.NIGHT) NightColors else DayColors).track.toArgb())

    private fun casingColor(theme: MapTheme): String = if (theme == MapTheme.NIGHT) "#0b0f14" else "#ffffff"

    /**
     * Adds the source and the two line layers (a soft casing under a coloured
     * line) to a freshly loaded [style] (a no-op for those already there). The
     * source starts as [EMPTY], as the controller expects, and the layer sits
     * below the saved-place pins, the destination and the puck so none is ever
     * hidden by the line.
     */
    fun install(style: Style, theme: MapTheme, @Suppress("UNUSED_PARAMETER") unused: Any? = null) {
        val added = ArrayList<String>()
        if (style.getSource(SOURCE) == null) style.addSource(GeoJsonSource(SOURCE, EMPTY)).also { added += "source $SOURCE" }
        val width = Expression.interpolate(
            Expression.exponential(1.5f), Expression.zoom(),
            Expression.stop(10, 3f), Expression.stop(15, 6f), Expression.stop(18, 12f),
        )
        val casingWidth = Expression.interpolate(
            Expression.exponential(1.5f), Expression.zoom(),
            Expression.stop(10, 5f), Expression.stop(15, 9f), Expression.stop(18, 17f),
        )
        if (style.getLayer(CASING) == null) {
            val casing = LineLayer(CASING, SOURCE).withProperties(
                PropertyFactory.lineColor(casingColor(theme)),
                PropertyFactory.lineWidth(casingWidth),
                PropertyFactory.lineOpacity(0.5f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            )
            addBelowOverlay(style, casing)
            added += "layer $CASING"
        }
        if (style.getLayer(LAYER) == null) {
            val layer = LineLayer(LAYER, SOURCE).withProperties(
                PropertyFactory.lineColor(trackColor(theme)),
                PropertyFactory.lineWidth(width),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            )
            addBelowOverlay(style, layer)
            added += "layer $LAYER"
        }
        MapTrace.record("track-line") { added.joinToString(", ").ifEmpty { "already there" } }
    }

    /** Below the saved pins / destination / puck so the line never hides them. */
    private fun addBelowOverlay(style: Style, layer: LineLayer) {
        when {
            style.getLayer(SavedPins.LAYER) != null -> style.addLayerBelow(layer, SavedPins.LAYER)
            style.getLayer("${OrbitStyle.DESTINATION}-halo") != null -> style.addLayerBelow(layer, "${OrbitStyle.DESTINATION}-halo")
            style.getLayer(OrbitStyle.PUCK) != null -> style.addLayerBelow(layer, OrbitStyle.PUCK)
            else -> style.addLayer(layer)
        }
    }

    private fun coord(p: LngLat) = String.format(Locale.ROOT, "[%.6f,%.6f]", p.lon, p.lat)

    /** A line feature for the track's points, or an empty collection for fewer than two. */
    fun line(points: List<LngLat>?): String {
        if (points == null || points.size < 2) return EMPTY
        val sb = StringBuilder(points.size * 22 + 80)
        sb.append("""{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[""")
        points.forEachIndexed { i, p -> if (i > 0) sb.append(','); sb.append(coord(p)) }
        sb.append("]}}")
        return sb.toString()
    }

    /**
     * A track in segments (no line across a gap, tracks/TrackSegments): one LineString when there is
     * one segment, else a MultiLineString of the segments with two points or more; an empty
     * collection when none has.
     */
    fun lines(segments: List<List<LngLat>>?): String {
        val drawn = segments.orEmpty().filter { it.size >= 2 }
        if (drawn.isEmpty()) return EMPTY
        if (drawn.size == 1) return line(drawn[0])
        val sb = StringBuilder(drawn.sumOf { it.size } * 22 + 80)
        sb.append("""{"type":"Feature","properties":{},"geometry":{"type":"MultiLineString","coordinates":[""")
        drawn.forEachIndexed { s, seg ->
            if (s > 0) sb.append(',')
            sb.append('[')
            seg.forEachIndexed { i, p -> if (i > 0) sb.append(','); sb.append(coord(p)) }
            sb.append(']')
        }
        sb.append("]}}")
        return sb.toString()
    }

    private fun hex(argb: Int) = String.format(Locale.ROOT, "#%06x", argb and 0xFFFFFF)
}

/** The track drawn on the map (map/TrackLine); null or fewer than two points clears it. */
fun MapController.setTrack(points: List<LngLat>?) = setRuntimeSource(TrackLine.SOURCE, TrackLine.line(points))

/** The track drawn on the map in segments (map/TrackLine.lines); null or nothing drawable clears it. */
fun MapController.setTrackSegments(segments: List<List<LngLat>>?) = setRuntimeSource(TrackLine.SOURCE, TrackLine.lines(segments))
