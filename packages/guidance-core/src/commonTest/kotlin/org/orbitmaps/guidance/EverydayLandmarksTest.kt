package org.orbitmaps.guidance

import org.orbitmaps.guidance.phrasing.EverydayLandmarks
import org.orbitmaps.guidance.phrasing.InstructionBuilder
import org.orbitmaps.guidance.phrasing.Landmark
import org.orbitmaps.guidance.phrasing.LandmarkCandidate
import org.orbitmaps.guidance.phrasing.LandmarkKind
import org.orbitmaps.guidance.phrasing.LandmarkRelation
import org.orbitmaps.guidance.phrasing.Maneuver
import org.orbitmaps.guidance.phrasing.ManeuverKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EverydayLandmarksTest {
    private val origin = LngLat(77.2090, 28.6139)
    private fun at(x: Double, y: Double = 0.0) = LocalProjection(origin).toLngLat(Point(x, y))

    // East for 1 km; the turn is at 500 m. y > 0 is north = the left of an eastbound traveller.
    private val route = listOf(at(0.0), at(400.0), at(1000.0))
    private val turnAt = 500.0
    private val metric = InstructionBuilder(UnitSystem.METRIC)

    private fun cand(kind: LandmarkKind, x: Double, y: Double, name: String?, prominent: Boolean = false) =
        LandmarkCandidate(kind, at(x, y), name, prominent)

    @Test
    fun bankPassedBeforeTheTurnIsAfter() {
        val l = EverydayLandmarks.pick(route, turnAt, listOf(cand(LandmarkKind.BANK, 460.0, -12.0, "HDFC Bank", true)), turnSide = 1)
        assertEquals(Landmark(LandmarkKind.BANK, LandmarkRelation.AFTER, "HDFC Bank"), l)
        assertEquals("after the HDFC Bank", metric.landmark(l!!))
    }

    @Test
    fun landmarkAtTheTurnIsAt() {
        val l = EverydayLandmarks.pick(route, turnAt, listOf(cand(LandmarkKind.TEMPLE, 505.0, -15.0, "Shiv Mandir")), turnSide = 1)
        assertEquals(LandmarkRelation.AT, l?.relation)
        assertEquals("at the Shiv Mandir", metric.landmark(l!!))
    }

    @Test
    fun landmarkPastTheTurnIsBefore() {
        val l = EverydayLandmarks.pick(route, turnAt, listOf(cand(LandmarkKind.MALL, 535.0, 10.0, "Select Citywalk")))
        assertEquals(LandmarkRelation.BEFORE, l?.relation)
        assertEquals("before the Select Citywalk", metric.landmark(l!!))
    }

    @Test
    fun neverMoreThanFiftyMetresFromTheTurn() {
        assertNull(EverydayLandmarks.pick(route, turnAt, listOf(cand(LandmarkKind.BANK, 440.0, -10.0, "SBI", true))))
        assertNull(EverydayLandmarks.pick(route, turnAt, listOf(cand(LandmarkKind.BANK, 500.0, -45.0, "SBI", true))))
        assertNotNull(EverydayLandmarks.pick(route, turnAt, listOf(cand(LandmarkKind.BANK, 470.0, -10.0, "SBI", true))))
    }

    @Test
    fun namelessAreSkipped() {
        assertNull(EverydayLandmarks.pick(route, turnAt, listOf(cand(LandmarkKind.TEMPLE, 480.0, 5.0, null))))
        assertNull(EverydayLandmarks.pick(route, turnAt, listOf(cand(LandmarkKind.TEMPLE, 480.0, 5.0, "  "))))
    }

    @Test
    fun prefersBrandThenKindThenTurnSide() {
        val bank = cand(LandmarkKind.BANK, 470.0, -10.0, "HDFC Bank", true)
        val school = cand(LandmarkKind.SCHOOL, 490.0, -8.0, "DPS")
        assertEquals(LandmarkKind.BANK, EverydayLandmarks.pick(route, turnAt, listOf(school, bank), 1)?.kind)
        // Same kind and prominence: the one on the turn's side wins (right is y < 0 eastbound).
        val left = cand(LandmarkKind.TEMPLE, 480.0, 10.0, "Hanuman Mandir")
        val right = cand(LandmarkKind.TEMPLE, 480.0, -10.0, "Shiv Mandir")
        assertEquals("Shiv Mandir", EverydayLandmarks.pick(route, turnAt, listOf(left, right), 1)?.name)
        assertEquals("Hanuman Mandir", EverydayLandmarks.pick(route, turnAt, listOf(left, right), -1)?.name)
        // A metro station beats a bank of the same prominence.
        val bank2 = cand(LandmarkKind.BANK, 470.0, 10.0, "HDFC Bank", true)
        val metro = cand(LandmarkKind.METRO_STATION, 470.0, 10.0, "Rajiv Chowk", true)
        assertEquals(LandmarkKind.METRO_STATION, EverydayLandmarks.pick(route, turnAt, listOf(bank2, metro), 1)?.kind)
    }

    @Test
    fun twoBranchesOfTheSameNameAreAmbiguous() {
        val a = cand(LandmarkKind.BANK, 470.0, -10.0, "HDFC Bank", true)
        val b = cand(LandmarkKind.BANK, 530.0, 10.0, "HDFC Bank", true)
        assertNull(EverydayLandmarks.pick(route, turnAt, listOf(a, b)))
    }

    @Test
    fun sideOfRoad() {
        assertEquals(-1, EverydayLandmarks.sideOf(route, turnAt, at(450.0, 12.0)))
        assertEquals(1, EverydayLandmarks.sideOf(route, turnAt, at(450.0, -12.0)))
    }

    @Test
    fun notAtRampsMergesOrOnFastRoads() {
        assertTrue(EverydayLandmarks.allowedAt(ManeuverKind.TURN))
        assertTrue(!EverydayLandmarks.allowedAt(ManeuverKind.OFF_RAMP))
        assertTrue(!EverydayLandmarks.allowedAt(ManeuverKind.ON_RAMP))
        assertTrue(!EverydayLandmarks.allowedAt(ManeuverKind.MERGE))
        assertTrue(!EverydayLandmarks.allowedAt(ManeuverKind.ARRIVE))
        assertTrue(!EverydayLandmarks.allowedAt(ManeuverKind.TURN, stepMetres = 3000.0, stepSeconds = 100.0)) // 108 km/h
        assertTrue(EverydayLandmarks.allowedAt(ManeuverKind.TURN, stepMetres = 800.0, stepSeconds = 90.0)) // 32 km/h
    }

    @Test
    fun phrasing() {
        fun p(kind: LandmarkKind, name: String?, rel: LandmarkRelation = LandmarkRelation.AFTER) = metric.landmark(Landmark(kind, rel, name))
        assertEquals("after the HDFC Bank", p(LandmarkKind.BANK, "HDFC Bank"))
        assertEquals("after the SBI bank", p(LandmarkKind.BANK, "SBI"))
        assertEquals("at the temple", p(LandmarkKind.TEMPLE, null, LandmarkRelation.AT))
        assertEquals("after the Hanuman Mandir", p(LandmarkKind.TEMPLE, "Hanuman Mandir"))
        assertEquals("after the Rajiv Chowk metro station", p(LandmarkKind.METRO_STATION, "Rajiv Chowk"))
        assertEquals("after the Rajiv Chowk Metro Station", p(LandmarkKind.METRO_STATION, "Rajiv Chowk Metro Station"))
        assertEquals("after the McDonald's", p(LandmarkKind.RESTAURANT, "McDonald's"))
        // A long official name falls back to the noun.
        assertEquals("after the hospital", p(LandmarkKind.HOSPITAL, "All India Institute of Medical Sciences and Research Centre"))
        // The old kinds keep their phrasing.
        assertEquals("after the Shell fuel station", p(LandmarkKind.FUEL, "Shell"))
    }

    @Test
    fun turnCardLine() {
        val m = Maneuver(ManeuverKind.TURN, direction = TurnDirection.LEFT, roadName = "Main Road", landmark = Landmark(LandmarkKind.BANK, LandmarkRelation.AFTER, "HDFC Bank"))
        assertEquals("After the HDFC Bank", metric.landmarkLine(m))
        assertTrue(metric.spoken(m, 200.0).contains("after the HDFC Bank"))
        assertEquals("After the HDFC Bank", metric.build(m, 200.0).landmark)
        assertNull(metric.landmarkLine(m.copy(landmark = null)))
        assertNull(metric.landmarkLine(Maneuver(ManeuverKind.ARRIVE, landmark = m.landmark)))
    }

    @Test
    fun candidatesFromPackRows() {
        val c = EverydayLandmarks.candidateOf("HDFC Bank", "bank;b", at(0.0))!!
        assertEquals(LandmarkKind.BANK, c.kind)
        assertTrue(c.prominent)
        assertTrue(!EverydayLandmarks.candidateOf("Shiv Mandir", "temple", at(0.0))!!.prominent)
        assertNull(EverydayLandmarks.candidateOf("", "bank", at(0.0)))
        assertNull(EverydayLandmarks.candidateOf("X", "volcano", at(0.0)))
    }
}
