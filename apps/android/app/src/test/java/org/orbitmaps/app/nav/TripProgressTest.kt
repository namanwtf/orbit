package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.NavUi

class TripProgressTest {
    @Test
    fun drivenOnOneRouteIsItsLengthLessWhatIsLeft() {
        assertEquals(0f, TripProgress.fraction(0.0, 10_000.0, 10_000.0), 1e-6f)
        assertEquals(0.25f, TripProgress.fraction(0.0, 10_000.0, 7_500.0), 1e-6f)
        assertEquals(1f, TripProgress.fraction(0.0, 10_000.0, 0.0), 1e-6f)
    }

    @Test
    fun aRerouteKeepsTheProgressMadeAndItOnlyGrows() {
        // 7 km route; at 5 km left (2 km driven) a reroute gives a new 5 km route, at 3 km left another.
        var before = 0.0
        var length = 7_000.0
        val shown = ArrayList<Float>()
        for (left in listOf(7_000.0, 6_000.0, 5_000.0)) shown += TripProgress.fraction(before, length, left)
        before = TripProgress.carried(before, length, 5_000.0)
        assertEquals(2_000.0, before, 1e-9)
        length = 5_000.0
        for (left in listOf(5_000.0, 4_000.0, 3_000.0)) shown += TripProgress.fraction(before, length, left)
        before = TripProgress.carried(before, length, 3_000.0)
        length = 3_000.0
        for (left in listOf(3_000.0, 1_400.0, 0.0)) shown += TripProgress.fraction(before, length, left)
        for (i in 1 until shown.size) assertTrue("never goes back: $shown", shown[i] >= shown[i - 1] - 1e-6f)
        assertEquals(1f, shown.last(), 1e-6f)
        // The readings from the report (5.0 km, 3.0 km, 1.4 km left) now climb.
        assertTrue(shown[2] < shown[5] && shown[5] < shown[7])
    }

    @Test
    fun aLongerNewRouteNeverTakesAwayTheMetresDriven() {
        // A detour makes the trip longer, so the share can dip a little, but what was driven stays.
        var before = 0.0
        var driven = 0.0
        for ((length, leftAtReroute) in listOf(7_000.0 to 5_000.0, 5_600.0 to 3_000.0, 3_500.0 to 0.0)) {
            val now = before + TripProgress.driven(length, leftAtReroute)
            assertTrue(now >= driven)
            driven = now
            before = TripProgress.carried(before, length, leftAtReroute)
        }
        assertEquals(2_000.0 + 2_600.0 + 3_500.0, before, 1e-9)
    }

    @Test
    fun theSameDistanceLeftReadsTheSameAcrossAReroute() {
        val before = TripProgress.carried(0.0, 7_000.0, 5_000.0)
        val atReroute = TripProgress.fraction(0.0, 7_000.0, 5_000.0)
        val onNewRoute = TripProgress.fraction(before, 5_000.0, 5_000.0)
        assertEquals(atReroute, onNewRoute, 1e-6f)
    }

    @Test
    fun aRerouteBeforeAnyFixAddsNothing() {
        assertEquals(1_500.0, TripProgress.carried(1_500.0, 4_000.0, null), 1e-9)
    }

    @Test
    fun aNewLegBeforeItsFirstFixStillShowsTheTripDrivenSoFar() {
        // "Go there instead", a skipped stop or the next leg: the new route has no fix yet (no HUD),
        // and the rail must not drop to the bottom until it has one.
        val before = TripProgress.carried(0.0, 6_000.0, 2_000.0)
        assertEquals(4_000f / 9_000f, TripProgress.fraction(before, 5_000.0, null), 1e-6f)
        assertEquals(TripProgress.fraction(before, 5_000.0, 5_000.0), TripProgress.fraction(before, 5_000.0, null), 1e-6f)
        assertEquals(0f, TripProgress.fraction(0.0, 5_000.0, null), 0f)
    }

    @Test
    fun legsOfAMultiStopTripAccumulate() {
        var before = 0.0
        before = TripProgress.carried(before, 3_000.0, 0.0) // leg 1 to the first stop
        before = TripProgress.carried(before, 2_000.0, 0.0) // leg 2
        assertEquals(5_000.0, before, 1e-9)
        assertEquals(5_000.0 / 9_000.0, TripProgress.fraction(before, 4_000.0, 4_000.0).toDouble(), 1e-6)
        assertEquals(7_000.0 / 9_000.0, TripProgress.fraction(before, 4_000.0, 2_000.0).toDouble(), 1e-6)
        assertEquals(9_000.0, TripProgress.total(before, 4_000.0), 1e-9)
    }

    @Test
    fun aNewTripStartsAgainFromZero() {
        val fresh = NavUi()
        assertEquals(0.0, fresh.progressBeforeM, 0.0)
        assertEquals(0f, TripProgress.fraction(fresh.progressBeforeM, 8_000.0, 8_000.0), 1e-6f)
    }

    @Test
    fun zeroNegativeAndNotANumberAreSafe() {
        assertEquals(0f, TripProgress.fraction(0.0, 0.0, 0.0), 0f)
        assertEquals(0f, TripProgress.fraction(Double.NaN, Double.NaN, Double.NaN), 0f)
        assertEquals(0f, TripProgress.fraction(-5.0, -10.0, 3.0), 0f)
        assertEquals(1f, TripProgress.fraction(0.0, 1_000.0, -20.0), 0f)
        assertEquals(0f, TripProgress.fraction(0.0, 1_000.0, 5_000.0), 0f)
        assertEquals(0f, TripProgress.fraction(0.0, Double.POSITIVE_INFINITY, 10.0), 0f)
        assertEquals(1_000.0, TripProgress.carried(1_000.0, Double.NaN, 50.0), 1e-9)
        assertEquals(0.0, TripProgress.carried(Double.NaN, 100.0, 100.0), 1e-9)
        assertEquals(0.0, TripProgress.total(Double.NaN, -1.0), 0.0)
    }

    @Test
    fun percentForTalkBack() {
        assertEquals(0, TripProgress.percent(Float.NaN))
        assertEquals(62, TripProgress.percent(0.625f))
        assertEquals(100, TripProgress.percent(1.5f))
        assertEquals(0, TripProgress.percent(-0.2f))
    }
}
