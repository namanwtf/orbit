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
    /** Ferrostar's view of the same fix, while navigating; [offRoute] the app's judgement of it (nav/RerouteShown). */
    data class RouteHint(val snapped: LngLat?, val along: Double?, val offRoute: Boolean)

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
        val snap = route?.let { snapper.snap(it, fix, hint?.snapped, hint?.along, hint?.offRoute == true) }
        if (route != null && snap == null) snapper.lose()
        val heading = arbiter.update(
            fix.timeMs,
            fix.speedMps,
            fix.courseDeg,
            fix.courseAccuracyDeg,
            snap?.bearing,
            compass,
        )
        val out = Positioned(
            // Off the line: beside the route at a steady offset (a service road), or the fix as it is.
            position = snap?.point ?: snapper.beside ?: fix.position,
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
}
