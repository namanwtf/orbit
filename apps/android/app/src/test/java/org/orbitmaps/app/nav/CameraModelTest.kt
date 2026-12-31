package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun theFollowZoomIsAStepFunctionOfSpeed() {
        // A GPS-sized wobble inside one speed bucket asks for no zoom change (no per-tick churn)...
        assertEquals(CameraModel.zoomFor(10.0), CameraModel.zoomFor(10.5), 1e-9)
        assertEquals(CameraModel.zoomFor(10.0), CameraModel.zoomFor(9.5), 1e-9)
        // ...but a real speed-up crosses a bucket and does move the baseline.
        assertNotEquals(CameraModel.zoomFor(10.0), CameraModel.zoomFor(13.0), 1e-9)
        // The speed is quantised to whole buckets.
        assertEquals(5.0, CameraModel.bucketedSpeedMps(4.9), 1e-9)
        assertEquals(0.0, CameraModel.bucketedSpeedMps(1.0), 1e-9)
    }

    @Test
    fun crawlingZoomsInAndTheHighwayZoomsOut() {
        // Stopped or crawling in town: zoomed right in at 18.
        assertEquals(18.0, CameraModel.zoomFor(0.0), 1e-9)
        assertEquals(18.0, CameraModel.zoomFor(2.0), 1e-9)
        // Highway speed: eased out to 15 so the driver sees more road ahead.
        assertEquals(15.0, CameraModel.zoomFor(30.0), 1e-9)
        // Faster is always more zoomed out, and a negative (spurious) speed is treated as stopped.
        assertTrue(CameraModel.zoomFor(30.0) < CameraModel.zoomFor(8.0))
        assertEquals(18.0, CameraModel.zoomFor(-5.0), 1e-9)
    }

    @Test
    fun theFocalPointDefaultsToTheBottomThirdBeforeTheHudIsMeasured() {
        // No map height / no free band yet: the bottom-third default, so the puck still sits low.
        assertEquals(CameraModel.DEFAULT_FOCAL_Y, CameraModel.focalY(0.0, 0.0, 0.0), 1e-9)
        assertEquals(CameraModel.DEFAULT_FOCAL_Y, CameraModel.focalY(100.0, 100.0, 800.0), 1e-9)
    }

    @Test
    fun theFocalPointSitsLowInTheFreeBandClampedAndQuantised() {
        // A typical portrait HUD (turn card ~168 px down, trip sheet from ~732 px): low in the band.
        assertEquals(0.66, CameraModel.focalY(168.0, 732.0, 800.0), 1e-9)
        // A pixel of layout jitter rounds to the same quantised focal (no per-frame puck shift).
        assertEquals(CameraModel.focalY(168.0, 732.0, 800.0), CameraModel.focalY(170.0, 731.0, 800.0), 1e-9)
        // Clamped into the bottom third: never up over the road, never down under the sheet.
        assertEquals(CameraModel.MAX_FOCAL_Y, CameraModel.focalY(0.0, 2_000.0, 800.0), 1e-9)
        assertEquals(CameraModel.MIN_FOCAL_Y, CameraModel.focalY(0.0, 100.0, 800.0), 1e-9)
    }

    @Test
    fun headingUpTheCarSitsLowJustAboveTheTripBar() {
        // The owner's phone (1080 x 2420 px map, 2.75 px per dp): the free band from under the turn
        // card (462 px) to 8 dp above the trip bar (bar top 2220 px).
        val clear = CameraModel.CAR_CLEAR_DP * 2.75
        val f = CameraModel.headingUpFocalY(462.0, 2_198.0, 2_420.0, clear)
        // As low as heading-up goes: the owner found the space behind the car wasted.
        assertEquals(CameraModel.HEADING_UP_MAX_FOCAL_Y, f, 1e-9)
        val aboveBar = (2_220.0 - f * 2_420.0) / 2_420.0
        assertTrue("10-13 % of the map above the bar: $aboveBar", aboveBar in 0.10..0.13)
        // The flattened compass ring (about 30 dp below the car's centre) stays above the road name pill
        // (about 34 dp above the bar).
        assertTrue((2_220.0 - f * 2_420.0) / 2.75 - 30.0 > 34.0)
        // Lower than the spread-through-the-band place it had (0.66, mid-screen in the owner's picture).
        assertTrue(f > CameraModel.focalY(462.0, 2_198.0, 2_420.0))
        // Panels under the turn card (satellites, junction) do not move it; nor does a pixel of jitter.
        for (top in listOf(300.0, 900.0, 1_400.0)) assertEquals(f, CameraModel.headingUpFocalY(top, 2_198.0, 2_420.0, clear), 1e-9)
        assertEquals(f, CameraModel.headingUpFocalY(462.0, 2_197.0, 2_420.0, clear), 1e-9)
        // A taller trip bar lifts it with the bar.
        assertTrue(CameraModel.headingUpFocalY(462.0, 1_900.0, 2_420.0, clear) < f)
    }

    @Test
    fun headingUpTheCarNeverSlidesUnderTheBar() {
        // A short landscape map (1080 px at 2.75 px/dp): the ring's clearance wins over the share.
        val clear = CameraModel.CAR_CLEAR_DP * 2.75
        val land = CameraModel.headingUpFocalY(33.0, 1_047.0, 1_080.0, clear)
        assertEquals(0.76, land, 1e-9)
        assertTrue(1_047.0 - land * 1_080.0 >= clear)
        // A thin bar: no lower than the floor of the lower fifth, and clear of the bar.
        val thin = CameraModel.headingUpFocalY(100.0, 790.0, 800.0, 80.0)
        assertEquals(CameraModel.HEADING_UP_MAX_FOCAL_Y, thin, 1e-9)
        assertTrue(790.0 - thin * 800.0 >= 80.0)
        // Clearance bigger than the bottom of the usual range: raised above it rather than under the bar.
        val tall = CameraModel.headingUpFocalY(100.0, 300.0, 400.0, 150.0)
        assertTrue(300.0 - tall * 400.0 >= 150.0)
        // A band too short for the clearance (a tiny window): the middle of the band.
        assertEquals(0.72, CameraModel.headingUpFocalY(280.0, 300.0, 400.0, 80.0), 1e-9)
        // Not measured yet: the default.
        assertEquals(CameraModel.DEFAULT_FOCAL_Y, CameraModel.headingUpFocalY(0.0, 0.0, 0.0, 80.0), 1e-9)
    }

    @Test
    fun `battery saver lays the follow camera flat, leaving everything else`() {
        val tilted = CameraModel.target(info, travelled = 500.0, speedMps = 10.0, distanceToManeuver = 1_000.0)
        assertTrue("the default drive camera is tilted", tilted.pitch > 0.0)

        // Saver off: the pose is returned untouched (same instance, the rich view).
        assertEquals(tilted, CameraModel.flat(tilted, on = false))

        // Saver on: pitch drops to 0, centre, bearing, zoom and along-route position all kept.
        val flat = CameraModel.flat(tilted, on = true)
        assertEquals(0.0, flat.pitch, 1e-9)
        assertEquals(tilted.center, flat.center)
        assertEquals(tilted.bearing, flat.bearing, 1e-9)
        assertEquals(tilted.zoom, flat.zoom, 1e-9)
        assertEquals(tilted.along, flat.along, 1e-9)

        // The tilt-up approaching a maneuver is flattened too.
        val nearTurn = CameraModel.target(info, travelled = 500.0, speedMps = 10.0, distanceToManeuver = 0.0)
        assertTrue(nearTurn.pitch >= 60.0 - 1e-9)
        assertEquals(0.0, CameraModel.flat(nearTurn, on = true).pitch, 1e-9)

        // Already flat (on foot's pose): unchanged whether saver is on or off.
        val walk = nearTurn.copy(pitch = 0.0)
        assertEquals(walk, CameraModel.flat(walk, on = true))
        assertEquals(walk, CameraModel.flat(walk, on = false))
    }

    @Test
    fun `the maneuver approach eases from cruise to the turn and is flat with no turn ahead`() {
        // Far from any maneuver (or just outside the zone): no lean-in yet.
        assertEquals(0.0, CameraModel.maneuverApproach(CameraModel.MANEUVER_ZONE_M), 1e-9)
        assertEquals(0.0, CameraModel.maneuverApproach(1_000.0), 1e-9)
        // Right at the maneuver: fully leaned in.
        assertEquals(1.0, CameraModel.maneuverApproach(0.0), 1e-9)
        // Halfway into the zone: halfway in.
        assertEquals(0.5, CameraModel.maneuverApproach(CameraModel.MANEUVER_ZONE_M / 2), 1e-9)
        // No maneuver ahead (NaN distance) reads as no lean, like a point past the zone.
        assertEquals(0.0, CameraModel.maneuverApproach(Double.NaN), 1e-9)
        // A spurious negative distance is treated as at-the-turn, never over-leaned past 1.
        assertEquals(1.0, CameraModel.maneuverApproach(-10.0), 1e-9)
    }

    @Test
    fun `the follow pitch and zoom ride the maneuver approach between cruise and the turn`() {
        // Cruising outside the zone: the cruise tilt and the plain speed-based zoom, no bump.
        val cruise = CameraModel.target(info, travelled = 500.0, speedMps = 10.0, distanceToManeuver = 1_000.0)
        assertEquals(CameraModel.CRUISE_PITCH, cruise.pitch, 1e-9)
        assertEquals(CameraModel.zoomFor(10.0), cruise.zoom, 1e-9)

        // Right at the turn: the maneuver tilt and the full zoom bump on top of the baseline.
        val atTurn = CameraModel.target(info, travelled = 500.0, speedMps = 10.0, distanceToManeuver = 0.0)
        assertEquals(CameraModel.MANEUVER_PITCH, atTurn.pitch, 1e-9)
        assertEquals(CameraModel.zoomFor(10.0) + CameraModel.MANEUVER_ZOOM_BUMP, atTurn.zoom, 1e-9)

        // Halfway in: halfway between cruise and the turn on both tilt and zoom (the eased approach).
        val half = CameraModel.target(info, travelled = 500.0, speedMps = 10.0, distanceToManeuver = CameraModel.MANEUVER_ZONE_M / 2)
        assertEquals((CameraModel.CRUISE_PITCH + CameraModel.MANEUVER_PITCH) / 2, half.pitch, 1e-9)
        assertEquals(CameraModel.zoomFor(10.0) + CameraModel.MANEUVER_ZOOM_BUMP / 2, half.zoom, 1e-9)
    }
}
