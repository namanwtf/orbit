package org.orbitmaps.app.nav

/** Where the follow camera eases to for one fix, and which way the puck points (degrees from north). */
data class Follow(val pose: CameraPose, val puckBearing: Double)

/**
 * The navigation follow camera for the HUD the screen shows: it follows the
 * shown position (snapped on the route line, raw off it, held at a stop,
 * dead-reckoned in a tunnel) through [CameraModel.target] and the travel
 * mode's camera ([TravelMode.camera]).
 *
 * It asks for no camera move at all while the stationary deadband holds the
 * car ([HudState.held]) once a pose has been sent, nor when a fix gives the
 * very pose already sent: standing at a red light makes no camera move and
 * so no map frame. [reset] when the camera stops following (a pan, the
 * overview), so the next fix moves it back.
 *
 * Zoom the user sets with a pinch while following sticks: [onUserZoom] records
 * the zoom they land on, and from the next fix the follow keeps that zoom as an
 * offset on the speed-based baseline ([CameraModel.zoomBias]), so the baseline
 * still moves with speed but no longer fights the user. The offset is cleared
 * by [reset] (a pan, the overview, or the trip changing), so each fresh follow
 * starts from the speed-based zoom again.
 */
class FollowCamera {
    private var last: Follow? = null

    /** The user's own zoom offset on the speed-based baseline (0 until they pinch-zoom). */
    private var zoomBias = 0.0

    /** A pinch the user just made, applied against the next fix's fresh baseline, then cleared. */
    private var pendingUserZoom: Double? = null

    /**
     * The speed bucket the follow zoom last committed to ([CameraEase.zoomBucketMps]), NaN until the
     * first fix. Held so a speed hovering on a bucket edge keeps its zoom level instead of flipping
     * between two every fix (the camera hunting in and out); cleared by [reset] with the rest.
     */
    private var zoomBucketMps = Double.NaN

    /**
     * The heading the camera and the car were last turned to, eased from fix to
     * fix along the shortest arc ([PoseSmoother.easeBearing]) while driving on
     * the route line, so a corner glides round instead of the map snapping each
     * second. null until the first on-route fix, and reset whenever the eased
     * value no longer applies (off the line, on foot's north-up map), so the
     * next on-route fix starts from the road's bearing afresh.
     */
    private var bearing: Double? = null

    fun reset() {
        last = null
        zoomBias = 0.0
        pendingUserZoom = null
        bearing = null
        zoomBucketMps = Double.NaN
    }

    /**
     * The zoom the user pinched to while following. Kept until the next fix,
     * where it becomes an offset on that fix's speed-based baseline, so the
     * bias tracks the baseline even if the user zoomed between two fixes.
     */
    fun onUserZoom(zoom: Double) {
        pendingUserZoom = zoom
    }

    /** The move for [hud], or null when the camera (and the puck) should stay exactly as they are. */
    fun next(route: RouteInfo, hud: HudState, speedMps: Double, mode: TravelMode): Follow? {
        val prev = last
        // Held at a stop: no move, unless the user just zoomed and the offset must be taken up.
        if (hud.held && prev != null && pendingUserZoom == null) return null
        // Damp the speed-based zoom baseline: hold the bucket the zoom last committed to until the
        // speed moves a clear margin past its edge, so a speed sitting on a boundary does not flip
        // the zoom between two levels every fix. Only the moment of the step changes — the bucket is
        // still CameraModel's own, so the pose is otherwise exactly the speed-based one.
        val zoomSpeed = CameraEase.zoomBucketMps(zoomBucketMps, speedMps)
        zoomBucketMps = zoomSpeed
        val drive = CameraModel.target(route, hud, zoomSpeed)
        val base = mode.camera(drive, hud.distanceToNext)
        pendingUserZoom?.let { userZoom ->
            zoomBias = CameraModel.zoomBias(userZoom, base.zoom)
            pendingUserZoom = null
        }
        val pose = if (zoomBias != 0.0) base.copy(zoom = CameraModel.applyZoomBias(base.zoom, zoomBias)) else base
        val course = puckBearing(hud, drive.bearing)
        // Ease the heading only while driving (or cycling) on the route line, where the bearing is the
        // road's and worth gliding through a turn. Off the line the arbiter's heading is already
        // smoothed, and on foot the map is north-up; there the course is shown as-is and the on-route
        // easer is reset, so re-joining the line snaps to the road and eases on from there.
        val smooth = hud.onRouteLine && mode.headingUp
        // The car lies along the road at its own point on the line (the camera may look further
        // ahead and ease; the car is turned by the difference), so it never points across a bend.
        val car = if (hud.onRouteLine) RouteHeading.car(route.line, route.cum, hud.travelled) else course
        val f = if (smooth) {
            val b = bearing?.let { PoseSmoother.easeBearing(it, course, deadZoneDeg(speedMps), maxStepDeg(mode)) } ?: course
            bearing = b
            Follow(pose.copy(bearing = b), car)
        } else {
            bearing = null
            Follow(pose, car)
        }
        if (f == prev) return null
        last = f
        return f
    }

    /** Heading dead-zone for this fix: wider while crawling, where GPS heading is noisiest. */
    private fun deadZoneDeg(speedMps: Double): Double =
        if (speedMps < PoseSmoother.LOW_SPEED_MPS) PoseSmoother.LOW_SPEED_DEAD_ZONE_DEG else PoseSmoother.DEAD_ZONE_DEG

    /** Most the camera may turn this fix: the rate limit over the mode's fix interval. */
    private fun maxStepDeg(mode: TravelMode): Double =
        PoseSmoother.MAX_TURN_RATE_DEG_PER_S * (mode.navigationFixIntervalMs / 1000.0)

    companion object {
        /**
         * The camera's course: on the route line the route's look-ahead bearing; off it,
         * where the heading arbiter says, or along the route when there is no heading (the
         * puck is then drawn without a direction anyway). Off the line the puck points the
         * same way; on it, it lies along the road at its own point ([RouteHeading.car]).
         */
        fun puckBearing(hud: HudState, routeBearing: Double): Double =
            if (hud.onRouteLine) routeBearing else hud.heading ?: routeBearing
    }
}

/** How the navigation puck is drawn, from what positioning knows. */
data class PuckLook(
    /** A heading is known: the arrow (or car); without one, a plain dot with no direction. */
    val directional: Boolean,
    /** Dead-reckoned through a GPS outage, or no measured fix at all for a while: drawn dimmed. */
    val dimmed: Boolean,
) {
    companion object {
        /** [lost]: no measured fix lately (GPS signal lost, or location switched off; nav/GpsSignal). */
        fun of(hud: HudState?, lost: Boolean = false): PuckLook =
            PuckLook(directional = hud == null || hud.heading != null, dimmed = hud?.estimated == true || lost)

        /** Alpha of a dimmed puck. */
        const val DIMMED_ALPHA = 0.45f
    }
}
