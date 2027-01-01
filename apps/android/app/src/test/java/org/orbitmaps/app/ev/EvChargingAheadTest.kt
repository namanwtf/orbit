package org.orbitmaps.app.ev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.search.categories.AlongRoutePlace
import org.orbitmaps.app.search.categories.CategoryPlace
import org.orbitmaps.app.search.categories.SearchCategory

/**
 * The EV mode's along-route charging ranking (ev/EvChargingAhead): de-duplicating the
 * same station mapped twice, reachable stops before out-of-range ones, and the
 * detour-based order of the existing along-route search within each group.
 */
class EvChargingAheadTest {
    private fun place(name: String, detail: String? = null) =
        CategoryPlace(name, kind = null, position = LngLat(4.9, 52.0), detail = detail, category = SearchCategory.EV_CHARGING)

    private fun at(name: String, aheadM: Double, offRouteM: Double) = AlongRoutePlace(place(name), aheadM, offRouteM)

    @Test
    fun theSameStationMappedTwiceIsCollapsedToTheNearerOne() {
        // A node and its mapped area within 150 m along the route: one station, the one nearer the route line.
        val byGap = EvChargingAhead.distinct(listOf(at("Hub", 1_000.0, 200.0), at("Hub pad", 1_050.0, 30.0)))
        assertEquals(1, byGap.size)
        assertEquals(30.0, byGap[0].offRouteM, 0.0)

        // Both carriageways of a services (same name) within the wider name window: also one.
        val byName = EvChargingAhead.distinct(listOf(at("Ionity", 2_000.0, 300.0), at("ionity", 2_600.0, 20.0)))
        assertEquals(1, byName.size)
        assertEquals(20.0, byName[0].offRouteM, 0.0)

        // Two different, well-separated stations stay; unnamed rows are not merged by name.
        assertEquals(2, EvChargingAhead.distinct(listOf(at("P", 1_000.0, 50.0), at("Q", 5_000.0, 50.0))).size)
        assertEquals(2, EvChargingAhead.distinct(listOf(at("", 2_000.0, 300.0), at("", 2_600.0, 20.0))).size)
    }

    @Test
    fun withoutACarEveryStopIsInRangeAndOrderedByDetour() {
        val a = at("A", 30_000.0, 500.0) // score 1000 + 0.02*30000 = 1600
        val b = at("B", 5_000.0, 100.0) //  score  200 + 0.02*5000  =  300
        val c = at("C", 80_000.0, 10.0) //  score   20 + 0.02*80000 = 1620
        val out = EvChargingAhead.stops(listOf(a, b, c))
        assertEquals(listOf("B", "A", "C"), out.map { it.place.name })
        assertTrue(out.all { it.inRange })
        assertTrue(out.all { it.chargeTherePct == null })
    }

    @Test
    fun aReachableStopComesBeforeAnOutOfRangeOneEvenWithABiggerDetour() {
        // 100 km range, 50% charge → 40 km usable with the 10% margin in hand.
        val car = EvCar(enabled = true, fullRangeM = 100_000.0, chargePct = 50)
        val d = at("D", 42_000.0, 0.0) //  just out of range, no detour → lowest score
        val e = at("E", 38_000.0, 400.0) // in range, bigger detour

        // Without a car, the smaller detour (D) leads.
        assertEquals(listOf("D", "E"), EvChargingAhead.stops(listOf(e, d)).map { it.place.name })

        // With the car, the one it can actually reach (E) leads, though its detour is larger.
        val ranked = EvChargingAhead.stops(listOf(e, d), car)
        assertEquals(listOf("E", "D"), ranked.map { it.place.name })
        assertTrue(ranked[0].inRange)
        assertFalse(ranked[1].inRange)
        // 50% − 38 km / 100 km → about 12% left on arriving at E.
        assertEquals(12, ranked[0].chargeTherePct)
    }

    @Test
    fun aLowBatteryStillListsChargersNoneInRange() {
        val car = EvCar(enabled = true, fullRangeM = 100_000.0, chargePct = 5) // below the 10% margin
        val out = EvChargingAhead.stops(listOf(at("Far", 9_000.0, 50.0), at("Near", 2_000.0, 50.0)), car)
        assertTrue(out.none { it.inRange })
        assertEquals(listOf("Near", "Far"), out.map { it.place.name }) // by detour/distance
        assertEquals(3, out[0].chargeTherePct) // 5% − 2 km / 100 km = 3%
    }

    @Test
    fun theListIsCappedAndEmptyInputIsEmpty() {
        val many = (1..12).map { at("S$it", it * 1_000.0, 100.0) }
        assertEquals(5, EvChargingAhead.stops(many, limit = 5).size)
        assertEquals(EvChargingAhead.DEFAULT_LIMIT, EvChargingAhead.stops(many).size)
        assertTrue(EvChargingAhead.stops(emptyList()).isEmpty())
        assertTrue(EvChargingAhead.stops(many, limit = 0).isEmpty())
    }
}
