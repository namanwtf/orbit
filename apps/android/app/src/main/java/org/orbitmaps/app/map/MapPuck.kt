package org.orbitmaps.app.map

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.CameraModel
import org.orbitmaps.app.nav.FollowCamera
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.PuckLook
import org.orbitmaps.app.nav.Puck
import org.orbitmaps.app.nav.RouteInfo

/**
 * The position puck MapLibre draws (the orbit-puck layer): while browsing,
 * and while navigating once the user has panned away from the follow camera.
 * In navigation it shows what the HUD puck at the camera's focal point would:
 * the same shown position (snapped on the route line, raw off it,
 * dead-reckoned in a tunnel), the same direction, a dot when no heading can
 * be trusted, and dimmed while the position is estimated.
 *
 * [car] draws the flat top-down car instead of the blue arrow: only while
 * navigating in a mode whose puck is the car (drive) with the 3D-car setting on,
 * so looking around keeps the same vehicle the follow camera showed. Browsing and
 * the walk, cycle and two-wheeler modes keep the arrow/dot.
 */
data class MapPuck(val position: LngLat, val bearing: Double?, val dimmed: Boolean, val car: Boolean = false) {
    companion object {
        /** Navigating with the camera not following: the HUD puck's look ([PuckLook], [FollowCamera.puckBearing]). */
        fun navigating(route: RouteInfo, hud: HudState, speedMps: Double, car: Boolean = false): MapPuck {
            val drive = CameraModel.target(route, hud, speedMps)
            val look = PuckLook.of(hud)
            val bearing = if (look.directional) FollowCamera.puckBearing(hud, drive.bearing) else null
            return MapPuck(drive.center, bearing, look.dimmed, car = car && bearing != null)
        }

        /** Whether the free-look puck is the car: the 3D-car setting is on and the travel mode's puck is the car. */
        fun wantsCar(car3d: Boolean, puck: Puck): Boolean = car3d && puck == Puck.CAR

        /** Browsing: the GPS fix, pointing where it moves (a dot when standing or without a course). */
        fun browsing(position: LngLat, course: Double?): MapPuck = MapPuck(position, course, dimmed = false)

        /**
         * The map puck for the current state, or null when the follow camera's
         * focal-point car is marking the position instead. The one rule the
         * screen follows for which of the two draws the position, pure so it is
         * unit-tested:
         *
         *  - navigating while the camera actively follows (not panned, not the
         *    overview): the focal-point car shows the position, so the map puck
         *    is hidden (null);
         *  - navigating but looking around — the user panned or rotated away, or
         *    opened the overview, so [following] is false: the map puck takes
         *    over at the shown position, pointing the same way the focal car did,
         *    with no gap;
         *  - browsing (and after arrival): the GPS fix.
         *
         * The map puck is withheld only while the focal car is on screen, so the
         * position is always marked by exactly one of the two — a hand-rotation
         * that drops the follow never leaves nothing drawn.
         */
        fun decide(
            navActive: Boolean,
            following: Boolean,
            arrived: Boolean,
            route: RouteInfo?,
            hud: HudState?,
            speedMps: Double,
            browsePosition: LngLat?,
            browseCourse: Double?,
            car: Boolean = false,
        ): MapPuck? = when {
            navActive && following && !arrived -> null
            navActive && !arrived && hud != null && route != null -> navigating(route, hud, speedMps, car)
            else -> browsePosition?.let { browsing(it, browseCourse) }
        }
    }
}
