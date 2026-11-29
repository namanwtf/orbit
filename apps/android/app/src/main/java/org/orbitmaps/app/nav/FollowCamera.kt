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

    fun reset() {
        last = null
        zoomBias = 0.0
        pendingUserZoom = null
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
        val drive = CameraModel.target(route, hud, speedMps)
        val base = mode.camera(drive, hud.distanceToNext)
        pendingUserZoom?.let { userZoom ->
            zoomBias = CameraModel.zoomBias(userZoom, base.zoom)
            pendingUserZoom = null
        }
        val pose = if (zoomBias != 0.0) base.copy(zoom = CameraModel.applyZoomBias(base.zoom, zoomBias)) else base
        val f = Follow(pose, puckBearing(hud, drive.bearing))
        if (f == prev) return null
        last = f
        return f
    }

    companion object {
        /**
         * On the route line the puck lies along the road (the route's bearing, as the
         * camera); off it, it points where the heading arbiter says, or along the route
         * when there is no heading (then it is drawn without a direction anyway).
         */
        fun puckBearing(hud: HudState, routeBearing: Double): Double =
            if (hud.onRouteLine) routeBearing else hud.heading ?: routeBearing
    }
}

/** How the navigation puck is drawn, from what positioning knows. */
data class PuckLook(
    /** A heading is known: the arrow (or car); without one, a plain dot with no direction. */
    val directional: Boolean,
    /** Dead-reckoned through a GPS outage: drawn dimmed, with the "estimating" chip. */
    val dimmed: Boolean,
) {
    companion object {
        fun of(hud: HudState?): PuckLook = PuckLook(directional = hud == null || hud.heading != null, dimmed = hud?.estimated == true)

        /** Alpha of a dimmed puck. */
        const val DIMMED_ALPHA = 0.45f
    }
}
