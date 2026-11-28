package org.orbitmaps.app.ui.transit

import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.transit.TransitLegUi
import org.orbitmaps.app.transit.TransitOption
import java.util.Locale

/**
 * Draws the selected transit journey on the map: rides as solid lines in their
 * line colour (stop to stop), walking as a dotted line, boarding and alighting
 * stops as small rings. One GeoJSON source, three layers, added to the current
 * style on demand (and again after a style change).
 */
object TransitMapLayer {
    private const val SOURCE = "orbit-transit"
    private const val RIDE_CASING = "orbit-transit-ride-casing"
    private const val RIDE = "orbit-transit-ride"
    private const val WALK = "orbit-transit-walk"
    private const val STOPS = "orbit-transit-stops"

    fun show(map: MapLibreMap, option: TransitOption?, night: Boolean) {
        val json = geoJson(option)
        map.getStyle { style ->
            val source = style.getSourceAs<GeoJsonSource>(SOURCE)
            if (source != null) {
                source.setGeoJson(json)
                return@getStyle
            }
            if (option == null) return@getStyle
            style.addSource(GeoJsonSource(SOURCE, json))
            val casing = if (night) "#0B1220" else "#FFFFFF"
            style.addLayer(
                LineLayer(RIDE_CASING, SOURCE).withProperties(
                    PropertyFactory.lineColor(casing),
                    PropertyFactory.lineWidth(9f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ).withFilter(Expression.eq(Expression.get("kind"), Expression.literal("ride"))),
            )
            style.addLayer(
                LineLayer(RIDE, SOURCE).withProperties(
                    PropertyFactory.lineColor(Expression.toColor(Expression.get("color"))),
                    PropertyFactory.lineWidth(6f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ).withFilter(Expression.eq(Expression.get("kind"), Expression.literal("ride"))),
            )
            style.addLayer(
                LineLayer(WALK, SOURCE).withProperties(
                    PropertyFactory.lineColor(if (night) "#CBD5E1" else "#475569"),
                    PropertyFactory.lineWidth(4f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineDasharray(arrayOf(0.1f, 1.8f)),
                ).withFilter(Expression.eq(Expression.get("kind"), Expression.literal("walk"))),
            )
            style.addLayer(
                CircleLayer(STOPS, SOURCE).withProperties(
                    PropertyFactory.circleRadius(5f),
                    PropertyFactory.circleColor(casing),
                    PropertyFactory.circleStrokeWidth(3f),
                    PropertyFactory.circleStrokeColor(Expression.toColor(Expression.get("color"))),
                ).withFilter(Expression.eq(Expression.get("kind"), Expression.literal("stop"))),
            )
        }
    }

    /** Every point of the option, for fitting the camera. */
    fun points(option: TransitOption): List<LngLat> = option.legs.flatMap { it.line }

    fun geoJson(option: TransitOption?): String {
        if (option == null) return """{"type":"FeatureCollection","features":[]}"""
        val features = ArrayList<String>()
        for (leg in option.legs) {
            if (leg.line.size < 2) continue
            when (leg) {
                is TransitLegUi.Walk -> features.add(line(leg.line, "walk", "#64748B"))
                is TransitLegUi.Ride -> {
                    val color = hex(leg.color)
                    features.add(line(leg.line, "ride", color))
                    features.add(point(leg.line.first(), color))
                    features.add(point(leg.line.last(), color))
                }
            }
        }
        return """{"type":"FeatureCollection","features":[${features.joinToString(",")}]}"""
    }

    private fun hex(rgb: Int) = String.format(Locale.ROOT, "#%06X", rgb and 0xFFFFFF)

    private fun coord(p: LngLat) = String.format(Locale.ROOT, "[%.6f,%.6f]", p.lon, p.lat)

    private fun line(pts: List<LngLat>, kind: String, color: String) =
        """{"type":"Feature","properties":{"kind":"$kind","color":"$color"},"geometry":{"type":"LineString","coordinates":[${pts.joinToString(",", transform = ::coord)}]}}"""

    private fun point(p: LngLat, color: String) =
        """{"type":"Feature","properties":{"kind":"stop","color":"$color"},"geometry":{"type":"Point","coordinates":${coord(p)}}}"""
}
