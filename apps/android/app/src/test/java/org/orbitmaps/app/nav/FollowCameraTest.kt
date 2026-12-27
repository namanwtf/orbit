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

    @Test
    fun theUsersPinchZoomSticksWithNoSnapBack() {
        val cam = FollowCamera()
        cam.next(info, hud(400.0), 2.0, TravelMode.DRIVE) // following, baseline at a crawl
        cam.onUserZoom(16.0) // the user pinched out to 16
        // The first fix after the pinch lands exactly on the user's zoom, never snapping back.
        val locked = cam.next(info, hud(410.0), 2.0, TravelMode.DRIVE)!!
        assertEquals(16.0, locked.pose.zoom, 1e-9)
    }

    @Test
    fun theUsersZoomRidesOnTheSpeedBaseline() {
        val cam = FollowCamera()
        cam.next(info, hud(400.0), 2.0, TravelMode.DRIVE)
        cam.onUserZoom(16.0)
        cam.next(info, hud(410.0), 2.0, TravelMode.DRIVE) // lock the offset in at the 2 m/s baseline
        // Speed up: the baseline falls, but the user's offset is kept on top of it.
        val fast = cam.next(info, hud(1200.0), 25.0, TravelMode.DRIVE)!!
        val slowBase = FollowCamera().next(info, hud(410.0), 2.0, TravelMode.DRIVE)!!.pose.zoom
        val fastBase = FollowCamera().next(info, hud(1200.0), 25.0, TravelMode.DRIVE)!!.pose.zoom
        val bias = CameraModel.zoomBias(16.0, slowBase)
        assertEquals(CameraModel.applyZoomBias(fastBase, bias), fast.pose.zoom, 1e-9)
    }

    @Test
    fun resetClearsTheUsersZoom() {
        val cam = FollowCamera()
        cam.next(info, hud(400.0), 10.0, TravelMode.DRIVE)
        cam.onUserZoom(19.0)
        cam.next(info, hud(410.0), 10.0, TravelMode.DRIVE) // offset locked in
        cam.reset() // follow left (a pan, the overview) or the trip changed
        val back = cam.next(info, hud(420.0), 10.0, TravelMode.DRIVE)!!
        val plain = FollowCamera().next(info, hud(420.0), 10.0, TravelMode.DRIVE)!!
        assertEquals(plain.pose.zoom, back.pose.zoom, 1e-9) // the speed-based zoom, no offset
    }

    @Test
    fun aSpeedHoveringOnAZoomBoundaryDoesNotFlipTheFollowZoom() {
        val cam = FollowCamera()
        // Cruising at 5 m/s (18 km/h): the follow zoom settles on that speed bucket.
        val base = cam.next(info, hud(500.0), 5.0, TravelMode.DRIVE)!!.pose.zoom
        assertEquals(CameraModel.zoomFor(5.0), base, 1e-9)
        // The GPS speed now wanders a little either side of the 5.0 <-> 7.5 edge (6.25 m/s). Without
        // the hysteresis the zoom would flip between two levels every fix (the camera hunting); here
        // it holds steady.
        var travelled = 520.0
        for (s in listOf(6.4, 6.0, 6.6, 6.1, 5.9, 6.5)) {
            val z = cam.next(info, hud(travelled), s, TravelMode.DRIVE)!!.pose.zoom
            assertEquals("zoom holds at $s m/s", base, z, 1e-9)
            travelled += 20.0
        }
        // A sustained, clear speed-up still moves the zoom at once — no lag on a real change.
        val up = cam.next(info, hud(travelled), 12.0, TravelMode.DRIVE)!!.pose.zoom
        assertEquals(CameraModel.zoomFor(12.0), up, 1e-9)
    }

    // A route that runs due north, then turns hard east — a 90° corner to ease round.
    private val bendN = GeographicCoordinate(52.02, 4.90)
    private val bendE = GeographicCoordinate(52.02, 4.94)
    private val bent = RouteInfo(
        Route(
            geometry = listOf(a, bendN, bendE),
            bbox = BoundingBox(a, bendE),
            distance = 5_000.0,
            waypoints = emptyList(),
            steps = listOf(
                RouteStep(
                    geometry = listOf(a, bendN, bendE),
                    distance = 5_000.0,
                    duration = 400.0,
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

    private fun bentHud(travelled: Double) = HudState(
        maneuver = Maneuver("turn"),
        distanceToNext = 400.0,
        verb = "Turn",
        target = "",
        lanes = emptyList(),
        then = null,
        road = "",
        remainingM = (bent.lineLength - travelled).coerceAtLeast(0.0),
        remainingS = 100.0,
        travelled = travelled,
        routeLength = bent.lineLength,
        speedLimit = null,
        position = pointAlong(bent.line, bent.cum, travelled).first,
        offRoute = false,
        heading = null,
        onRouteLine = true,
        held = false,
    )

    @Test
    fun aSharpCornerIsEasedRoundNotSnapped() {
        val cam = FollowCamera()
        // On the straight run north: the heading settles on the road's bearing (≈ 0°).
        val straight = cam.next(bent, bentHud(1_000.0), 10.0, TravelMode.DRIVE)!!
        assertEquals(0.0, straight.pose.bearing, 0.5)
        // The road has turned 90° east by the route end. One fix does not snap the whole way:
        // the camera eases at the rate limit (70°/s over the 1 s drive interval), while the car lies
        // along the road it is on (it is turned by the difference on screen).
        val turning = cam.next(bent, bentHud(bent.lineLength), 10.0, TravelMode.DRIVE)!!
        assertEquals(70.0, turning.pose.bearing, 1e-6)
        assertEquals(90.0, turning.puckBearing, 0.5)
        // The next fix finishes the turn — now within the rate limit, so it lands on the road's 90°.
        val settled = cam.next(bent, bentHud(bent.lineLength), 10.0, TravelMode.DRIVE)!!
        assertEquals(90.0, settled.pose.bearing, 1e-6)
        // Once on the new heading, a steady road asks for no further move (no per-fix churn).
        assertNull(cam.next(bent, bentHud(bent.lineLength), 10.0, TravelMode.DRIVE))
    }

    @Test
    fun theBearingEaserResetsOffTheLineSoRejoiningSnapsToTheRoad() {
        val cam = FollowCamera()
        cam.next(bent, bentHud(1_000.0), 10.0, TravelMode.DRIVE) // settled on ≈ 0°
        // A fix drops off the route line: the raw heading is shown as-is (the arbiter already smooths it).
        val raw = LngLat(4.93, 52.021)
        val off = cam.next(bent, bentHud(bent.lineLength).copy(onRouteLine = false, position = raw, heading = 120.0), 10.0, TravelMode.DRIVE)!!
        assertEquals(120.0, off.puckBearing, 1e-9)
        // Back on the line at the eastward end: the easer starts fresh, so it snaps to the road (90°)
        // rather than crawling up from the stale 0° it last held on the line.
        val back = cam.next(bent, bentHud(bent.lineLength), 10.0, TravelMode.DRIVE)!!
        assertEquals(90.0, back.pose.bearing, 1e-6)
    }

    @Test
    fun aPinchWhileStoppedIsStillTakenUp() {
        val cam = FollowCamera()
        cam.next(info, hud(800.0), 0.0, TravelMode.DRIVE)
        val held = hud(800.0, held = true)
        assertNull(cam.next(info, held, 0.0, TravelMode.DRIVE)) // stopped: no move
        cam.onUserZoom(14.0) // the user pinches while stopped at a light
        val z = cam.next(info, held, 0.0, TravelMode.DRIVE) // the zoom is taken up even while held
        assertNotNull(z)
        assertEquals(14.0, z!!.pose.zoom, 1e-9)
        // And once taken up, a held fix makes no further move.
        assertNull(cam.next(info, held, 0.0, TravelMode.DRIVE))
    }
}
