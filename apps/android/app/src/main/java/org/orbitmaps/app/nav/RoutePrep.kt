package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.ui.ModeTags
import org.orbitmaps.app.ui.RouteStats
import uniffi.ferrostar.Route

/**
 * Everything the route sheet and the map need from the routes of one
 * request, worked out before they are shown: the route models ([RouteInfo]:
 * geometry, cumulative metres, speed runs from every annotated segment, the
 * motorway profile), the map's GeoJSON text of each line (by level:
 * ground, bridge, tunnel; the see-through line) and its colour stops, and the option
 * cards' times, distances and tags.
 *
 * For a long route this is real work (a 125 km route has thousands of
 * points and annotated segments: hundreds of milliseconds on a desktop JVM,
 * seconds on a phone), so the view model runs [prepare] on
 * `Dispatchers.Default` and only puts the result in its state. Nothing in
 * composition or on the main thread builds a [RouteInfo] for the route sheet.
 */
object RoutePrep {
    /** The routes of one request, ready to show. */
    class Prepared(val routes: List<RouteInfo>, val stats: List<RouteStats>, val tags: List<List<String>>)

    /** At most this many options are shown. */
    const val MAX_OPTIONS = 3

    /** Builds the first [MAX_OPTIONS] of [routes] for [mode]. Blocking CPU work: call off the main thread. */
    fun prepare(routes: List<Route>, mode: TravelMode, stops: List<LngLat> = emptyList()): Prepared {
        val infos = routes.take(MAX_OPTIONS).mapIndexed { i, r -> RouteInfo(r, i, mode, stops) }
        for (info in infos) warm(info)
        val stats = infos.map { RouteStats(it.duration, it.length) }
        return Prepared(infos, stats, ModeTags.tags(mode, stats))
    }

    /** One route ([RouteInfo] plus the lazily built parts the map and the HUD read), off the main thread. */
    fun single(route: Route, index: Int, mode: TravelMode, stops: List<LngLat> = emptyList()): RouteInfo = RouteInfo(route, index, mode, stops).also(::warm)

    /**
     * [info] built again on the extras its route has now (its trace landed: an alternative traced
     * once chosen), the map data drawn on them ready as in [prepare]. Blocking: off the main thread.
     */
    fun refreshed(info: RouteInfo): RouteInfo = info.withNewExtras().also(::warm)

    /** Builds the lazily built parts now, so the main thread only reads them. */
    private fun warm(info: RouteInfo) {
        info.levelsGeoJson
        info.xrayGeoJson
        info.trailGeoJson
        info.colorStops
        info.alternateFeatures
        info.highway
        if (info.stops.isNotEmpty()) info.legs
    }
}
