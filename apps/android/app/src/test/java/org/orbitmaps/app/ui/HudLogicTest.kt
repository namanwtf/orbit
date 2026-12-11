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
import org.orbitmaps.app.nav.Lane
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.app.nav.SpeedLimit
import org.orbitmaps.app.nav.SpeedRun

class HudLogicTest {
    private fun f(kind: String, label: String = "", extra: String = "") = RoadFeature(kind, LngLat(0.0, 0.0), label, extra)

    // ---- Speed runs (highway mode itself: features/HighwayAheadTest) -----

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

    @Test
    fun junctionEnlargementShowsOnTheFinalApproachAndDismissesWhenPassed() {
        // On the final approach: the big panel is up.
        assertTrue(JunctionSchematic.Enlargement.visible(300.0))
        assertTrue(JunctionSchematic.Enlargement.visible(JunctionSchematic.Enlargement.ENLARGE_WITHIN_M))
        assertTrue(JunctionSchematic.Enlargement.visible(JunctionSchematic.Enlargement.PASSED_M))
        // Too far out (still in the schematic's own window, not yet the enlargement), and once passed.
        assertFalse(JunctionSchematic.Enlargement.visible(JunctionSchematic.Enlargement.ENLARGE_WITHIN_M + 1))
        assertFalse(JunctionSchematic.Enlargement.visible(JunctionSchematic.Enlargement.PASSED_M - 1))
        assertFalse(JunctionSchematic.Enlargement.visible(0.0))
    }

    @Test
    fun junctionCardSaysTheLaneToUse() {
        val lanes = listOf(
            Lane(listOf("left"), valid = true, validIndication = "left"),
            Lane(listOf("straight"), valid = false, validIndication = null),
            Lane(listOf("straight"), valid = false, validIndication = null),
        )
        val said = JunctionText.description("Turn left", "Main Street", lanes)
        assertTrue(said.startsWith("Junction view: Turn left Main Street."))
        // The banner already says the distance; the junction card does not repeat it.
        assertFalse(said.contains(" m"))
        assertTrue(said, said.contains("use lane 1 counted from the left"))
        // No lane data: the card says only the junction.
        assertFalse(JunctionText.description("Keep right", "", emptyList()).contains("Lane guidance"))
    }

    @Test
    fun turnCardLaneCellsShareTheCardsWidth() {
        // Two lanes on a phone-wide card: the widest cell, not a stretched one.
        assertEquals(TurnCardLanes.CELL_MAX_DP, TurnCardLanes.cellDp(2, 360f), 0f)
        // Many lanes in a narrow column: never below the minimum cell, never above the maximum.
        assertEquals(TurnCardLanes.CELL_MIN_DP, TurnCardLanes.cellDp(14, 300f), 0f)
        assertTrue(TurnCardLanes.cellDp(8, 360f) in TurnCardLanes.CELL_MIN_DP..TurnCardLanes.CELL_MAX_DP)
        // Eight lanes still fit across a 360 dp phone, the row's padding and gaps included.
        assertTrue(8 * TurnCardLanes.cellDp(8, 360f) + 12f + 4f * 7 <= 360f)
        // An estimate's "≈" mark takes its room.
        assertTrue(TurnCardLanes.cellDp(6, 300f, estimated = true) < TurnCardLanes.cellDp(6, 300f))
    }

    @Test
    fun turnCardLanesShowOnTheApproachOnly() {
        val lanes = listOf(
            Lane(listOf("left"), valid = true, validIndication = "left"),
            Lane(listOf("straight"), valid = false, validIndication = null),
        )
        val fast = org.orbitmaps.app.lanes.LaneView.SHOW_FAST_M
        val urban = org.orbitmaps.app.lanes.LaneView.SHOW_URBAN_M
        // The lane view's own windows: about 1 km before a motorway-like maneuver, 500 m before another.
        assertTrue(TurnCardLanes.shown(lanes, fast, fast = true))
        assertFalse(TurnCardLanes.shown(lanes, fast + 1, fast = true))
        assertTrue(TurnCardLanes.shown(lanes, urban, fast = false))
        assertFalse(TurnCardLanes.shown(lanes, urban + 1, fast = false))
        assertTrue(TurnCardLanes.shown(lanes, 0.0, fast = false))
        // One lane is never a row.
        assertFalse(TurnCardLanes.shown(lanes.take(1), 100.0, fast = false))
        assertFalse(TurnCardLanes.shown(emptyList(), 100.0, fast = true))
    }

