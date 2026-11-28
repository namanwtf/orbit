package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.app.nav.SpeedLimit
import org.orbitmaps.app.nav.SpeedRun

class HudLogicTest {
    private fun f(kind: String, label: String = "", extra: String = "") = RoadFeature(kind, LngLat(0.0, 0.0), label, extra)

    // ---- Highway panel ---------------------------------------------------

    private val ahead = listOf(
        RouteFeature(f("camera", extra = "maxspeed=100"), 1_500.0),
        RouteFeature(f("exit", "Abcoude", "3"), 2_000.0),
        RouteFeature(f("services", "Hoornseplas"), 9_000.0),
        RouteFeature(f("toll", "Westerscheldetunnel"), 25_000.0),
        RouteFeature(f("exit", "Far away", "9"), 45_000.0),
    )

    @Test
    fun highwayPanelOnlyOnFastRoadsAndWithinRange() {
        assertTrue(RoadAhead.highway(ahead, 0.0, 50.0).isEmpty())
        assertTrue(RoadAhead.highway(ahead, 0.0, null).isEmpty())
        val items = RoadAhead.highway(ahead, 1_000.0, 100.0)
        assertEquals(listOf("exit", "services", "toll"), items.map { it.feature.kind })
        assertEquals(1_000.0, items[0].distance, 0.1)
        // Passed features drop off.
        assertEquals(listOf("services", "toll"), RoadAhead.highway(ahead, 2_500.0, 100.0).map { it.feature.kind })
    }

    @Test
    fun expectedSpeedFromRuns() {
        val runs = listOf(SpeedRun(0.0, 500.0, 30.0), SpeedRun(500.0, 5_000.0, 100.0))
        assertEquals(30.0, RoadAhead.expectedKmh(runs, 100.0)!!, 0.0)
        assertEquals(100.0, RoadAhead.expectedKmh(runs, 600.0)!!, 0.0)
        assertEquals(100.0, RoadAhead.expectedKmh(runs, 5_000.0)!!, 0.0)
        assertNull(RoadAhead.expectedKmh(emptyList(), 1.0))
    }

    @Test
    fun labels() {
        assertEquals("Exit 3 · Abcoude", RoadAhead.label(f("exit", "Abcoude", "3")))
        assertEquals("Knooppunt Holendrecht", RoadAhead.label(f("exit", "Knooppunt Holendrecht", "")))
        assertEquals("Exit", RoadAhead.label(f("exit")))
        assertEquals("Toll", RoadAhead.label(f("toll")))
        assertEquals("Car park", RoadAhead.label(f("parking")))
        assertEquals(listOf("Paid", "Underground"), RoadAhead.parkingTags(f("parking", extra = "fee,underground,capacity=200")))
    }

    // ---- Camera alert -----------------------------------------------------

    @Test
    fun cameraAlertPulsesCloseByOrWhenSpeeding() {
        val cam = RouteFeature(f("camera", extra = "maxspeed=50"), 1_000.0)
        assertNull("too far", RoadAhead.camera(cam, 0.0, 10.0, null))
        val far = RoadAhead.camera(cam, 400.0, 50 / 3.6, null)!!
        assertFalse(far.speeding)
        assertFalse(far.pulse)
        val fast = RoadAhead.camera(cam, 400.0, 70 / 3.6, null)!!
        assertTrue(fast.speeding)
        assertTrue(fast.pulse)
        val near = RoadAhead.camera(cam, 800.0, 40 / 3.6, null)!!
        assertTrue(near.pulse)
        assertEquals(50, near.limitKmh)
        assertNull("passed", RoadAhead.camera(cam, 1_001.0, 10.0, null))
    }

    @Test
    fun cameraWithoutItsOwnLimitUsesThePostedOne() {
        val cam = RouteFeature(f("camera"), 600.0)
        assertTrue(RoadAhead.camera(cam, 0.0, 80 / 3.6, SpeedLimit(60, "km/h"))!!.speeding)
        assertFalse(RoadAhead.camera(cam, 0.0, 55 * 0.44704, SpeedLimit(55, "mph"))!!.speeding)
        assertFalse(RoadAhead.camera(cam, 0.0, 200 / 3.6, null)!!.speeding)
    }

    // ---- Parking ------------------------------------------------------------

    @Test
    fun parkingOnlyOnTheFinalApproach() {
        val options = listOf(f("parking", "P1") to 120.0, f("parking", "P2") to 300.0, f("parking") to 500.0, f("parking") to 700.0)
        assertTrue(RoadAhead.parking(options, 5_000.0, arrived = false).isEmpty())
        assertEquals(3, RoadAhead.parking(options, 900.0, arrived = false).size)
        assertEquals(3, RoadAhead.parking(options, null, arrived = true).size)
        assertTrue(RoadAhead.parking(emptyList(), 100.0, arrived = true).isEmpty())
    }

