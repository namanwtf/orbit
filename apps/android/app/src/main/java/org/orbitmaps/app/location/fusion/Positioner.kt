package org.orbitmaps.app.location.fusion

import org.orbitmaps.app.geo.LngLat

/**
 * The positioning pipeline between a fix and the map, on top of the GPS-only
 * provider (no Play Services fused location, no extra sensors at high rates):
 *
 *  1. [StationaryDeadband]: standing still, the previous output is returned
 *     unchanged (the very same object), so nothing downstream moves or redraws;
 *  2. [RouteSnapper]: navigating, the car is drawn on the route at a position
 *     consistent with Ferrostar's own snapping, within a lateral tolerance tied
 *     to the fix accuracy (with hysteresis), or beside it on a road along it;
 *     a car judged on another road beside the route (a service road, the road
 *     under a flyover: location/roads/RoadJudge, [RouteHint.road]) is drawn on
 *     that road instead, never pulled onto the route;
 *  3. [HeadingArbiter]: course over ground → route bearing → compass → none
 *     (on foot the compass comes before the route bearing).
 *
 * How each step is tuned depends on how the user travels ([PositioningProfile]);
 * the constructor's defaults are a car's.
 *
 * Dead-reckoned fixes ([Fix.estimated], from [DeadReckoner] through the
 * location provider) go through the same pipeline and come out marked
 * [Positioned.estimated].
 *
 * One instance per stream (browsing, navigating); not thread-safe, call it
 * from one coroutine.
 */
class Positioner(
    val deadband: StationaryDeadband = StationaryDeadband(),
    val snapper: RouteSnapper = RouteSnapper(),
    val arbiter: HeadingArbiter = HeadingArbiter(),
) {
    /**
     * Ferrostar's view of the same fix, while navigating; [offRoute] the app's judgement of it (nav/RerouteShown).
     * [road]: the car is on another road beside the route (nav/ParallelRoads), at this point of it, heading
     * [roadBearing]; null on the route.
     */
    data class RouteHint(
        val snapped: LngLat?,
        val along: Double?,
        val offRoute: Boolean,
        val road: LngLat? = null,
        val roadBearing: Double? = null,
    )

    var last: Positioned? = null
        private set
    private var lastFix: Fix? = null
    private var lastRoute: RouteLine? = null

    /** Positioning would use a compass reading now (no usable course, no route bearing). */
    val wantsCompass: Boolean get() = arbiter.wantsCompass

    fun reset() {
        deadband.reset()
        snapper.reset()
        arbiter.reset()
        last = null
        lastFix = null
        lastRoute = null
    }

    fun update(fix: Fix, route: RouteLine? = null, hint: RouteHint? = null, compass: CompassReading? = null): Positioned {
        if (route !== lastRoute) {
            // A reroute: positions along the old line mean nothing on the new one. The heading carries over.
            lastRoute = route
            deadband.reset()
            snapper.reset()
            last = null
            lastFix = null
        }
        val prev = last
        // Ferrostar re-emits its state for other reasons (reroute in progress): same fix, same answer.
        if (prev != null && fix == lastFix) return prev
        lastFix = fix
        val held = deadband.update(fix)
        if (held && prev != null) {
            snapper.touch(fix.timeMs)
            val routeBearing = if (route != null && prev.snapped) prev.along?.let { route.bearingAt(it) } else null
            val h = arbiter.update(fix.timeMs, 0.0, null, null, routeBearing, compass, held = true)
            val out = if (prev.held && prev.heading == h && prev.estimated == fix.estimated) {
                prev
            } else {
                val source = if (h == null) HeadingSource.NONE else arbiter.source
                prev.copy(held = true, speedMps = 0.0, heading = h, headingSource = source, estimated = fix.estimated)
            }
            last = out
            return out
        }
        val other = hint?.road
        val snap = route?.let { snapper.snap(it, fix, hint?.snapped, hint?.along, hint?.offRoute == true || other != null) }
        // The last place the car was on the line, captured before lose() forgets it: where to look for the
        // route when a fix lands off the line but the car is still believed on the route (see [onRoute]).
        val nearAlong = snapper.lastAlong ?: hint?.along
        if (route != null && snap == null) snapper.lose()
        val heading = arbiter.update(
            fix.timeMs,
            fix.speedMps,
            fix.courseDeg,
            fix.courseAccuracyDeg,
            snap?.bearing ?: hint?.roadBearing?.takeIf { other != null },
            compass,
        )
        val out = Positioned(
            // On another road: on it. Off the line: beside the route at a steady offset (a service road),
            // on the route when still believed on it ([onRoute]), or the raw fix.
            position = snap?.point ?: other ?: snapper.beside ?: onRoute(route, fix, hint, nearAlong),
            along = snap?.along,
            heading = heading,
            headingSource = arbiter.source,
            speedMps = (fix.speedMps ?: 0.0).coerceAtLeast(0.0),
            held = false,
            estimated = fix.estimated,
            snapped = snap != null,
        )
        last = out
        return out
    }

    /**
     * Where to draw a fix that lies off the route line while the car is still believed to be *on* the
     * route: not flagged off-route (Ferrostar and nav/OffRouteJudge agree it is on the route), judged on
     * no road beside it (nav/ParallelRoads gave no [RouteHint.road]), and with no steady service-road
     * offset ([RouteSnapper.beside]). Such a fix is noise around the route — a single multipath spike, or
     * the steady 10–20 m sideways bias of a street canyon — not the car on another road. Showing the raw
     * fix there flings the car onto a road alongside the route and, under a persistent bias, strands it
     * there: the lateral hysteresis never lets it back ([RouteSnapper.RETURN_M]). Drawing it on the route,
     * near where it last was, keeps it on the road it is really on until the road matcher (which decides
     * exits, service roads and flyovers) actually places it elsewhere — the *decisions* are unchanged,
     * only the displayed point is steadied.
     *
     * A fix farther than [ON_ROUTE_MAX_M] from the route is clearly somewhere else (a gross GPS glitch):
     * it is shown as it is rather than pretended onto the route. Off the route, or with no route at all,
     * the raw fix is always shown.
     */
    private fun onRoute(route: RouteLine?, fix: Fix, hint: RouteHint?, nearAlong: Double?): LngLat {
        if (route == null || hint?.offRoute == true) return fix.position
        val p = route.project(fix.position, nearAlong) ?: return fix.position
        return if (p.offsetM > ON_ROUTE_MAX_M) fix.position else p.point
    }

    companion object {
        /**
         * The greatest distance from the route at which a fix off the line, with the car still believed on
         * the route, is drawn *on* the route rather than where it lies (see [onRoute]). Comfortably past the
         * widest snap tolerance (`RouteSnapper.toleranceM`, 80 m) and any realistic parallel road or
         * multipath spike, so those are steadied, while a gross glitch far beyond it still shows as it is.
         */
        const val ON_ROUTE_MAX_M = 120.0
    }
}
