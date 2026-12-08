package org.orbitmaps.app.e2e

import android.graphics.RectF
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.geo.projectOnLine
import org.orbitmaps.app.map.OrbitStyle
import org.orbitmaps.app.map.RouteExtras
import org.orbitmaps.app.map.RouteTrail
import java.util.Locale

/**
 * What the map really draws for the route being navigated, read back from
 * MapLibre (not from the app's own bookkeeping): the route source's
 * geometry ([GeoJsonSource.querySourceFeatures] over the loaded tiles), the
 * driven part's (GreyOnMap: the cells its layers draw), and the route's line layers rendered around a point of the
 * screen ([org.maplibre.android.maps.MapLibreMap.queryRenderedFeatures]).
 *
 * After a reroute the route source must hold the new route and nothing of
 * the old one, the driven part must not cover the new route beyond where the
 * car is, and the line must be rendered where the car drives it.
 */
class RouteOnMap(private val frames: MapFrames) {
    data class Sample(
        /** Coordinates of the route source's features in the loaded tiles. */
        val points: Int,
        /** ...within [ON_M] of the new route. */
        val onNew: Int,
        /** ...farther than [APART_M] from the new route and within [ON_M] of the old one: the old route still drawn. */
        val oldOnly: Int,
        /** The farthest along the new route (m) of a driven-part coordinate on it; 0 for none. */
        val drivenAlongNewM: Double,
        /** Driven-part coordinates in the loaded tiles. */
        val drivenPoints: Int,
        /** Coordinates of the dotted link from the car to the route (nav/RouteLink) in the loaded tiles. */
        val linkPoints: Int,
        /** Route line features rendered within [NEAR_PX] of the car on screen (-1: the car is not on screen). */
        val renderedNearCar: Int,
        /** Route line features rendered on the whole map. */
        val rendered: Int,
    ) {
        /** The source holds the new route and nothing of the old. */
        val newRouteDrawn: Boolean get() = onNew > 0 && oldOnly == 0

        /** The route is rendered around the car, or the dotted link from the car to it is drawn. */
        val reachesCar: Boolean get() = renderedNearCar > 0 || linkPoints > 0

        /** None of the new route is grey as driven past [progressM] (the car's progress on it) + [DRIVEN_SLACK_M]. */
        fun drivenUpTo(progressM: Double): Boolean = drivenAlongNewM <= progressM.coerceAtLeast(0.0) + DRIVEN_SLACK_M

        fun describe(): String = String.format(
            Locale.ROOT,
            "route source %d points (%d on the new route, %d only on the old), driven part %d points (to %.0f m along the new route), link %d points, %d route features rendered (%d within %.0f px of the car)",
            points, onNew, oldOnly, drivenPoints, drivenAlongNewM, linkPoints, rendered, renderedNearCar, NEAR_PX,
        )
    }

    /**
     * Reads the map now (on the main thread). [newLine] the route being navigated, [oldLine] the one it replaced, [car] the car as drawn;
     * [trail] the cells of the route being navigated, for where the grey ends in the car's cell (GreyOnMap).
     */
    fun sample(newLine: List<LngLat>, oldLine: List<LngLat>, car: LngLat?, trail: RouteTrail? = null): Sample? {
        var out: Sample? = null
        Device.instrumentation.runOnMainSync {
            val m = frames.map ?: return@runOnMainSync
            val style = m.style ?: return@runOnMainSync
            val route = style.getSourceAs<GeoJsonSource>(OrbitStyle.ROUTE)?.querySourceFeatures(null).orEmpty().flatMap(::coordinates)
            // The cells drawn grey whole, and the end of the grey in the car's cell (map/TrailLayers).
            val greyEnd = trail?.let { GreyOnMap.end(style, it) }?.takeIf { it > 0 && newLine.size >= 2 }
            val driven = GreyOnMap.doneCoordinates(style) + listOfNotNull(greyEnd?.let { pointAlong(newLine, cumulative(newLine), it).first })
            val lines = lines(route, driven, newLine, oldLine)
            val link = style.getSourceAs<GeoJsonSource>(RouteExtras.ROUTE_LINK)?.querySourceFeatures(null).orEmpty().flatMap(::coordinates)
            val ids = OrbitStyle.ROUTE_LINE_IDS.filter { style.getLayer(it) != null }.toTypedArray()
            val v = frames.view
            val rendered = if (ids.isEmpty()) 0 else m.queryRenderedFeatures(RectF(0f, 0f, v.width.toFloat(), v.height.toFloat()), *ids).size
            val near = car?.let { c ->
                val s = m.projection.toScreenLocation(LatLng(c.lat, c.lon))
                if (s.x < 0 || s.y < 0 || s.x > v.width || s.y > v.height || ids.isEmpty()) {
                    -1
                } else {
                    m.queryRenderedFeatures(RectF(s.x - NEAR_PX, s.y - NEAR_PX, s.x + NEAR_PX, s.y + NEAR_PX), *ids).size
                }
            } ?: -1
            out = Sample(lines.points, lines.onNew, lines.oldOnly, lines.drivenAlongNewM, lines.drivenPoints, link.size, near, rendered)
        }
        return out
    }

    private fun coordinates(f: Feature): List<LngLat> = when (val g = f.geometry()) {
        is LineString -> g.coordinates().map { LngLat(it.longitude(), it.latitude()) }
        is MultiLineString -> g.coordinates().flatten().map { LngLat(it.longitude(), it.latitude()) }
        else -> emptyList()
    }

    /** [Sample]'s geometry part: what the route source and the driven part hold, against the new and old routes. */
    data class Lines(val points: Int, val onNew: Int, val oldOnly: Int, val drivenPoints: Int, val drivenAlongNewM: Double)

    companion object {
        /**
         * Classifies the coordinates MapLibre holds for the route source ([route]) and the driven
         * part ([driven]) against the route being navigated ([newLine]) and the one it replaced
         * ([oldLine], empty for none). Pure: unit-tested in RouteOnMapTest.
         */
        fun lines(route: List<LngLat>, driven: List<LngLat>, newLine: List<LngLat>, oldLine: List<LngLat>): Lines {
            if (newLine.size < 2) return Lines(route.size, 0, 0, driven.size, 0.0)
            val newCum = cumulative(newLine)
            val oldCum = if (oldLine.size >= 2) cumulative(oldLine) else null
            var onNew = 0
            var oldOnly = 0
            for (p in route) {
                val dNew = projectOnLine(newLine, newCum, p).first
                if (dNew <= ON_M) onNew++
                if (dNew > APART_M && oldCum != null && projectOnLine(oldLine, oldCum, p).first <= ON_M) oldOnly++
            }
            var drivenAlong = 0.0
            for (p in driven) {
                val (d, along) = projectOnLine(newLine, newCum, p)
                if (d <= ON_M) drivenAlong = maxOf(drivenAlong, along)
            }
            return Lines(route.size, onNew, oldOnly, driven.size, drivenAlong)
        }

        /** A source coordinate this close to a line lies on it (tile quantisation and clipping stay well within). */
        const val ON_M = 6.0

        /** ...and this far from the new route it is none of it. */
        const val APART_M = 25.0

        /** The driven part may lead the car's progress by this much (the grey ends at the car; the car's fix may lag what is drawn). */
        const val DRIVEN_SLACK_M = 30.0

        /** Around the car on screen, in px. */
        const val NEAR_PX = 60f
    }
}