    @Test
    fun aMotorwayLikeApproachGetsTheLongerLaneWindow() {
        // Slip roads, forks and merges, whatever the limit.
        for (t in listOf("off ramp", "on ramp", "fork", "merge")) assertTrue(t, TurnCardLanes.fast(Maneuver(t, "slight right"), null))
        // A plain turn: by the road's limit (posted or estimated), 70 km/h and up.
        assertFalse(TurnCardLanes.fast(Maneuver("turn", "left"), null))
        assertFalse(TurnCardLanes.fast(Maneuver("turn", "left"), SpeedLimit(50, "km/h")))
        assertTrue(TurnCardLanes.fast(Maneuver("turn", "left"), SpeedLimit(80, "km/h")))
        assertTrue(TurnCardLanes.fast(Maneuver("turn", "left"), SpeedLimit(45, "mph")))
        assertFalse(TurnCardLanes.fast(Maneuver("turn", "left"), SpeedLimit(40, "mph")))
    }

    @Test
    fun theJunctionPictureHangsUnderTheCardInItsWindowOnly() {
        val pic = Schematic(listOf(SPoint(0f, 40f), SPoint(0f, 0f)), listOf(SPoint(0f, 0f), SPoint(30f, -20f)), 50f)
        assertTrue(TurnCardJunction.attached(pic, 200.0, rerouting = false))
        assertTrue(TurnCardJunction.attached(pic, JunctionSchematic.Enlargement.ENLARGE_WITHIN_M, rerouting = false))
        // No picture (JunctionSchematic.source chose none, e.g. a plain city turn): nothing attached.
        assertFalse(TurnCardJunction.attached(null, 200.0, rerouting = false))
        // Out of its window: too far, or passed.
        assertFalse(TurnCardJunction.attached(pic, JunctionSchematic.Enlargement.ENLARGE_WITHIN_M + 1, rerouting = false))
        assertFalse(TurnCardJunction.attached(pic, JunctionSchematic.Enlargement.PASSED_M - 1, rerouting = false))
        assertFalse(TurnCardJunction.attached(pic, null, rerouting = false))
        // Rerouting: that junction is on the route the car has left.
        assertFalse(TurnCardJunction.attached(pic, 200.0, rerouting = true))
    }

    @Test
    fun anEmptyCityTurnGetsNoJunctionPicture() {
        // A plain turn where the map says no other road meets the route: source() gives none, so nothing is attached.
        val turn = Maneuver("turn", "sharp left")
        assertNull(JunctionSchematic.source(turn, 200.0, thenFollowsClosely = false, hasCore = false, noOtherRoad = true))
        // A fork with guidance-core's picture does get one.
        assertEquals(
            JunctionSchematic.Source.CORE,
            JunctionSchematic.source(Maneuver("fork", "slight right"), 200.0, thenFollowsClosely = false, hasCore = true),
        )
    }

    // ---- Trip summary -------------------------------------------------------------

    @Test
    fun averageSpeed() {
        assertEquals(10.0, TripSummary(12_000.0, 1_200.0).averageMps!!, 1e-9)
        assertNull(TripSummary(20.0, 5.0).averageMps)
    }

    // ---- Speed sign: nothing when there is no limit -------------------------

    @Test
    fun aSpeedSignShowsOnlyForAKnownLimit() {
        // No posted and no estimated limit: the slot draws nothing, not an empty roundel with a dash.
        assertFalse(SpeedSign.shouldShow(null))
        // A real posted or estimated limit does get a sign.
        assertTrue(SpeedSign.shouldShow(SpeedLimit(50, "km/h")))
        assertTrue(SpeedSign.shouldShow(SpeedLimit(30, "mph", inferred = true)))
        // A degenerate zero value is treated as unknown, never a "0" sign.
        assertFalse(SpeedSign.shouldShow(SpeedLimit(0, "km/h")))
    }

    // ---- Contact shadow under the puck --------------------------------------

    @Test
    fun theContactShadowIsWiderThanTallAndScalesWithTheCar() {
        // Wider than tall, so it reads as a shadow puddle once it lies flat on the tilted map.
        assertTrue(ContactShadowSize.widthDp(88) > ContactShadowSize.heightDp(88))
        // It tracks the car footprint: a bigger car gets a bigger (never smaller) shadow.
        assertTrue(ContactShadowSize.widthDp(120) > ContactShadowSize.widthDp(28))
        assertTrue(ContactShadowSize.heightDp(120) > ContactShadowSize.heightDp(28))
        // A touch smaller than the car so it tucks under it rather than framing it.
        assertTrue(ContactShadowSize.widthDp(88) < 88)
        // Always a real, drawable size even at the smallest puck.
        assertTrue(ContactShadowSize.widthDp(1) >= 1)
        assertTrue(ContactShadowSize.heightDp(1) >= 1)
    }
}
