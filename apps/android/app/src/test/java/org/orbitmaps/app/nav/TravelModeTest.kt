package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.ui.ModeTags
import org.orbitmaps.app.ui.RouteOptions
import org.orbitmaps.app.ui.RouteStats
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep

/** Per-mode navigation rules: what the HUD shows, the puck, the camera, frame caps, arrival, tags. */
class TravelModeTest {
    private fun hud(posted: SpeedLimit? = SpeedLimit(50, "km/h"), inferred: SpeedLimit? = null, remaining: Double = 900.0) = HudState(
        maneuver = Maneuver("turn"),
        distanceToNext = 200.0,
        verb = "Turn left",
        target = "Vondelstraat",
        lanes = emptyList(),
        then = null,
        road = "Overtoom",
        remainingM = remaining,
        remainingS = 600.0,
        travelled = 2_000.0,
        routeLength = 2_900.0,
        speedLimit = posted,
        position = LngLat(4.87, 52.36),
        offRoute = false,
        inferredSpeedLimit = inferred,
    )

    @Test
    fun speedLimitSignOnlyForMotorModes() {
        val posted = hud()
        val estimated = hud(posted = null, inferred = SpeedLimit(50, "km/h", inferred = true, confidence = 0.6))
        for (m in listOf(TravelMode.DRIVE, TravelMode.TWO_WHEELER)) {
            assertSame(posted, m.hud(posted))
            assertEquals(50, m.hud(estimated).shownSpeedLimit?.value)
        }
        for (m in listOf(TravelMode.BIKE, TravelMode.WALK)) {
            assertNull(m.hud(posted).shownSpeedLimit)
            assertNull(m.hud(estimated).shownSpeedLimit)
            assertEquals("Turn left", m.hud(posted).verb) // everything else stays
            assertEquals(posted.instruction, m.hud(posted).instruction)
        }
    }

    @Test
    fun speedCamerasAndTollsOnlyForMotorModes() {
        fun f(kind: String, at: Double) = RouteFeature(RoadFeature(kind, LngLat(4.88, 52.37), "", ""), at)
        val ahead = listOf(f("camera", 300.0), f("toll", 900.0), f("fuel", 1_200.0), f("services", 2_000.0))
        assertEquals(ahead, TravelMode.DRIVE.alongRoute(ahead))
        assertEquals(ahead, TravelMode.TWO_WHEELER.alongRoute(ahead))
        for (m in listOf(TravelMode.BIKE, TravelMode.WALK)) {
            assertEquals(listOf("fuel", "services"), m.alongRoute(ahead).map { it.feature.kind })
            assertFalse(m.warnsSpeedCameras)
            assertFalse(m.countsRoadFeatures)
        }
        assertTrue(TravelMode.DRIVE.warnsSpeedCameras && TravelMode.TWO_WHEELER.warnsSpeedCameras)
        assertTrue(TravelMode.DRIVE.suggestsParking)
        assertFalse(TravelMode.WALK.suggestsParking || TravelMode.BIKE.suggestsParking || TravelMode.TWO_WHEELER.suggestsParking)
    }

    @Test
    fun theCarSpriteIsForCarsOnly() {
        assertEquals(Puck.CAR, TravelMode.DRIVE.puck)
        for (m in listOf(TravelMode.TWO_WHEELER, TravelMode.BIKE, TravelMode.WALK)) assertEquals(Puck.ARROW, m.puck)
    }

    @Test
    fun cameraPerMode() {
        val drive = CameraPose(LngLat(4.87, 52.36), bearing = 215.0, zoom = 16.4, pitch = 52.0)
        assertEquals(drive, TravelMode.DRIVE.camera(drive, 80.0))
        assertEquals(drive, TravelMode.TWO_WHEELER.camera(drive, 80.0))

        val bike = TravelMode.BIKE.camera(drive, 1_000.0)
        assertEquals(215.0, bike.bearing, 0.0) // heading-up
        assertEquals(TravelMode.BIKE_ZOOM, bike.zoom, 1e-9)
        assertEquals(TravelMode.BIKE_PITCH, bike.pitch, 1e-9)

        val walk = TravelMode.WALK.camera(drive, 1_000.0)
        assertEquals(0.0, walk.bearing, 0.0) // north-up
        assertEquals(0.0, walk.pitch, 0.0) // flat
        assertEquals(TravelMode.WALK_ZOOM, walk.zoom, 1e-9)
        assertEquals(drive.center, walk.center)
        assertFalse(TravelMode.WALK.headingUp)

        // Small zoom changes only: at most half a level between far away and at the turn.
        for (m in listOf(TravelMode.BIKE, TravelMode.WALK)) {
            val far = m.camera(drive, 5_000.0).zoom
            val at = m.camera(drive, 0.0).zoom
            assertTrue("$m zoom grows toward the turn", at > far)
            assertTrue("$m zoom change", at - far <= 0.5)
            assertEquals("$m does not follow the speed zoom", far, m.camera(drive.copy(zoom = 15.6), 5_000.0).zoom, 1e-9)
        }
    }

