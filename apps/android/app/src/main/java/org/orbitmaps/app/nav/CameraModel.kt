package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.pointAlong
import kotlin.math.floor
import kotlin.math.roundToInt

data class CameraPose(
    val center: LngLat,
    val bearing: Double,
    val zoom: Double,
    val pitch: Double,
    /** How far along the route line [center] is (metres), NaN off it: the follow car rides a flyover's deck there (map/RouteRibbon). */
    val along: Double = Double.NaN,
)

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

    /** How far ahead of a maneuver the camera starts to lean in and zoom up (metres). */
    const val MANEUVER_ZONE_M = 250.0

    /** The follow camera's tilt cruising between maneuvers, in degrees. */
    const val CRUISE_PITCH = 45.0

    /** The follow camera's tilt right at a maneuver, in degrees (it leans up from [CRUISE_PITCH] on the approach). */
    const val MANEUVER_PITCH = 60.0

    /** Extra zoom added right at a maneuver, on top of the speed-based [zoomFor] baseline. */
    const val MANEUVER_ZOOM_BUMP = 0.7

    /**
     * How far into the maneuver approach the camera is: 0 while still [MANEUVER_ZONE_M] or more away
     * (or with no maneuver ahead, [distanceToManeuver] NaN), easing linearly to 1 at the maneuver, so
     * the lean-in and zoom-up grow steadily as the turn nears and the map eases between the per-fix
     * targets. A pure function of the distance alone — no per-frame work, computed once per GPS fix in
     * [target] — so it churns no faster than the fixes and inherits the drive's gates: battery saver
     * lays the whole pose flat ([flat]) and "Remove animations" moves the camera once per fix
     * (ui/GlideGate), so neither the lean nor its easing adds any idle-frame cost (docs/battery.md).
     */
    fun maneuverApproach(distanceToManeuver: Double): Double {
        // `!(d < zone)` holds for NaN too, so no maneuver ahead means no lean (as the old inline guard did).
        if (!(distanceToManeuver < MANEUVER_ZONE_M)) return 0.0
        return 1 - distanceToManeuver.coerceAtLeast(0.0) / MANEUVER_ZONE_M
    }

    /** The follow zoom stays inside this range after the user's bias is applied. */
    const val MIN_FOLLOW_ZOOM = 10.0
    const val MAX_FOLLOW_ZOOM = 19.0

    /** How far (zoom levels) the user may push the follow zoom off the speed-based baseline. */
    const val MAX_ZOOM_BIAS = 4.0

    /**
     * Speed is rounded to this width (m/s ≈ 9 km/h) before the follow zoom is
     * computed, so the zoom is a step function of speed: it holds steady while
     * the speed wanders inside a bucket and only shifts when the driver really
     * speeds up or slows down. Steady cruising therefore asks for no zoom change
     * from fix to fix — the camera still tracks the moving car, but the zoom
     * component adds no extra churn — matching the quantised car sizing in
     * [CarScale] and the app's no-idle-frame stance (docs/battery.md).
     */
    const val SPEED_BUCKET_MPS = 2.5

    /** [speedMps] (never negative) rounded to the nearest [SPEED_BUCKET_MPS]. */
    fun bucketedSpeedMps(speedMps: Double): Double =
        (speedMps.coerceAtLeast(0.0) / SPEED_BUCKET_MPS).roundToInt() * SPEED_BUCKET_MPS

    /**
     * The speed-based follow zoom: 18 crawling or stopped in town, easing out to
     * 15 at highway speed so the driver sees more road ahead. The speed is
     * quantised ([bucketedSpeedMps]) first, so this is a step function and the
     * baseline only moves on a real speed change, not on every GPS tick. The
     * map eases between two successive targets, so the step is a smooth glide,
     * not a jump.
     */
    fun zoomFor(speedMps: Double): Double {
        val kmh = bucketedSpeedMps(speedMps) * 3.6
        // 18 when crawling → 15 at highway speed (65 km/h of easing from 15 km/h up).
        return 18 - ((kmh - 15) / 65).coerceIn(0.0, 1.0) * 3.0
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

    /**
     * The follow pose dropped to 2D (no tilt) for battery saver: pitch 0, everything
     * else — centre, heading, zoom, the along-route position — untouched, so the drive
     * is the same heading-up, speed-zoomed follow with the camera laid flat. A flatter
     * frustum draws fewer tiles towards the horizon (the tilt's main battery cost,
     * docs/battery.md and map/Map3d), and the glide eases the tilt down and back up as
     * the saver toggles. [on] false returns the pose unchanged (the default rich view).
     */
    fun flat(pose: CameraPose, on: Boolean): CameraPose =
        if (on && pose.pitch != 0.0) pose.copy(pitch = 0.0) else pose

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
        val k = maneuverApproach(distanceToManeuver)
        val zoom = zoomFor(speedMps) + MANEUVER_ZOOM_BUMP * k
        val pitch = CRUISE_PITCH + (MANEUVER_PITCH - CRUISE_PITCH) * k
        return CameraPose(here, heading, zoom, pitch, d)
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
        return onRoute.copy(center = hud.position, bearing = hud.heading ?: onRoute.bearing, along = Double.NaN)
    }

    /** Where the puck sits down the screen before the HUD has been measured (bottom third). */
    const val DEFAULT_FOCAL_Y = 0.68

    /** The puck is kept inside this band of the screen height: low, but never under the trip sheet. */
    const val MIN_FOCAL_Y = 0.60
    const val MAX_FOCAL_Y = 0.74

    /** How far down the free map band the puck sits (0 = under the turn card, 1 = at the trip sheet). */
    private const val FOCAL_BOTTOM_WEIGHT = 0.65

    /** The focal fraction is rounded to this step, so it only shifts when a HUD panel appears or resizes. */
    private const val FOCAL_STEP = 0.02

    /**
     * Heading-up, the car's centre sits at least this share of the map height above the bottom of the
     * free band (8 dp above the trip bar). Small, so on a phone [CAR_CLEAR_DP] decides: the car sits
     * just above the road name over the trip bar, in the lowest fifth of the map, and almost all of the
     * screen shows the road ahead (the owner found the space behind the car wasted).
     */
    const val HEADING_UP_LIFT = 0.06

    /** Heading-up, the car never sits lower than this (a short trip bar, landscape's full-height band). */
    const val HEADING_UP_MAX_FOCAL_Y = 0.80

    /**
     * The least room (dp) between the car's centre and the bottom of the free band: the compass ring
     * around the car (150 dp across, about 60 dp tall flattened on the tilted map) stays clear of the
     * road name pill (about 34 dp above the trip bar) and of the bar itself.
     */
    const val CAR_CLEAR_DP = 76.0

    /** In the mini-map window (no trip bar, only a small turn arrow at the top): a little below the middle. */
    const val PIP_FOCAL_Y = 0.62

    /**
     * How far down the screen (fraction of map height) the driving puck sits, so
     * the camera padding leaves it low in the band the HUD keeps free between the
     * top turn card ([freeTopPx]) and the bottom trip sheet ([freeBottomPx]) —
     * more road ahead, and the taller the turn card or the trip sheet, the more
     * the puck moves clear of it. The same value feeds the map's camera padding
     * and the on-screen puck, so the two stay locked together.
     *
     * Weighted toward the bottom of the free band, clamped to the bottom third
     * ([MIN_FOCAL_Y]..[MAX_FOCAL_Y]) so it can never ride up over the road or
     * down under the sheet, and quantised to [FOCAL_STEP] so it changes only
     * when the HUD layout really changes, never per camera frame. Falls back to
     * [DEFAULT_FOCAL_Y] before the HUD has a measured frame.
     */
    fun focalY(freeTopPx: Double, freeBottomPx: Double, mapHeightPx: Double): Double {
        if (mapHeightPx <= 0.0 || freeBottomPx <= freeTopPx) return DEFAULT_FOCAL_Y
        val focalPx = freeTopPx + FOCAL_BOTTOM_WEIGHT * (freeBottomPx - freeTopPx)
        val clamped = (focalPx / mapHeightPx).coerceIn(MIN_FOCAL_Y, MAX_FOCAL_Y)
        return (clamped / FOCAL_STEP).roundToInt() * FOCAL_STEP
    }

    /**
     * Where the car sits heading-up (the drive's normal view): low, anchored to the bottom of the
     * free band ([freeBottomPx], just above the trip bar) rather than spread through it, its centre
     * [HEADING_UP_LIFT] of the map height above it, so the screen shows far more road ahead than
     * behind. Never closer to the bar than [minClearPx] (the compass ring around the car, px), so the
     * car never slides under it; kept in [MIN_FOCAL_Y]..[HEADING_UP_MAX_FOCAL_Y]; on a band too short
     * for that, the middle of the band. The turn card and the panels under it do not move it (they
     * are not part of the bottom edge), so the satellite panel or a junction card opening leaves the
     * car where it is.
     *
     * Rounded down to [FOCAL_STEP] (never down onto the bar), so like [focalY] it changes only when
     * the layout does (the bar's height, orientation), never per fix or frame. North-up and on foot
     * the car keeps [focalY]'s place.
     */
    fun headingUpFocalY(freeTopPx: Double, freeBottomPx: Double, mapHeightPx: Double, minClearPx: Double = 0.0): Double {
        if (mapHeightPx <= 0.0 || freeBottomPx <= freeTopPx) return DEFAULT_FOCAL_Y
        val lift = maxOf(HEADING_UP_LIFT * mapHeightPx, minClearPx)
        val lowest = (freeBottomPx - minClearPx) / mapHeightPx
        var f = minOf(((freeBottomPx - lift) / mapHeightPx).coerceIn(MIN_FOCAL_Y, HEADING_UP_MAX_FOCAL_Y), lowest)
        if (f * mapHeightPx < freeTopPx) f = (freeTopPx + freeBottomPx) / 2 / mapHeightPx
        return floor(f / FOCAL_STEP + 1e-9) * FOCAL_STEP
    }
}
