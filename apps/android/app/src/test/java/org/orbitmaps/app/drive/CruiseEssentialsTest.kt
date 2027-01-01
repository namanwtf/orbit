package org.orbitmaps.app.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat

class CruiseEssentialsTest {
    private fun rf(kind: String, at: Double, label: String = "") =
        RouteFeature(RoadFeature(kind, LngLat(0.0, 0.0), label, ""), at)

    private fun kinds(list: List<CruiseEssential>) = list.map { it.kind }

    @Test
    fun theNearestOfEachEssentialKindIsKeptNearestFirst() {
        val ahead = listOf(
            rf("camera", 100.0),          // not an essential
            rf("fuel", 500.0, "BP"),
            rf("charging", 800.0, "Ionity"),
            rf("fuel", 1_200.0, "Shell"), // a farther fuel: dropped, one per kind
            rf("services", 1_500.0, "Helong"),
        )
        val got = CruiseEssentials.select(ahead, rangeM = 5_000.0, max = 3)
        assertEquals(listOf(CruiseEssentials.Kind.FUEL, CruiseEssentials.Kind.CHARGING, CruiseEssentials.Kind.REST), kinds(got))
        assertEquals(500.0, got[0].distanceM, 0.01)
        assertEquals("BP", got[0].name)
    }

    @Test
    fun servicesAndRestAreaBothCountAsRestAndOnlyTheNearestStays() {
        val ahead = listOf(rf("rest_area", 300.0, "Lay-by"), rf("services", 900.0, "Helong"))
        val got = CruiseEssentials.select(ahead, rangeM = 5_000.0, max = 3)
        assertEquals(listOf(CruiseEssentials.Kind.REST), kinds(got))
        assertEquals("Lay-by", got[0].name)
    }

    @Test
    fun theSetIsCappedToMaxNearestFirst() {
        val ahead = listOf(rf("fuel", 500.0), rf("charging", 800.0), rf("services", 1_500.0))
        val capped = CruiseEssentials.select(ahead, rangeM = 5_000.0, max = 1)
        assertEquals(1, capped.size)
        assertEquals(CruiseEssentials.Kind.FUEL, capped[0].kind)
        assertTrue(CruiseEssentials.select(ahead, rangeM = 5_000.0, max = 0).isEmpty())
    }

    @Test
    fun whatIsBeyondTheRangeIsLeftOut() {
        val ahead = listOf(rf("fuel", 500.0), rf("charging", 4_000.0))
        val got = CruiseEssentials.select(ahead, rangeM = 1_000.0, max = 3)
        assertEquals(listOf(CruiseEssentials.Kind.FUEL), kinds(got))
    }

    @Test
    fun emptyInEmptyOut() {
        assertTrue(CruiseEssentials.select(emptyList(), rangeM = 5_000.0, max = 3).isEmpty())
    }
}
