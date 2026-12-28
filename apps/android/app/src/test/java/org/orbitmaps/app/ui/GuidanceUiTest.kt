package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.guidance.JunctionView
import org.orbitmaps.app.nav.Maneuver
import org.orbitmaps.app.nav.SpeedLimit
import org.orbitmaps.guidance.LngLat
import org.orbitmaps.guidance.junction.JunctionEdge
import org.orbitmaps.guidance.junction.JunctionInput
import org.orbitmaps.guidance.junction.JunctionSchematics
import kotlin.math.abs
import kotlin.math.cos

/** guidance-core results on screen: the speed sign, the junction card and the camera pulse. */
class GuidanceUiTest {

    // ---- Speed sign ------------------------------------------------------------

    @Test
    fun postedAndEstimatedLimitsReadDifferently() {
        val posted = SpeedLimit(50, "km/h")
        val estimated = SpeedLimit(50, "km/h", inferred = true, confidence = 0.6)
        assertEquals("Speed limit 50 km/h", SpeedSign.description(posted))
        assertEquals("Estimated speed limit 50 km/h", SpeedSign.description(estimated))
        assertEquals("Estimated speed limit 30 mph", SpeedSign.description(SpeedLimit(30, "mph", inferred = true)))
    }

    @Test
    fun speedingOnlyAgainstAPostedLimit() {
        val posted = SpeedLimit(50, "km/h")
        assertFalse(SpeedSign.isOver(53, posted, "km/h")) // within the 3 km/h margin
        assertTrue(SpeedSign.isOver(54, posted, "km/h"))
        assertTrue(SpeedSign.isOver(110, SpeedLimit(100, "km/h"), "km/h")) // 5 % above 60
        assertFalse(SpeedSign.isOver(105, SpeedLimit(100, "km/h"), "km/h"))
        // An estimate never turns the speed red.
        assertFalse(SpeedSign.isOver(90, SpeedLimit(50, "km/h", inferred = true), "km/h"))
        assertFalse(SpeedSign.isOver(90, null, "km/h"))
    }

    @Test
    fun limitsConvertToTheSpeedUnit() {
        assertEquals(48, SpeedSign.inUnit(SpeedLimit(30, "mph"), "km/h"))
        assertEquals(31, SpeedSign.inUnit(SpeedLimit(50, "km/h"), "mph"))
        assertEquals(70, SpeedSign.inUnit(SpeedLimit(70, "mph"), "mph"))
        // A 30 mph sign read in km/h (an imperial region with metric units chosen).
        assertTrue(SpeedSign.isOver(55, SpeedLimit(30, "mph"), "km/h"))
        assertFalse(SpeedSign.isOver(50, SpeedLimit(30, "mph"), "km/h"))
    }

    // ---- Junction card -----------------------------------------------------------

    /** A motorway heading north with an exit to the right, as guidance-core builds it. */
    private fun coreExit(inferred: Boolean = true): JunctionView {
        val center = LngLat(4.90, 52.39)
        fun at(dNorth: Double, dEast: Double) = LngLat(center.lon + dEast / (111_320.0 * cos(Math.toRadians(center.lat))), center.lat + dNorth / 111_320.0)
        val routeIn = listOf(at(-300.0, 0.0), at(-100.0, 0.0), center)
        val routeOut = listOf(center, at(60.0, 25.0), at(150.0, 90.0))
        val main = JunctionEdge(listOf(center, at(100.0, 0.0), at(200.0, 0.0)))
        val schematic = JunctionSchematics.build(JunctionInput(center, routeIn, routeOut, listOf(main), routeOutIsLink = true))!!
        return JunctionView(schematic, branchesInferred = inferred)
    }

    @Test
    fun coreSchematicMapsOntoTheCardHeadingUp() {
        val s = JunctionSchematic.fromCore(coreExit())!!
        assertEquals(0.5f, s.extent)
        assertTrue(s.branchesInferred)
        assertEquals(1, s.branches.size)
        // The junction sits at (0, 0): the approach ends there and the exit starts there.
        val joint = s.approach.last()
        assertTrue("$joint", abs(joint.x) < 1e-3 && abs(joint.y) < 1e-3)
        assertEquals(joint, s.exit.first())
        // Heading-up: the approach comes from the bottom (y > 0 is down), straight up the card.
        val start = s.approach.first()
        assertTrue("$start", start.y > 0.2f && abs(start.x) < 0.02f)
        // The exit leaves to the right and up; the main road (branch) goes straight up.
        val out = s.exit.last()
        assertTrue("$out", out.x > 0.05f && out.y < 0f)
        val main = s.branches.single().last()
        assertTrue("$main", main.y < -0.2f && abs(main.x) < abs(out.x))
        // Everything stays in the unit box around the junction.
        for (p in s.approach + s.exit + s.branches.flatten()) assertTrue("$p", abs(p.x) <= 0.5f && abs(p.y) <= 0.5f)
        assertFalse(JunctionSchematic.fromCore(coreExit(inferred = false))!!.branchesInferred)
    }

