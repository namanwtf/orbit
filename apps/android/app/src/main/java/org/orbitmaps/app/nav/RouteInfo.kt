package org.orbitmaps.app.nav

import org.json.JSONObject
import org.orbitmaps.app.features.HighwayProfile
import org.orbitmaps.app.features.SpeedPiece
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.lanes.RoadRun
import org.orbitmaps.app.lanes.RoadRuns
import org.orbitmaps.app.lanes.RouteExtras
import org.orbitmaps.app.map.GeoJsonText
import org.orbitmaps.app.map.LevelRun
import org.orbitmaps.app.map.RouteLevels
import org.orbitmaps.app.map.RouteSmoothing
import org.orbitmaps.app.map.RouteTrail
import org.orbitmaps.app.stops.RouteLegs
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.Route

/**
 * A stretch of route with one expected speed (km/h): the posted limit if tagged, else the road's typical speed.
 * [fixedColor] replaces the speed colour (walking and cycling routes are drawn in one plain colour).
 */
data class SpeedRun(val start: Double, val end: Double, val kmh: Double, val fixedColor: Long? = null) {
    val color: Long get() = fixedColor ?: colorFor(kmh)

    companion object {
        // Same thresholds and colors as apps/web/src/nav/roadColors.ts. Orbit has no
        // live traffic: colors show the *expected* free-flow speed and are labelled so.
        // A calmer, deeper ramp (green → amber → orange) than the old neon Tailwind-500
        // set: lower saturation and brightness read as premium on the dark map, the four
        // speed steps stay distinct, and the hue meaning is unchanged.
        const val FAST = 0xFF35A46B // free-flow ≥60: deep emerald (was neon 0xFF22C55E)
        const val GOOD = 0xFF8FB84B // 40–60: calm pear-green (was neon lime 0xFF84CC16)
        const val SLOW = 0xFFD8A33A // 25–40: muted gold (was 0xFFEAB308)
        const val CRAWL = 0xFFDD7C3C // <25: warm orange (was 0xFFF97316)

        /** Walking and cycling routes: the position blue, since motor-traffic speeds say nothing there. */
        const val PLAIN = 0xFF3B82F6

        fun colorFor(kmh: Double): Long = when {
            kmh >= 60 -> FAST
            kmh >= 40 -> GOOD
            kmh >= 25 -> SLOW
            else -> CRAWL
        }
    }
}

/**
 * What the UI needs from a Ferrostar route, computed once per route.
 * [mode] is the travel mode it was routed for (and is kept across reroutes).
 */
