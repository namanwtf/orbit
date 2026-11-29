package org.orbitmaps.app.map

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.CameraModel
import org.orbitmaps.app.nav.FollowCamera
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.PuckLook
import org.orbitmaps.app.nav.RouteInfo

/**
 * The position puck MapLibre draws (the orbit-puck layer): while browsing,
 * and while navigating once the user has panned away from the follow camera.
 * In navigation it shows what the HUD puck at the camera's focal point would:
 * the same shown position (snapped on the route line, raw off it,
 * dead-reckoned in a tunnel), the same direction, a dot when no heading can
 * be trusted, and dimmed while the position is estimated.
 */
data class MapPuck(val position: LngLat, val bearing: Double?, val dimmed: Boolean) {
    companion object {
        /** Navigating with the camera not following: the HUD puck's look ([PuckLook], [FollowCamera.puckBearing]). */
        fun navigating(route: RouteInfo, hud: HudState, speedMps: Double): MapPuck {
            val drive = CameraModel.target(route, hud, speedMps)
            val look = PuckLook.of(hud)
            val bearing = if (look.directional) FollowCamera.puckBearing(hud, drive.bearing) else null
            return MapPuck(drive.center, bearing, look.dimmed)
        }

        /** Browsing: the GPS fix, pointing where it moves (a dot when standing or without a course). */
        fun browsing(position: LngLat, course: Double?): MapPuck = MapPuck(position, course, dimmed = false)
    }
}
