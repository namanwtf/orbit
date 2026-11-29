package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep

class CameraModelTest {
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

    private fun hud(travelled: Double, position: LngLat, onRouteLine: Boolean = true, heading: Double? = null) = HudState(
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
        routeLength = 2_000.0,
        speedLimit = null,
        position = position,
        offRoute = !onRouteLine,
        heading = heading,
        onRouteLine = onRouteLine,
    )

    @Test
    fun onTheRouteTheHudPoseIsTheRoutePose() {
        val h = hud(500.0, LngLat(4.9, 52.0045))
        assertEquals(CameraModel.target(info, 500.0, 10.0, h.distanceToNext), CameraModel.target(info, h, 10.0))
    }

    @Test
    fun offTheRouteTheCameraFollowsTheShownPositionAndHeading() {
        val raw = LngLat(4.901, 52.0045)
        val pose = CameraModel.target(info, hud(500.0, raw, onRouteLine = false, heading = 120.0), 10.0)
        assertEquals(raw, pose.center)
        assertEquals(120.0, pose.bearing, 1e-9)
        // No trustworthy heading: keep the route's, never a random one.
        val none = CameraModel.target(info, hud(500.0, raw, onRouteLine = false, heading = null), 10.0)
        assertEquals(0.0, none.bearing, 0.5)
    }

    @Test
    fun aHeldHudGivesAnIdenticalPose() {
        // The view model hands the same HUD while the car stands: the same pose, so the camera stays put.
        val h = hud(800.0, LngLat(4.9, 52.0072))
        val first = CameraModel.target(info, h, 0.0)
        repeat(30) { assertEquals(first, CameraModel.target(info, h, 0.0)) }
    }

    @Test
    fun aZoomBiasIsTheUsersZoomMinusTheBaseline() {
        // The user pinched to 17.4 while the speed-based baseline was 16: remember +1.4.
        assertEquals(1.4, CameraModel.zoomBias(17.4, 16.0), 1e-9)
        // Zoomed out below the baseline: a negative offset.
        assertEquals(-2.0, CameraModel.zoomBias(14.0, 16.0), 1e-9)
    }

    @Test
    fun aZoomBiasIsClampedSoAStrayPinchCannotRunAway() {
        assertEquals(CameraModel.MAX_ZOOM_BIAS, CameraModel.zoomBias(99.0, 16.0), 1e-9)
        assertEquals(-CameraModel.MAX_ZOOM_BIAS, CameraModel.zoomBias(0.0, 16.0), 1e-9)
    }

    @Test
    fun applyingABiasShiftsTheBaselineAndTracksIt() {
        // The user's +1.4 rides on the baseline, so a slower/faster baseline keeps the same relative zoom.
        assertEquals(17.4, CameraModel.applyZoomBias(16.0, 1.4), 1e-9)
        assertEquals(17.0, CameraModel.applyZoomBias(15.6, 1.4), 1e-9)
        // The result is kept inside the follow range even with an extreme (pre-clamp) bias.
        assertEquals(CameraModel.MAX_FOLLOW_ZOOM, CameraModel.applyZoomBias(18.0, 4.0), 1e-9)
        assertEquals(CameraModel.MIN_FOLLOW_ZOOM, CameraModel.applyZoomBias(12.0, -4.0), 1e-9)
    }
}
