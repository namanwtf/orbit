package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.pointAlong
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep

class FollowCameraTest {
    private val a = GeographicCoordinate(52.0, 4.9)
    private val b = GeographicCoordinate(52.018, 4.9)

    private val info = RouteInfo(
        Route(
            geometry = listOf(a, b),
            bbox = BoundingBox(a, b),
            distance = 2_000.0,
            waypoints = emptyList(),
            steps = listOf(
                RouteStep(
                    geometry = listOf(a, b),
                    distance = 2_000.0,
                    duration = 200.0,
                    roadName = null,
                    exits = emptyList(),
                    instruction = "",
                    visualInstructions = emptyList(),
                    spokenInstructions = emptyList(),
                    annotations = null,
                    incidents = emptyList(),
                    drivingSide = DrivingSide.RIGHT,
                    roundaboutExitNumber = null,
                ),
            ),
        ),
        0,
    )

    private fun hud(travelled: Double, onRouteLine: Boolean = true, heading: Double? = 0.0, held: Boolean = false, position: LngLat? = null) = HudState(
        maneuver = Maneuver("arrive"),
        distanceToNext = 2_000 - travelled,
        verb = "Arrive",
        target = "",
        lanes = emptyList(),
        then = null,
        road = "",
        remainingM = 2_000 - travelled,
        remainingS = 100.0,
        travelled = travelled,
        routeLength = info.lineLength,
        speedLimit = null,
        position = position ?: pointAlong(info.line, info.cum, travelled).first,
        offRoute = !onRouteLine,
        heading = heading,
        onRouteLine = onRouteLine,
        held = held,
    )

    @Test
    fun followsTheShownPositionOnAndOffTheLine() {
        val cam = FollowCamera()
        val on = cam.next(info, hud(500.0), 10.0, TravelMode.DRIVE)!!
        assertEquals(CameraModel.target(info, hud(500.0), 10.0), on.pose)
        assertEquals(on.pose.bearing, on.puckBearing, 1e-9)
        // Off the line: camera and puck at the raw position, turned to the arbiter's heading.
        val raw = LngLat(4.902, 52.0045)
        val off = cam.next(info, hud(500.0, onRouteLine = false, heading = 95.0, position = raw), 10.0, TravelMode.DRIVE)!!
        assertEquals(raw, off.pose.center)
        assertEquals(95.0, off.puckBearing, 1e-9)
        // On foot the map stays north-up; the puck still points the right way.
        val walk = cam.next(info, hud(500.0, onRouteLine = false, heading = 95.0, position = raw), 1.2, TravelMode.WALK)!!
        assertEquals(0.0, walk.pose.bearing, 0.0)
        assertEquals(95.0, walk.puckBearing, 1e-9)
    }

    @Test
    fun aRedLightMakesNoCameraMove() {
        val cam = FollowCamera()
        assertNotNull(cam.next(info, hud(800.0), 12.0, TravelMode.DRIVE))
        // Stopped: the view model hands the same HUD (or a held copy); speed is 0 while held.
        val stopped = hud(800.0, held = true)
        repeat(60) { assertNull(cam.next(info, stopped, 0.0, TravelMode.DRIVE)) }
        // Even a heading change from the compass while held does not turn the map.
        assertNull(cam.next(info, hud(800.0, held = true, heading = 40.0, onRouteLine = false), 0.0, TravelMode.DRIVE))
        // Moving off again: the camera follows.
        assertNotNull(cam.next(info, hud(805.0), 2.0, TravelMode.DRIVE))
    }

    @Test
    fun theSamePoseIsNotSentTwice() {
        val cam = FollowCamera()
        val h = hud(300.0)
        assertNotNull(cam.next(info, h, 10.0, TravelMode.DRIVE))
        assertNull(cam.next(info, h, 10.0, TravelMode.DRIVE))
    }

    @Test
    fun afterAPanTheNextFixMovesTheCameraBack() {
        val cam = FollowCamera()
        cam.next(info, hud(800.0), 0.0, TravelMode.DRIVE)
        val held = hud(800.0, held = true)
        assertNull(cam.next(info, held, 0.0, TravelMode.DRIVE))
        cam.reset() // the user panned, then tapped re-centre
        assertNotNull(cam.next(info, held, 0.0, TravelMode.DRIVE))
    }
}
