package org.orbitmaps.app.lanes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Per-maneuver lane data from real answers, with and without what Ferrostar drops. */
class RouteLanesTest {
    private val ams = LaneFixtures.amsterdam()
    private val lanes = RouteLanes.build(ams.first, ams.second.cum, ams.third)

    @Test
    fun motorwayExitWithTurnLanes() {
        // Exit 14 off the S114 onto the A10: five lanes, the right two lead off, one preferred.
        val exit = lanes[1]!!
        assertEquals(LaneMode.LANES, exit.mode)
        assertEquals(5, exit.count)
        assertEquals(listOf(false, false, false, true, true), exit.lanes.map { it.valid })
        assertEquals(listOf(4), exit.lanes.indices.filter { exit.lanes[it].active }) // right-hand traffic: the outer one
        assertTrue(exit.fast)
        assertEquals(1, exit.turnSide)
        assertEquals(true, exit.oneWay) // the trace says one-way
        assertFalse(exit.leftHandTraffic)
        assertEquals(SignPost("14", listOf("A10"), emptyList()), exit.sign)
        // The ribbon only reaches back as far as the lane count holds (the trace and the intersections).
        assertTrue(exit.length in RouteLanes.MIN_M..RouteLanes.MAX_FAST_M)
    }

    @Test
    fun forksCarryTheirSignposts() {
        val a4 = lanes[3]!!
        assertEquals(listOf(true, true, true, false, false), a4.lanes.map { it.active })
        assertEquals(SignPost(null, listOf("A4"), listOf("Schiphol", "Haarlem", "Rotterdam", "Den Haag")), a4.sign)
        assertEquals(RouteLanes.MAX_FAST_M, a4.length, 1.0) // five lanes all the way back
        val a9 = lanes[4]!!
        assertEquals(SignPost("2", listOf("A9"), listOf("Schiphol", "Haarlem", "Badhoevedorp", "Utrecht", "Amstelveen")), a9.sign)
        // The fork after the A9 exit: its branch signs three of those places, so the other branch
        // is the rest, with the A9's number: two signs side by side.
        val fork = lanes[5]!!
        assertEquals(listOf("Schiphol", "Haarlem", "Badhoevedorp"), fork.sign!!.toward)
        assertEquals(SignPost(null, listOf("A9"), listOf("Utrecht", "Amstelveen")), fork.otherSign)
        assertEquals(-1, fork.turnSide)
    }

    @Test
    fun laneCountOnlyGivesARibbonWithoutAdvice() {
        // The Schiphol arrival fork has no turn lanes; the trace says two lanes.
        val count = lanes[9]!!
        assertEquals(LaneMode.COUNT, count.mode)
        assertEquals(2, count.count)
        assertTrue(count.lanes.isEmpty())
    }

    @Test
    fun ferrostarAloneStillGivesLanesAndSigns() {
        // Routing → Always online: only Ferrostar's model, no intersections and no trace.
        val (route, info, _) = LaneFixtures.amsterdam(withExtras = false)
        val banner = RouteLanes.build(route, info.cum, null)
        val exit = banner[1]!!
        assertEquals(5, exit.count)
        assertEquals(lanes[1]!!.lanes, exit.lanes)
        // Without lane data further back the ribbon takes the default length; motorways are one-way.
        assertEquals(RouteLanes.DEFAULT_FAST_M, exit.length, 1.0)
        assertEquals(true, exit.oneWay)
        // "A10" on the exit's banner is a route number, not a place.
        assertEquals(SignPost("14", listOf("A10"), emptyList()), exit.sign)
        assertEquals(SignPost(null, listOf("A4"), listOf("Schiphol", "Haarlem", "Rotterdam", "Den Haag")), banner[3]!!.sign)
        // An urban turn: unknown if one-way, so centred; the default urban length.
        val turn = banner[0]!!
        assertNull(turn.oneWay)
        assertEquals(RouteLanes.DEFAULT_URBAN_M, turn.length, 1.0)
        // No count anywhere for the arrival fork: no ribbon, no sign (a plain street name is not one).
        assertNull(banner[9])
    }

    @Test
    fun noDataMeansNoLaneRibbon() {
        // The arrival, and steps without lanes, counts or signs.
        assertNull(lanes[10])
        val mo = LaneFixtures.macau()
        val macau = RouteLanes.build(mo.first, mo.second.cum, mo.third)
        assertNull(macau[2]) // "Take the exit on the right.": nothing to draw
        // Leaving a roundabout: no ribbon inside the circle.
        assertTrue(listOf(4, 8, 12).all { macau[it]?.count ?: 0 == 0 })
        // A maneuver with only a sign draws the sign and no ribbon.
        val geo = LaneGeometry.build(lanes[2]!!.copy(count = 0, mode = LaneMode.COUNT), ams.second.line, ams.second.cum)
        assertTrue(geo.lanes.isEmpty())
        assertFalse(geo.signs.isEmpty())
        assertEquals(LaneGeoJson.EMPTY, LaneGeoJson.of(LaneGeometry.build(lanes[9]!!.copy(count = 1), ams.second.line, ams.second.cum)))
    }

    @Test
    fun leftHandTrafficRouteInMacau() {
        val mo = LaneFixtures.macau()
        val macau = RouteLanes.build(mo.first, mo.second.cum, mo.third)
        val first = macau[0]!!
        assertTrue(first.leftHandTraffic)
        assertEquals(listOf(listOf("left", "straight"), listOf("straight", "right"), listOf("right")), first.lanes.map { it.indications })
        assertEquals(0, first.lanes.indexOfFirst { it.active })
        // The bridge exit's sign is in Chinese and Portuguese, as the data has it.
        assertEquals(listOf("友誼大橋 Ponte da Amizade"), macau[5]!!.sign!!.toward)
    }

    @Test
    fun parsesDestinationStrings() {
        assertEquals(SignPost(null, listOf("G4", "G1508"), listOf("深圳", "广州")), SignPost.parse("G4, G1508: 深圳, 广州", null))
        assertEquals(SignPost("12B", listOf("I 95 North"), listOf("Boston")), SignPost.parse("I 95 North: Boston", "12B;12A"))
        assertEquals(SignPost(null, emptyList(), listOf("Schiphol", "Haarlem")), SignPost.parse("Schiphol, Haarlem", null))
        assertEquals(SignPost(null, listOf("NH44"), listOf("Panipat")), SignPost.parse("NH44, Panipat", null))
        assertNull(SignPost.parse(null, null))
        assertNull(SignPost.parse("  ", null))
        assertTrue(SignPost.looksLikeRef("E 19"))
        assertFalse(SignPost.looksLikeRef("Den Haag"))
    }
}
