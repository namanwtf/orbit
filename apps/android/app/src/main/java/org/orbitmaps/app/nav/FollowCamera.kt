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
 */
class FollowCamera {
    private var last: Follow? = null

    fun reset() {
        last = null
    }

    /** The move for [hud], or null when the camera (and the puck) should stay exactly as they are. */
    fun next(route: RouteInfo, hud: HudState, speedMps: Double, mode: TravelMode): Follow? {
        val prev = last
        if (hud.held && prev != null) return null
        val drive = CameraModel.target(route, hud, speedMps)
        val f = Follow(mode.camera(drive, hud.distanceToNext), puckBearing(hud, drive.bearing))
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