class RouteInfo(
    val route: Route,
    val index: Int,
    val mode: TravelMode = TravelMode.DEFAULT,
    /** The stops this route was asked to pass, in order, before its destination (none for a plain trip). */
    val stops: List<LngLat> = emptyList(),
) {
    val line: List<LngLat> = route.geometry.map { LngLat(it.lng, it.lat) }
    val cum: DoubleArray = cumulative(line)
    /** Ferrostar's (Valhalla's) route length: the metres of its progress, remaining distance and step distances. */
    val length: Double = route.distance.takeIf { it > 0 } ?: cum.lastOrNull() ?: 0.0

    /**
     * Length of [line] in its own metres ([cum]): the units of `HudState.travelled`, the
     * camera, route snapping and the road features along the route. Within a fraction of
     * a percent of [length], but not equal to it (Valhalla rounds, the geometry is a polyline).
     */
    val lineLength: Double = cum.lastOrNull()?.takeIf { it > 0 } ?: length

    /** Metres of Ferrostar's progress along the route (as [length]) in [line]'s metres. */
    fun toLineMetres(routeM: Double): Double = if (length > 0) routeM * lineLength / length else routeM

    /** Metres along [line] in Ferrostar's metres (as [length]: speed runs, distances remaining). */
    fun toRouteMetres(lineM: Double): Double = if (lineLength > 0) lineM * length / lineLength else lineM
    val duration: Double = route.steps.sumOf { it.duration }

    /** Sharp bends before the maneuvers ([RouteBends]), found here, once per route, so a fix only looks them up. */
    val bends: RouteBends = RouteBends.of(route)

    /** Traffic keeps left on this route (the first step that says), null when no step does: which side oncoming traffic is on. */
    val leftHandTraffic: Boolean? = route.steps.firstNotNullOfOrNull { it.drivingSide }?.let { it == DrivingSide.LEFT }
    /**
     * Speed runs (merged by color) bottom→top for the trip rail and the route line. On foot and by bike
     * one plain run: the annotation speeds are the walking or cycling pace, which would read as a jam.
     */
    val runs: List<SpeedRun>

    /** The route's expected speeds piece by piece (Ferrostar's metres), before [runs] merges them by colour. */
    private val pieces: List<SpeedRun>

    init {
        if (mode.colorsBySpeed) {
            pieces = speedPieces(route, length)
            runs = mergeRuns(pieces)
        } else {
            pieces = emptyList()
            runs = plainRun(length, duration)
        }
    }

    /**
     * The route cut into stretches of one expected speed, for the adaptive ETA ([AdaptiveEta]): the
     * finely annotated pieces for a motor mode, one whole-route stretch at the average pace otherwise.
     * Each stretch's length is in Ferrostar's metres (as [length]); only the proportion matters to the
     * ETA scale.
     */
    fun etaSegments(): List<AdaptiveEta.Segment> {
        val source = pieces.ifEmpty { runs }
        return source.map { AdaptiveEta.Segment(it.end - it.start, it.kmh) }
    }

    /**
     * The route's duration bent toward how [profile]'s rider drives these road classes
     * ([AdaptiveEta.scaledDurationS]); exactly [duration] for a cold profile, so the preview is the
     * router's own time until the rider's pace is known.
     */
    fun adaptiveDurationS(profile: RiderSpeedProfile): Double = AdaptiveEta.scaledDurationS(duration, mode, etaSegments(), profile)

    /** The expected speed (km/h) of the road [routeM] metres along the route (Ferrostar's metres); the route's average where nothing covers it. */
    fun expectedKmhAt(routeM: Double): Double {
        val source = pieces.ifEmpty { runs }
        val hit = source.firstOrNull { routeM >= it.start && routeM < it.end } ?: source.lastOrNull()
        return hit?.kmh ?: if (length > 0 && duration > 0) length / duration * 3.6 else 0.0
    }

    /**
     * Where the route runs on a motorway or expressway (highway panel), in
     * [line]'s metres. Built on first use, once per route; empty on foot and
     * by bike.
     */
    val highway: HighwayProfile by lazy {
        if (pieces.isEmpty()) {
            HighwayProfile.EMPTY
        } else {
            HighwayProfile.build(pieces.map { SpeedPiece(toLineMetres(it.start), toLineMetres(it.end), it.kmh) }, exits().map(::toLineMetres))
        }
    }

    /** Ferrostar metres of the maneuvers that leave the road the route is on (HighwayProfile.LEAVES). */
    private fun exits(): List<Double> {
        val out = ArrayList<Double>()
        var at = 0.0
        for (step in route.steps) {
            at += step.distance
            // A step's banner describes the maneuver at its end.
            val type = step.visualInstructions.firstOrNull()?.primaryContent?.maneuverType ?: continue
            if (Maneuver.typeName(type) in HighwayProfile.LEAVES) out.add(at.coerceAtMost(length))
        }
        return out
    }

    /**
     * The route line with its corners rounded for drawing (map/RouteSmoothing):
     * every route-derived line the map draws — the ribbon ([levelsGeoJson]), the
     * see-through line ([xrayGeoJson]), the alternatives ([alternateFeatures]),
     * the driven part ([trailGeoJson]) and the turn arrows
     * (map/TurnArrowRoute) — is built from this, so a gentle road curve reads as
     * a smooth curve instead of straight segments joined at visible kinks.
     * Built once per route, with the rest of its GeoJSON, off the main thread
     * ([org.orbitmaps.app.nav.RoutePrep]); nothing here runs per frame.
     *
     * Navigation keeps [line] and [cum] for snapping, progress and the camera;
     * only the drawn geometry is smoothed. [displayCum] carries [line]'s metre
     * at every original vertex and the same total length, so the level runs,
     * speed colours and clipped stretches land in the same places as on [line].
     */
    private val display: RouteSmoothing.Result by lazy { RouteSmoothing.smooth(line, cum) }
    val displayLine: List<LngLat> get() = display.line
    val displayCum: DoubleArray get() = display.cum

    /** The route line as one plain GeoJSON feature (the map draws [levelsGeoJson] instead). */
    val lineGeoJson: String by lazy { GeoJsonText.lineFeature(displayLine) }

    /**
     * Where the route runs on the ground, over bridges and in tunnels, in
     * [line]'s metres (map/RouteLevels), from the bridges and tunnels its
     * on-device trace found ([RouteExtras.brunnels]); one raised run (drawn
     * over everything, as before) when they are not known.
     */
    val levels: List<LevelRun> by lazy { RouteLevels.runs(RouteExtras.of(route)?.brunnels, cum) }

    /** The roads along the route from its on-device trace, when it matched [line] point for point. */
    private val roads: RoadRuns? by lazy { RouteExtras.of(route)?.roads?.takeIf { it.lastIndex == line.size - 1 } }

    /**
     * The road (Valhalla's class, use and road density) [lineM] metres along
     * [line], for the estimated speed limit; null when the route has no
     * on-device trace (online routes) or nothing covers that point.
     */
    fun roadAt(lineM: Double): RoadRun? {
        val r = roads ?: return null
        if (cum.size < 2) return null
        return r.at(RoadRuns.segmentAt(cum, lineM))
    }

    /**
     * The route's speed colours as gradient stops along [line] (0…1, as the
     * map's `line-progress`): the whole line's line gradient
     * (map/MapController) and its coloured pieces ([levelsGeoJson]) use the
     * same stops, so a bridge drawn over the whole line has its colours.
     */
    val colorStops: List<RouteLevels.ColorStop> by lazy { RouteLevels.colorStops(runs, length) }

    /** The speed colour (0xRRGGBB) [m] metres along [line]. */
    private fun colorAtLine(m: Double): Int = RouteLevels.colorAt(colorStops, if (lineLength > 0) m / lineLength else 0.0)

    /**
     * The route as the map's route source (map/MapController.setRoutes): the
     * whole line, and the stretches drawn on their own level with their
     * coloured pieces (map/RouteLevels.routeGeoJson). Built once per route,
     * with it, off the main thread ([RoutePrep]).
     */
    val levelsGeoJson: String by lazy { RouteLevels.routeGeoJson(displayLine, displayCum, levels, ::colorAtLine) }

    /** The see-through line's source (map/RouteLevels.xrayGeoJson); built once, like [levelsGeoJson]. */
    val xrayGeoJson: String by lazy { RouteLevels.xrayGeoJson(displayLine, displayCum, levels, ::colorAtLine) }

    /** This route drawn as an alternative (a grey line per level), as GeoJSON features; built once, like [levelsGeoJson]. */
    val alternateFeatures: String by lazy { RouteLevels.alternateFeatures(displayLine, displayCum, levels) }

    /**
     * The route cut into cells for the driven part and the see-through line (map/RouteTrail), so
     * the map splits both under the car; built once, like [levelsGeoJson].
     */
    val trail: RouteTrail by lazy { RouteTrail.of(cum, levels, ::colorAtLine) }

    /** The driven part's source: every cell, drawn grey as the car passes it (map/TrailLayers); built once. */
    val trailGeoJson: String by lazy { RouteTrail.geoJson(displayLine, displayCum, trail) }

    /** Where each leg (stop to stop) ends along this route, with the time to get there (stops/RouteLegs). */
    val legs: RouteLegs by lazy { RouteLegs.of(route, line, cum, length, stops, ::toRouteMetres) }

    /**
     * The route's elevation profile for the preview chart (ui/ElevationChart),
     * from the on-device trace's elevation ([RouteExtras.elevation]); null when
     * the routing tiles carry no elevation (every pack today, see
     * [ElevationProfile.TODO_DEM_SOURCE]) or the route is as good as flat. Built
     * once per route.
     */
    val elevation: ElevationProfile? by lazy {
        RouteExtras.of(route)?.elevation?.let { ElevationProfile.fromInterval(RouteExtras.ELEVATION_INTERVAL_M.toDouble(), it.toList()) }
    }

    /** Main roads of the route, for the options card ("via A10, S100"). */
    val via: String = route.steps
        .filter { it.distance > 800 && !it.roadName.isNullOrBlank() }
        .sortedByDescending { it.distance }
        .mapNotNull { it.roadName }
        .distinct()
        .take(2)
        .joinToString(", ")

    companion object {
        /** One run over the whole route at its average speed, in [SpeedRun.PLAIN]. */
        fun plainRun(length: Double, duration: Double): List<SpeedRun> =
            if (length <= 0) emptyList() else listOf(SpeedRun(0.0, length, if (duration > 0) length / duration * 3.6 else 5.0, SpeedRun.PLAIN))

        fun buildRuns(route: Route, length: Double): List<SpeedRun> = mergeRuns(speedPieces(route, length))

        /** One piece per annotated segment (per step where there are no annotations), stretched onto [length]. */
        fun speedPieces(route: Route, length: Double): List<SpeedRun> {
            val pieces = ArrayList<SpeedRun>()
            var at = 0.0
            for (step in route.steps) {
                val ann = step.annotations
                if (ann.isNullOrEmpty()) {
                    val kmh = if (step.duration > 0) step.distance / step.duration * 3.6 else 30.0
                    if (step.distance > 0) pieces.add(SpeedRun(at, at + step.distance, kmh))
                    at += step.distance
                    continue
                }
                for (a in ann) {
                    val o = runCatching { JSONObject(a) }.getOrNull() ?: continue
                    val d = o.optDouble("distance", 0.0).takeIf { it.isFinite() } ?: 0.0
                    if (d <= 0) continue
                    pieces.add(SpeedRun(at, at + d, expectedKmh(o)))
                    at += d
                }
            }
            // Annotation distances are rounded; stretch the pieces onto the real length.
            if (pieces.isNotEmpty() && at > 0 && length > 0) {
                val k = length / at
                return pieces.map { SpeedRun(it.start * k, it.end * k, it.kmh) }
            }
            return pieces
        }

        /** Neighbouring pieces of one colour become one run (with the first piece's speed). */
        fun mergeRuns(pieces: List<SpeedRun>): List<SpeedRun> {
            val runs = ArrayList<SpeedRun>()
            for (p in pieces) add(runs, p.start, p.end, p.kmh)
            return runs
        }

        /** Expected speed of one annotated segment: posted limit (converted to km/h) or Valhalla's speed. */
        fun expectedKmh(o: JSONObject): Double {
            val max = o.optJSONObject("maxspeed")
            if (max != null && max.has("speed")) {
                val v = max.optDouble("speed")
                if (v.isFinite() && v > 0) return if (max.optString("unit") == "mph") v * 1.609344 else v
            }
            val mps = o.optDouble("speed", Double.NaN)
            return if (mps.isFinite()) mps * 3.6 else 30.0
        }

        private fun add(runs: MutableList<SpeedRun>, start: Double, end: Double, kmh: Double) {
            val last = runs.lastOrNull()
            if (last != null && last.color == SpeedRun.colorFor(kmh)) {
                runs[runs.size - 1] = last.copy(end = end)
            } else {
                runs.add(SpeedRun(start, end, kmh))
            }
        }

        /** Comparison tags for 2–3 route options: Recommended (Valhalla's first), Fastest, Shortest. */
        fun tags(routes: List<RouteInfo>): List<List<String>> {
            val tags = routes.map { mutableListOf<String>() }
            if (routes.size < 2) return tags
            tags[0].add("Recommended")
            fun best(f: (RouteInfo) -> Double): Int {
                val v = routes.map(f)
                val min = v.min()
                return if (v.count { it == min } == 1) v.indexOf(min) else -1
            }
            best { it.duration }.takeIf { it >= 0 }?.let { tags[it].add("Fastest") }
            best { it.length }.takeIf { it >= 0 }?.let { tags[it].add("Shortest") }
            return tags
        }
    }
}