    // ---- Route options ------------------------------------------------------

    @Test
    fun routeTags() {
        val t = RouteOptions.tags(
            listOf(
                RouteStats(1200.0, 15_000.0, tolls = 1),
                RouteStats(1100.0, 17_000.0, tolls = 0),
                RouteStats(1500.0, 12_000.0, tolls = 1),
            ),
            max = 3,
        )
        assertEquals(listOf("Recommended"), t[0])
        assertEquals(listOf("Fastest", "No tolls"), t[1])
        assertEquals(listOf("Shortest"), t[2])
    }

    @Test
    fun routeTagsNeedRealDifferencesAndData() {
        // A 0.5 % difference is no "Fastest"; unknown tolls never give "No tolls".
        val t = RouteOptions.tags(listOf(RouteStats(1000.0, 10_000.0), RouteStats(1005.0, 10_020.0)))
        assertEquals(listOf(listOf("Recommended"), emptyList<String>()), t)
        assertEquals(listOf(listOf("Recommended")), RouteOptions.tags(listOf(RouteStats(1.0, 1.0))))
        val lights = RouteOptions.tags(listOf(RouteStats(1000.0, 9_000.0, lights = 12), RouteStats(1100.0, 10_000.0, lights = 4)))
        assertEquals(listOf("Fewest lights"), lights[1])
        assertTrue(RouteOptions.tags(emptyList()).isEmpty())
    }

    // ---- Junction schematic -----------------------------------------------------

    @Test
    fun schematicIsHeadingUpWithTheTurnToTheRightSide() {
        // Drive east 200 m, then turn right (south) for 200 m.
        val lat = 52.37
        val dLon = 200 / (111_320 * Math.cos(Math.toRadians(lat)))
        val dLat = 200 / 110_540.0
        val line = listOf(LngLat(4.89, lat), LngLat(4.89 + dLon, lat), LngLat(4.89 + dLon, lat - dLat))
        val cum = cumulative(line)
        val s = JunctionSchematic.from(line, cum, cum[1])
        assertNotNull(s)
        s!!
        // Approach comes from below the junction, straight up.
        val start = s.approach.first()
        assertTrue("approach starts below: $start", start.y > 80f && kotlin.math.abs(start.x) < 2f)
        // The way out goes right, level with the junction.
        val end = s.exit.last()
        assertTrue("exit goes right: $end", end.x > 80f && kotlin.math.abs(end.y) < 2f)
        assertTrue(s.extent >= 90f)
    }

    @Test
    fun schematicLeftTurnInLeftHandTrafficGoesLeft() {
        // Delhi: drive north, then turn left (west).
        val lat = 28.61
        val dLon = 150 / (111_320 * Math.cos(Math.toRadians(lat)))
        val dLat = 150 / 110_540.0
        val line = listOf(LngLat(77.2, lat), LngLat(77.2, lat + dLat), LngLat(77.2 - dLon, lat + dLat))
        val cum = cumulative(line)
        val end = JunctionSchematic.from(line, cum, cum[1])!!.exit.last()
        assertTrue(end.x < -80f)
    }

    @Test
    fun schematicOnlyForComplexJunctionsNearby() {
        assertTrue(JunctionSchematic.shouldShow(Maneuver("fork", "slight left"), 200.0, false))
        assertTrue(JunctionSchematic.shouldShow(Maneuver("off ramp", "right"), 350.0, false))
        assertTrue(JunctionSchematic.shouldShow(Maneuver("turn", "left"), 120.0, thenFollowsClosely = true))
        assertFalse(JunctionSchematic.shouldShow(Maneuver("turn", "left"), 120.0, false))
        assertFalse(JunctionSchematic.shouldShow(Maneuver("fork", "slight left"), 900.0, false))
        assertFalse(JunctionSchematic.shouldShow(Maneuver("arrive"), 100.0, true))
        assertNull(JunctionSchematic.from(listOf(LngLat(0.0, 0.0)), doubleArrayOf(0.0), 0.0))
    }

    // ---- Trip summary -------------------------------------------------------------

    @Test
    fun averageSpeed() {
        assertEquals(10.0, TripSummary(12_000.0, 1_200.0).averageMps!!, 1e-9)
        assertNull(TripSummary(20.0, 5.0).averageMps)
    }
}
