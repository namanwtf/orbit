package org.orbitmaps.app.lanes

import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.guidance.CountryLocator
import org.orbitmaps.app.nav.RouteInfo
import org.orbitmaps.app.packs.RegionPack

/**
 * The lane view of one navigated route: Orbit's map counterpart of the turn
 * card's lane strip (Amap's lane-level view, from open data only). Built once
 * per route and reroute; per GPS fix only [select] runs (a short scan of the
 * maneuver positions), and the GeoJSON for a maneuver is computed when that
 * maneuver becomes the one shown, never per frame.
 *
 * The map visuals are decorative: the turn card's lane strip and the spoken
 * guidance say the same and stay the accessible source (MapLibre's map is
 * not read by TalkBack).
 */
class LaneView(
    val route: RouteInfo,
    extras: RouteExtras?,
    private val regions: List<RegionPack> = emptyList(),
    /** Lanes a car may not use (the pack's `lane_closed` rows): a red ✕, never in the route colour. */
    closures: LaneClosures = LaneClosures.NONE,
) {
    val maneuvers: List<ManeuverLanes?> = runCatching {
        RouteLanes.build(route.route, route.cum, extras).map { m ->
            if (m == null || m.mode != LaneMode.LANES || closures.isEmpty) m else m.copy(lanes = closures.apply(m.step, m.lanes))
        }
    }.getOrDefault(emptyList())

    /** Line metres of each step's maneuver (null steps included), for [select]. */
    private val alongs: DoubleArray = RouteLanes.maneuverAlongs(route.route, route.cum)
    private val country: String? = extras?.country
    private var cachedKey: String? = null
    private var cached: String = LaneGeoJson.EMPTY

    /**
     * The step whose maneuver the lane view shows at [travelled] line metres:
     * the next maneuver ahead, once it is within [SHOW_FAST_M] (motorway-like)
     * or [SHOW_URBAN_M]; -1 when it has no lane data or is further.
     */
    fun select(travelled: Double): Int {
        var i = 0
        while (i < alongs.size && alongs[i] <= travelled + PASSED_M) i++
        if (i >= alongs.size) return -1
        val m = maneuvers.getOrNull(i) ?: return -1
        val window = if (m.fast) SHOW_FAST_M else SHOW_URBAN_M
        return if (m.along - travelled <= window) i else -1
    }

    /** GeoJSON for the lane source: maneuver [step] drawn as [drawing] says, or empty. */
    fun geoJson(step: Int, drawing: LaneDrawing): String {
        val m = maneuvers.getOrNull(step) ?: return LaneGeoJson.EMPTY
        val key = "$step|$drawing"
        if (key == cachedKey) return cached
        val cc = drawing.country ?: country ?: CountryLocator.resolve(null, pointAlong(route.line, route.cum, m.along).first, regions)
        val json = runCatching { LaneGeoJson.of(LaneGeometry.build(m, route.line, route.cum, drawing.copy(country = cc))) }.getOrDefault(LaneGeoJson.EMPTY)
        cachedKey = key
        cached = json
        return json
    }

    companion object {
        /** The lane view appears this far before a motorway-like maneuver / another one. */
        const val SHOW_FAST_M = 1_200.0
        const val SHOW_URBAN_M = 500.0

        /** A maneuver this close behind is passed. */
        const val PASSED_M = 5.0

        fun of(route: RouteInfo, regions: List<RegionPack> = emptyList(), closures: LaneClosures = LaneClosures.NONE): LaneView =
            LaneView(route, RouteExtras.of(route.route), regions, closures)
    }
}