    @Test
    fun coreSchematicWinsAndTheRoutePathIsTheFallback() {
        val fork = Maneuver("fork", "slight right")
        val turn = Maneuver("turn", "left")
        assertEquals(JunctionSchematic.Source.CORE, JunctionSchematic.source(fork, 300.0, false, hasCore = true))
        assertEquals(JunctionSchematic.Source.ROUTE, JunctionSchematic.source(fork, 300.0, false, hasCore = false))
        // The schematic data is built across the whole build window (SHOW_WITHIN_M, now 1000 m, so a
        // fast road's speed-scaled enlargement has data ready); still nothing beyond it, nor once past
        // the junction. The panel's own display window (Enlargement.leadFor) gates when it actually shows.
        assertEquals(JunctionSchematic.Source.CORE, JunctionSchematic.source(fork, 700.0, false, hasCore = true))
        assertNull(JunctionSchematic.source(fork, 1_100.0, false, hasCore = true))
        assertNull(JunctionSchematic.source(fork, 2.0, false, hasCore = true))
        // Plain turns get no card unless another maneuver follows closely.
        assertNull(JunctionSchematic.source(turn, 150.0, false, hasCore = false))
        assertEquals(JunctionSchematic.Source.ROUTE, JunctionSchematic.source(turn, 150.0, true, hasCore = false))
    }

    @Test
    fun noCardThatOnlyRepeatsTheRoutesOwnTurn() {
        // "Turn left, then U-turn" where the map data says no other road a car can take meets the route.
        val turn = Maneuver("turn", "left")
        assertNull(JunctionSchematic.source(turn, 150.0, true, hasCore = false, noOtherRoad = true))
        assertNull(JunctionSchematic.source(Maneuver("turn", "uturn"), 150.0, false, hasCore = false, noOtherRoad = true))
        assertNull(JunctionSchematic.source(Maneuver("turn", "sharp right"), 150.0, false, hasCore = false, noOtherRoad = true))
        // With other roads there (or nothing known) the card shows as it did.
        assertEquals(JunctionSchematic.Source.ROUTE, JunctionSchematic.source(turn, 150.0, true, hasCore = false, noOtherRoad = false))
    }

    @Test
    fun roundaboutsKeepTheirCard() {
        // The trace's node is the roundabout's entry, not its exits: never a reason to hide the way round.
        for (type in listOf("roundabout", "rotary", "roundabout turn")) {
            val m = Maneuver(type, "right")
            assertEquals(type, JunctionSchematic.Source.ROUTE, JunctionSchematic.source(m, 150.0, false, hasCore = false, noOtherRoad = true))
            assertEquals(type, JunctionSchematic.Source.ROUTE, JunctionSchematic.source(m, 150.0, false, hasCore = false))
        }
    }

    @Test
    fun branchesForTheRoutePathCard() {
        val real = coreExit(inferred = false).copy(branchHeadings = listOf(0.0, 90.0), split = false)
        assertEquals(listOf(0.0, 90.0) to false, JunctionSchematic.branchesFor(real))
        // The map data knows the junction and has no other road: the plain turn's card is hidden.
        val bare = coreExit(inferred = false).copy(branchHeadings = emptyList(), split = false)
        assertEquals(emptyList<Double>() to true, JunctionSchematic.branchesFor(bare))
        // Nothing known, or a fork or exit: no roads to add and nothing hidden.
        assertEquals(emptyList<Double>() to false, JunctionSchematic.branchesFor(null))
        assertEquals(emptyList<Double>() to false, JunctionSchematic.branchesFor(coreExit(inferred = true)))
        assertEquals(emptyList<Double>() to false, JunctionSchematic.branchesFor(coreExit(inferred = false)))
    }

    // ---- Camera edge pulse ---------------------------------------------------------

    @Test
    fun edgePulseStepsAtTenFramesASecondAtMost() {
        // Held for a whole step: no new value between step boundaries.
        assertEquals(EdgePulse.alphaAt(100), EdgePulse.alphaAt(199))
        val values = (0 until EdgePulse.PERIOD_MS.toInt() step 10).map { EdgePulse.alphaAt(it.toLong()) }
        val changes = values.zipWithNext().count { (a, b) -> a != b }
        assertTrue("$changes changes per period", changes <= (EdgePulse.PERIOD_MS / EdgePulse.FRAME_MS).toInt())
        assertTrue(EdgePulse.FRAME_MS >= 100)
    }

    @Test
    fun edgePulseFadesBetweenItsBoundsAndRepeats() {
        assertEquals(EdgePulse.MIN, EdgePulse.alphaAt(0), 1e-6f)
        assertEquals(EdgePulse.MAX, EdgePulse.alphaAt(EdgePulse.PERIOD_MS / 2), 1e-6f)
        assertEquals(EdgePulse.alphaAt(300), EdgePulse.alphaAt(300 + EdgePulse.PERIOD_MS), 1e-6f)
        for (t in 0L..5_000L step 50) {
            val a = EdgePulse.alphaAt(t)
            assertTrue("$t: $a", a >= EdgePulse.MIN - 1e-6f && a <= EdgePulse.MAX + 1e-6f)
        }
        assertEquals(EdgePulse.MIN, EdgePulse.alphaAt(-50), 1e-6f)
        assertTrue(EdgePulse.STEADY in EdgePulse.MIN..EdgePulse.MAX)
    }

    @Test
    fun noJunctionCloseUpOnFootOrByBike() {
        val fork = Maneuver("fork", "slight right")
        val turn = Maneuver("turn", "left")
        assertNull(JunctionSchematic.source(fork, 300.0, false, hasCore = true, motorised = false))
        assertNull(JunctionSchematic.source(fork, 300.0, false, hasCore = false, motorised = false))
        assertNull(JunctionSchematic.source(turn, 150.0, true, hasCore = false, motorised = false))
        assertEquals(JunctionSchematic.Source.CORE, JunctionSchematic.source(fork, 300.0, false, hasCore = true, motorised = true))
    }
}