    @Test
    fun slowerModesCapFramesLower() {
        assertEquals(30, TravelMode.DRIVE.navigationMaxFps(false))
        assertEquals(20, TravelMode.DRIVE.navigationMaxFps(true))
        assertEquals(30, TravelMode.TWO_WHEELER.navigationMaxFps(false))
        assertEquals(15, TravelMode.WALK.navigationMaxFps(false))
        for (saver in listOf(false, true)) {
            assertTrue(TravelMode.BIKE.navigationMaxFps(saver) < TravelMode.DRIVE.navigationMaxFps(saver))
            assertTrue(TravelMode.WALK.navigationMaxFps(saver) < TravelMode.BIKE.navigationMaxFps(saver))
            assertTrue(TravelMode.WALK.navigationMaxFps(saver) >= 10)
        }
        assertEquals(2_000L, TravelMode.WALK.navigationFixIntervalMs)
        assertEquals(1_000L, TravelMode.DRIVE.navigationFixIntervalMs)
    }

    @Test
    fun arrivalRadiusPerMode() {
        assertTrue(TravelMode.DRIVE.arrived(35.0))
        assertFalse(TravelMode.DRIVE.arrived(60.0))
        assertTrue(TravelMode.TWO_WHEELER.arrived(30.0))
        assertFalse(TravelMode.WALK.arrived(20.0)) // on foot the door is the destination
        assertTrue(TravelMode.WALK.arrived(10.0))
        val radii = TravelMode.entries.map { it.arrivalRadiusM }
        assertEquals(radii.sortedDescending(), radii) // drive > two-wheeler > bike > walk
    }

    @Test
    fun evIsAnElectricCarOnAutoCostingLikeTheOtherCarModes() {
        val ev = TravelMode.EV
        assertEquals("auto", ev.costing) // Valhalla has no EV profile
        assertTrue(ev.motorised && ev.electric)
        assertFalse(TravelMode.DRIVE.electric)
        assertEquals(Puck.CAR, ev.puck)
        assertTrue(ev.showsSpeedLimit && ev.warnsSpeedCameras && ev.countsRoadFeatures && ev.colorsBySpeed && ev.suggestsParking)
        assertTrue(ev.headingUp)
        assertEquals(40.0, ev.arrivalRadiusM, 0.0) // the kerb, as for the car
        assertEquals(50.0, ev.offRouteThresholdM, 0.0)
        assertEquals(300.0, ev.thenWindowM, 0.0)
        assertEquals(1_000L, ev.navigationFixIntervalMs)
        assertEquals(30, ev.navigationMaxFps(false))
        assertEquals(20, ev.navigationMaxFps(true))
        // The same follow camera as the car (no change by mode).
        val drive = CameraPose(LngLat(4.87, 52.36), bearing = 215.0, zoom = 16.4, pitch = 52.0)
        assertEquals(drive, ev.camera(drive, 80.0))
        // The speed-limit sign stays and speed cameras are kept along the route, as for a car.
        val posted = hud()
        assertSame(posted, ev.hud(posted))
        fun f(kind: String, at: Double) = RouteFeature(RoadFeature(kind, LngLat(4.88, 52.37), "", ""), at)
        val ahead = listOf(f("camera", 300.0), f("charging", 900.0))
        assertEquals(ahead, ev.alongRoute(ahead))
        assertEquals("EV", ev.tabLabel)
        assertEquals("Electric car", ev.spokenLabel)
        assertTrue(ModeTags.note(ev).isNotBlank())
    }

    @Test
    fun parseFallsBackToDrive() {
        for (m in TravelMode.entries) assertEquals(m, TravelMode.parse(m.name))
        assertEquals(TravelMode.DRIVE, TravelMode.parse(null))
        assertEquals(TravelMode.DRIVE, TravelMode.parse("TELEPORT"))
    }

