package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.app.nav.RouteInfo
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep

/**
 * The drive screen's two cars (the following car at the camera's focal point, the map car on the
 * map) while the follow camera comes back to the car: exactly one is drawn, where the car is.
 */
class FollowHandoverTest {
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

    private fun hud(travelled: Double) = HudState(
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
        position = pointAlong(info.line, info.cum, travelled).first,
        offRoute = false,
        estimated = false,
        heading = 0.0,
        onRouteLine = true,
    )

    private fun along(m: Double): LngLat = pointAlong(info.line, info.cum, m).first

    private val speed = 20.0

    /** The car 1 km along the route; where it is really drawn: the map car's spot while looking around. */
    private val car = hud(1_000.0)
    private val carAt: LngLat = MapPuck.navigating(info, car, speed, car = true).position

    /**
     * Every car the drive screen draws, as MainScreen draws them: the following car at the camera's
     * focal point [focus] when [FollowHandover.focalCar], and the map car [MapPuck.decide] gives
     * for the same state.
     */
    private fun drawn(following: Boolean, settled: Boolean, focus: LngLat): List<LngLat> = buildList {
        val focal = FollowHandover.focalCar(following, settled)
        if (focal) add(focus)
        MapPuck.decide(
            navActive = true,
            following = focal,
            arrived = false,
            route = info,
            hud = car,
            speedMps = speed,
            browsePosition = null,
            browseCourse = null,
            car = true,
        )?.let { add(it.position) }
    }

    private fun assertOneCarAtTheCar(cars: List<LngLat>, what: String) {
        assertEquals("$what: cars drawn", 1, cars.size)
        val off = haversine(cars.single(), carAt)
        assertTrue("$what: the car drawn is $off m from the car", off <= FollowHandover.reach(speed))
    }

    @Test
    fun `right after Re-center the camera is still 150 m back and the one car drawn is the map car at the car`() {
        // Looking around un-settled the follow; Re-center makes the camera follow again, but its
        // focal point is still where the map was left, 150 m back along the road.
        val settled = FollowHandover.settled(before = FollowHandover.settled(true, following = false, driving = true), following = true, driving = true)
        assertFalse(settled)
        val focus = along(850.0)
        assertOneCarAtTheCar(drawn(following = true, settled = settled, focus = focus), "camera on its way back")
        assertFalse(FollowHandover.focalCar(following = true, settled = settled))
    }

    @Test
    fun `the following car takes over only once a drawn frame has the focal point on the car`() {
        var settled = false
        // Frames on the way back: the focal point 150, 80, 40 m back, then on the car (within a second's travel).
        for (back in listOf(150.0, 80.0, 40.0, 12.0)) {
            val focus = along(1_000.0 - back)
            if (FollowHandover.reached(focus, carAt, speed)) settled = true
            val cars = drawn(following = true, settled = settled, focus = focus)
            assertOneCarAtTheCar(cars, "focal point $back m back")
        }
        assertTrue("12 m back at 20 m/s is on the car", settled)
        assertTrue(FollowHandover.focalCar(following = true, settled = true))
    }

    @Test
    fun `looking around keeps the free-look map car at the car whatever the hand-over`() {
        for (settled in listOf(true, false)) {
            val cars = drawn(following = false, settled = settled, focus = along(600.0))
            assertOneCarAtTheCar(cars, "panned away (settled $settled)")
            assertFalse(FollowHandover.focalCar(following = false, settled = settled))
        }
    }

    @Test
    fun `a settled follow draws only the following car`() {
        val focus = along(1_000.0)
        val cars = drawn(following = true, settled = true, focus = focus)
        assertEquals(listOf(focus), cars)
    }

    @Test
    fun `reach is a few metres standing and a second of travel moving`() {
        assertEquals(FollowHandover.MIN_M, FollowHandover.reach(0.0), 1e-9)
        assertEquals(FollowHandover.MIN_M, FollowHandover.reach(Double.NaN), 1e-9)
        assertEquals(FollowHandover.MIN_M, FollowHandover.reach(-3.0), 1e-9)
        assertEquals(25.0, FollowHandover.reach(25.0), 1e-9)
        val p = along(500.0)
        assertTrue(FollowHandover.reached(p, along(504.0), 0.0))
        assertFalse(FollowHandover.reached(p, along(507.0), 0.0))
        assertTrue(FollowHandover.reached(p, along(520.0), 22.0))
        assertFalse(FollowHandover.reached(p, along(530.0), 22.0))
        assertFalse(FollowHandover.reached(null, p, 0.0))
        assertFalse(FollowHandover.reached(p, null, 0.0))
    }

    @Test
    fun `only following a drive stays settled`() {
        assertTrue(FollowHandover.settled(true, following = true, driving = true))
        assertFalse("a pan or the overview", FollowHandover.settled(true, following = false, driving = true))
        assertFalse("no drive (browsing, arrived)", FollowHandover.settled(true, following = true, driving = false))
        assertFalse("following again does not settle by itself", FollowHandover.settled(false, following = true, driving = true))
    }
}
