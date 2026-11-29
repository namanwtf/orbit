package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.pointAlong

data class CameraPose(val center: LngLat, val bearing: Double, val zoom: Double, val pitch: Double)

/**
 * Navigation camera targets, ported from apps/web/src/nav/camera.ts:
 * heading-up along the route (looking 30 m ahead so small kinks don't wobble
 * the map), zoom set by speed, extra tilt and zoom as a maneuver gets close.
 * The map eases between successive targets, so the camera glides at the fix
 * rate instead of being driven every frame.
 *
 * The pose is a pure function of its inputs: while the stationary deadband
 * holds the car (location/fusion/StationaryDeadband), the view model keeps
 * the same [HudState], so the same pose comes out and the map does not move.
 */
object CameraModel {
    private const val LOOK_AHEAD_M = 30.0
    private const val MANEUVER_ZONE_M = 250.0

    /** The follow zoom stays inside this range after the user's bias is applied. */
    const val MIN_FOLLOW_ZOOM = 10.0
    const val MAX_FOLLOW_ZOOM = 19.0

    /** How far (zoom levels) the user may push the follow zoom off the speed-based baseline. */
    const val MAX_ZOOM_BIAS = 4.0

    fun zoomFor(speedMps: Double): Double {
        val kmh = speedMps * 3.6
        // 18 when crawling → 15.6 at highway speed.
        return 18 - ((kmh - 15) / 65).coerceIn(0.0, 1.0) * 2.4
    }

    /**
     * The zoom offset to remember when the user zooms to [userZoom] while the
     * speed-based baseline is [baseZoom]: the follow camera then keeps the
     * user's relative zoom as the baseline shifts with speed, instead of
     * snapping back. Clamped so a stray pinch cannot push the map far off.
     */
    fun zoomBias(userZoom: Double, baseZoom: Double): Double =
        (userZoom - baseZoom).coerceIn(-MAX_ZOOM_BIAS, MAX_ZOOM_BIAS)

    /** The speed-based [baseZoom] shifted by the user's [bias], kept in range. */
    fun applyZoomBias(baseZoom: Double, bias: Double): Double =
        (baseZoom + bias).coerceIn(MIN_FOLLOW_ZOOM, MAX_FOLLOW_ZOOM)

    /** @param travelled metres along [RouteInfo.line] (`HudState.travelled`). */
    fun target(route: RouteInfo, travelled: Double, speedMps: Double, distanceToManeuver: Double): CameraPose {
        val d = travelled.coerceIn(0.0, route.lineLength)
        val (here, segBearing) = pointAlong(route.line, route.cum, d)
        val heading = if (d + LOOK_AHEAD_M <= route.lineLength) {
            val (ahead, _) = pointAlong(route.line, route.cum, d + LOOK_AHEAD_M)
            if (ahead == here) segBearing else bearing(here, ahead)
        } else {
            segBearing
        }
        var zoom = zoomFor(speedMps)
        var pitch = 45.0
        if (distanceToManeuver < MANEUVER_ZONE_M) {
            val k = 1 - distanceToManeuver.coerceAtLeast(0.0) / MANEUVER_ZONE_M
            zoom += 0.7 * k
            pitch = 45 + 15 * k // tilt up to 60° approaching the turn
        }
        return CameraPose(here, heading, zoom, pitch)
    }

    /**
     * The pose for a HUD state from the positioning pipeline: on the route
     * line, as [target] (the route's look-ahead bearing); off it (a fix too
     * far from the route for its accuracy, or a deviation), centred on the
     * shown position and turned to the arbiter's heading, or kept on the
     * route's bearing when there is no trustworthy heading.
     */
    fun target(route: RouteInfo, hud: HudState, speedMps: Double): CameraPose {
        val onRoute = target(route, hud.travelled, speedMps, hud.distanceToNext)
        if (hud.onRouteLine) return onRoute
        return onRoute.copy(center = hud.position, bearing = hud.heading ?: onRoute.bearing)
    }
}