    @Test
    fun walkingAndCyclingRoutesAreOnePlainColour() {
        val a = GeographicCoordinate(52.0, 4.9)
        val b = GeographicCoordinate(52.009, 4.9)
        val step = RouteStep(
            geometry = listOf(a, b), distance = 1000.0, duration = 720.0, roadName = "Vondelpark", exits = emptyList(), instruction = "",
            visualInstructions = emptyList(), spokenInstructions = emptyList(),
            annotations = listOf("""{"speed":1.4,"distance":500,"duration":357}""", """{"speed":1.4,"distance":500,"duration":357}"""),
            incidents = emptyList(), drivingSide = DrivingSide.RIGHT, roundaboutExitNumber = null,
        )
        val route = Route(listOf(a, b), BoundingBox(a, b), 1000.0, emptyList(), listOf(step))
        assertEquals(SpeedRun.CRAWL, RouteInfo(route, 0).runs.single().color) // a walking pace reads as a jam by car
        for (m in listOf(TravelMode.BIKE, TravelMode.WALK)) {
            val run = RouteInfo(route, 0, m).runs.single()
            assertEquals(SpeedRun.PLAIN, run.color)
            assertEquals(1000.0, run.end, 1e-9)
            assertEquals(5.0, run.kmh, 0.01) // 1 km in 12 min
        }
        assertEquals(TravelMode.WALK, RouteInfo(route, 0, TravelMode.WALK).mode)
    }

    @Test
    fun tagsPerMode() {
        val stats = listOf(
            RouteStats(1_500.0, 2_000.0, tolls = 1, cameras = 2),
            RouteStats(1_200.0, 2_400.0, tolls = 0, cameras = 0),
            RouteStats(1_700.0, 1_800.0, tolls = 0, cameras = 1),
        )
        val drive = ModeTags.tags(TravelMode.DRIVE, stats)
        assertEquals(listOf(RouteOptions.RECOMMENDED), drive[0])
        assertTrue(RouteOptions.FASTEST in drive[1] && RouteOptions.NO_TOLLS in drive[1])

        val bike = ModeTags.tags(TravelMode.BIKE, stats)
        assertTrue(bike.flatten().none { it == RouteOptions.NO_TOLLS })
        assertTrue(RouteOptions.FASTEST in bike[1])

        val walk = ModeTags.tags(TravelMode.WALK, stats)
        assertEquals(listOf(listOf(RouteOptions.RECOMMENDED), emptyList(), listOf(RouteOptions.SHORTEST)), walk)
    }

    @Test
    fun everyModeHasANote() {
        for (m in TravelMode.entries) assertTrue(ModeTags.note(m).isNotBlank())
        assertTrue(ModeTags.note(TravelMode.DRIVE).contains("not live traffic"))
    }

    @Test
    fun drivingKeepsItsNavigationDistances() {
        for (m in listOf(TravelMode.DRIVE, TravelMode.TWO_WHEELER)) {
            assertEquals(300.0, m.thenWindowM, 0.0)
            assertEquals(50.0, m.offRouteThresholdM, 0.0)
            assertEquals(25, m.endOfRouteAdvanceM)
            assertEquals(uniffi.ferrostar.RouteDeviationTracking.StaticThreshold(25u, 50.0), NavigationEngine.deviationTracking(m))
        }
        assertEquals(org.orbitmaps.app.guidance.RouteGuidance.THEN_WINDOW_M, TravelMode.DRIVE.thenWindowM, 0.0)
    }

    @Test
    fun onFootAndByBikeTheDistancesShrink() {
        assertEquals(30.0, TravelMode.WALK.thenWindowM, 0.0)
        assertEquals(80.0, TravelMode.BIKE.thenWindowM, 0.0)
        assertEquals(25.0, TravelMode.WALK.offRouteThresholdM, 0.0)
        assertEquals(30.0, TravelMode.BIKE.offRouteThresholdM, 0.0)
        assertEquals(uniffi.ferrostar.RouteDeviationTracking.StaticThreshold(25u, 25.0), NavigationEngine.deviationTracking(TravelMode.WALK))
        // Ferrostar ends the route at the mode's arrival radius when it is closer than 25 m.
        assertEquals(12, TravelMode.WALK.endOfRouteAdvanceM)
        assertEquals(20, TravelMode.BIKE.endOfRouteAdvanceM)
        for (m in TravelMode.entries) assertTrue(m.endOfRouteAdvanceM <= m.arrivalRadiusM)
    }
}
