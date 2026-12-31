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
 * dead-reckoned in a tunnel), the same direction — the route bearing when the
 * GPS heading drops in an outage, so the car keeps pointing along the road
 * rather than becoming a dot — and dimmed while the position is estimated or
 * the signal is lost.
 *
 * [car] draws the flat top-down car instead of the blue arrow: only while
 * navigating in a mode whose puck is the car (drive), or in a free drive, with
 * the 3D-car setting on, so looking around keeps the same vehicle the follow
 * camera showed however far the map is dragged. Browsing and the walk, cycle and
 * two-wheeler modes keep the arrow/dot.
 *
 * [stale] draws the browse dot as an old position (grey, no direction): no new
 * fix for a minute or more (location/PositionAge), as indoors where the GPS
 * sees no sky. It is still drawn where the phone last was.
 *
 * [accuracyM] draws a circle round the browse dot as wide as the position's accuracy ([ring]): a
 * rough position, such as the network's the user asked for (location/NetworkFix), shows how far off
 * it may be. Null for a precise fix and in navigation.
 */
data class MapPuck(
    val position: LngLat,
    val bearing: Double?,
    val dimmed: Boolean,
    val car: Boolean = false,
    val stale: Boolean = false,
    val accuracyM: Double? = null,
) {
    /** Where a drag let go of follow: the following car's spot and direction then, and the fix it was drawn for. */
    data class Hold(val position: LngLat, val bearing: Double?, val fix: Any?)

    companion object {
        /** Navigating with the camera not following: the HUD puck's look ([PuckLook], [FollowCamera.puckBearing]). */
        fun navigating(route: RouteInfo, hud: HudState, speedMps: Double, car: Boolean = false, lost: Boolean = false): MapPuck {
            val drive = CameraModel.target(route, hud, speedMps)
            val look = PuckLook.of(hud, lost)
            // Snapped to the route, the puck is always oriented by the route bearing — FollowCamera.puckBearing
            // falls back to it when the GPS heading drops in an outage — so it keeps the car/arrow, dimmed
            // while the position is estimated or the signal is lost, instead of collapsing to a directionless
            // dot the way browsing does: the car on the road is going along the route, not "nowhere".
            val bearing = FollowCamera.puckBearing(hud, drive.bearing)
            return MapPuck(drive.center, bearing, look.dimmed, car = car)
        }

        /** Whether the free-look puck is the car: the 3D-car setting is on and the travel mode's puck is the car. */
        fun wantsCar(car3d: Boolean, puck: Puck): Boolean = car3d && puck == Puck.CAR

        /**
         * A free drive with the camera not following: the drive's shown position and the way the car
         * points (its heading, else the last one, else north: drive/FreeDriveUi.puckHeading), the car
         * as while following, standing still included; dimmed while the GPS signal is lost ([lost]).
         */
        fun freeDrive(position: LngLat, heading: Double?, car: Boolean = false, lost: Boolean = false): MapPuck =
            MapPuck(position, heading ?: 0.0, dimmed = lost, car = car)

        /**
         * The free-look car right after a drag let go of follow: put down at
         * [Hold.position], exactly where the following car was drawn (the
         * follow camera's centre at that instant, which trails the latest fix
         * while the camera glides), pointing the way it pointed, and kept there
         * until the next fix ([Hold.fix] no longer the current [fix]) moves it
         * on along the road. Without the hold the car would jump ahead to the
         * fix the camera was still gliding towards the moment the finger lands.
         */
        fun held(puck: MapPuck?, hold: Hold?, fix: Any?): MapPuck? {
            if (puck == null || hold == null || hold.fix != fix) return puck
            return puck.copy(position = hold.position, bearing = puck.bearing?.let { hold.bearing ?: it })
        }

        /**
         * Where the follow camera's focal-point car is on the map while it is the one marking the
         * position (the cases [decide] leaves the map puck out for): navigating, the shown position
         * the camera follows ([navigating]'s); in a free drive, the drive's shown position. Null when
         * the map puck marks the position, or no position is known yet. The map's names keep off the
         * car and its compass ring there (map/LabelKeepOut).
         */
        fun focalCar(
            navActive: Boolean,
            following: Boolean,
            arrived: Boolean,
            route: RouteInfo?,
            hud: HudState?,
            speedMps: Double,
            freeDriveActive: Boolean = false,
            freeDrivePosition: LngLat? = null,
        ): LngLat? = when {
            navActive && following && !arrived -> if (route != null && hud != null) CameraModel.target(route, hud, speedMps).center else null
            !navActive && freeDriveActive && following -> freeDrivePosition
            else -> null
        }

        /**
         * Browsing: the GPS fix, pointing where it moves (a dot when standing or without a course); an
         * old position ([stale]) is the grey dot, never an arrow: an old course says nothing about now.
         */
        fun browsing(position: LngLat, course: Double?, stale: Boolean = false, accuracyM: Double? = null): MapPuck =
            MapPuck(position, if (stale) null else course, dimmed = false, stale = stale, accuracyM = ring(accuracyM))

        /** A position this rough (m) or rougher gets its accuracy circle; a good GPS fix (a few metres) only the dot. */
        const val RING_MIN_M = 30.0

        /** The accuracy circle's radius (m) for a fix of [accuracyM], or null for none ([RING_MIN_M]). */
        fun ring(accuracyM: Double?): Double? = accuracyM?.takeIf { it.isFinite() && it >= RING_MIN_M }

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
         *  - a free drive ([freeDriveActive]): hidden while following, as in
         *    navigation; looking around, the car at the drive's shown position
         *    ([freeDrivePosition], [freeDriveHeading]) — never the browse arrow —
         *    dimmed while its GPS signal is lost ([freeDriveLost]);
         *  - browsing (and after arrival): the GPS fix, grey while it is old ([browseStale]), with its
         *    accuracy circle when it is a rough one ([browseAccuracyM], [ring]).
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
            freeDriveActive: Boolean = false,
            freeDrivePosition: LngLat? = null,
            freeDriveHeading: Double? = null,
            freeDriveLost: Boolean = false,
            navLost: Boolean = false,
            browseStale: Boolean = false,
            browseAccuracyM: Double? = null,
        ): MapPuck? = when {
            navActive && following && !arrived -> null
            !navActive && freeDriveActive && following -> null
            !navActive && freeDriveActive && freeDrivePosition != null -> freeDrive(freeDrivePosition, freeDriveHeading, car, freeDriveLost)
            navActive && !arrived && hud != null && route != null -> navigating(route, hud, speedMps, car, navLost)
            else -> browsePosition?.let { browsing(it, browseCourse, browseStale, browseAccuracyM) }
        }
    }
}
