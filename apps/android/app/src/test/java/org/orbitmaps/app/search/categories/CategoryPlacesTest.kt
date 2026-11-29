package org.orbitmaps.app.search.categories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.ui.alongRouteText
import kotlin.math.abs
import kotlin.math.cos

/** Nearest and along-route ranking on hand-placed fixtures (metres converted at the fixture's latitude). */
class CategoryPlacesTest {
    private val lat0 = 52.37
    private val mPerDegLon = 111_320.0 * cos(Math.toRadians(lat0))
    private val mPerDegLat = 110_540.0

    /** A point [east] m east and [north] m north of (4.85, 52.37). */
    private fun at(east: Double, north: Double) = LngLat(4.85 + east / mPerDegLon, lat0 + north / mPerDegLat)

    /** A road heading east for 8 km, a vertex every 100 m. */
    private val line = (0..80).map { at(it * 100.0, 0.0) }
    private val cum = cumulative(line)

    private fun fuel(name: String, p: LngLat) = RoadFeature("fuel", p, name, "")

    private val places = CategoryPlaces.build(
        CategoryCandidates.EMPTY,
        listOf(
            fuel("Behind", at(500.0, 50.0)),
            fuel("Close detour", at(3_000.0, 300.0)),
            fuel("On the road", at(4_000.0, 10.0)),
            fuel("Far ahead", at(7_500.0, 0.0)),
            fuel("Too far off", at(5_000.0, 1_500.0)),
            fuel("South side", at(2_500.0, -150.0)),
        ),
    )

    @Test
    fun nearestIsSortedByDistanceWithDirection() {
        val from = at(3_000.0, 0.0)
        val hits = places.nearest(SearchCategory.FUEL, from, limit = 3)
        assertEquals(listOf("Close detour", "South side", "On the road"), hits.map { it.place.name })
        assertEquals(300.0, hits[0].distanceM, 3.0)
        assertEquals("N", Compass.point(hits[0].bearingDeg))
        assertEquals("W", Compass.point(hits[1].bearingDeg))
        assertTrue(hits.zipWithNext().all { (a, b) -> a.distanceM <= b.distanceM })
        assertTrue(places.nearest(SearchCategory.FUEL, from, maxM = 100.0).isEmpty())
        assertTrue(places.nearest(SearchCategory.COFFEE, from).isEmpty())
    }

    @Test
    fun alongRouteKeepsPlacesAheadWithinTheCorridor() {
        val hits = places.alongRoute(SearchCategory.FUEL, line, cum, travelled = 2_000.0)
        val names = hits.map { it.place.name }
        assertTrue("Behind" !in names)
        assertTrue("Too far off" !in names)
        // ranked by detour (twice the distance off the route) plus a little for distance ahead
        assertEquals(listOf("On the road", "Far ahead", "South side", "Close detour"), names)
        val close = hits.first { it.place.name == "Close detour" }
        assertEquals(1_000.0, close.aheadM, 5.0)
        assertEquals(300.0, close.offRouteM, 3.0)
        assertEquals(600.0, close.detourM, 6.0)
        val south = hits.first { it.place.name == "South side" }
        assertEquals(500.0, south.aheadM, 5.0)
        assertEquals(150.0, south.offRouteM, 3.0)
    }

    @Test
    fun corridorAndMinimumAhead() {
        val narrow = places.alongRoute(SearchCategory.FUEL, line, cum, travelled = 2_000.0, corridorM = 200.0)
        assertEquals(listOf("On the road", "Far ahead", "South side"), narrow.map { it.place.name })
        val later = places.alongRoute(SearchCategory.FUEL, line, cum, travelled = 2_450.0, minAheadM = 100.0)
        assertTrue("South side" !in later.map { it.place.name }) // 50 m ahead: being passed now
        // a route preview looks from the start
        assertEquals(5, places.alongRoute(SearchCategory.FUEL, line, cum, travelled = 0.0).size)
    }

    @Test
    fun midSegmentStartAndShortRoutes() {
        // the car halfway along a 100 m segment: a place just behind it is behind
        val p = CategoryPlaces.build(CategoryCandidates.EMPTY, listOf(fuel("Just behind", at(2_030.0, 20.0)), fuel("Just ahead", at(2_080.0, 20.0))))
        val hits = p.alongRoute(SearchCategory.FUEL, line, cum, travelled = 2_050.0)
        assertEquals(listOf("Just ahead"), hits.map { it.place.name })
        assertEquals(30.0, hits[0].aheadM, 4.0)
        assertTrue(p.alongRoute(SearchCategory.FUEL, line.take(1), cum.copyOf(1), 0.0).isEmpty())
        assertTrue(CategoryPlaces.EMPTY.alongRoute(SearchCategory.FUEL, line, cum, 0.0).isEmpty())
    }

    @Test
    fun aLoopRouteCountsTheClosestPass() {
        // out east 2 km, north 1 km, back west: a place near the return leg
        val loop = (0..20).map { at(it * 100.0, 0.0) } + (1..10).map { at(2_000.0, it * 100.0) } + (1..20).map { at(2_000.0 - it * 100.0, 1_000.0) }
        val loopCum = cumulative(loop)
        val p = CategoryPlaces.build(CategoryCandidates.EMPTY, listOf(fuel("North", at(1_000.0, 950.0))))
        val hit = p.alongRoute(SearchCategory.FUEL, loop, loopCum, 0.0).single()
        assertEquals(50.0, hit.offRouteM, 3.0)
        assertEquals(4_000.0, hit.aheadM, 10.0)
    }

    @Test
    fun copyReadsAheadAndOffRoute() {
        val place = CategoryPlace("Shell", null, at(0.0, 0.0), null, SearchCategory.FUEL)
        assertEquals("1.2 km ahead · 300 m off route", alongRouteText(AlongRoutePlace(place, 1_200.0, 300.0), Units(UnitSystem.METRIC)))
        assertEquals("0.7 mi ahead · 80 ft off route", alongRouteText(AlongRoutePlace(place, 1_200.0, 25.0), Units(UnitSystem.IMPERIAL, "US")))
        assertEquals("12 km ahead · 0 m off route", alongRouteText(AlongRoutePlace(place, 12_000.0, 0.0), Units(UnitSystem.METRIC)))
    }

    @Test
    fun theGridFindsTheSameAsABruteForceScan() {
        // random places around a diagonal route; the grid must not miss any within the corridor
        val rnd = java.util.Random(7)
        val diag = (0..60).map { at(it * 120.0, it * 90.0) }
        val diagCum = cumulative(diag)
        val feats = (0 until 3_000).map { fuel("p$it", at(rnd.nextDouble() * 9_000 - 500, rnd.nextDouble() * 7_000 - 500)) }
        val p = CategoryPlaces.build(CategoryCandidates.EMPTY, feats)
        val got = p.alongRoute(SearchCategory.FUEL, diag, diagCum, travelled = 1_500.0, corridorM = 800.0, limit = 10_000).associateBy { it.place.name }
        var expected = 0
        for (f in feats) {
            val (off, along) = org.orbitmaps.app.geo.projectOnLine(diag, diagCum, f.position)
            // brute force on the whole line; skip borderline cases where the two projections round differently
            if (along < 1_500.0 + 1 || abs(off - 800.0) < 2) continue
            if (off <= 800.0) {
                expected++
                val hit = got[f.label]
                assertTrue("missed ${f.label} at $off m", hit != null)
                assertEquals(off, hit!!.offRouteM, 1.0)
            }
        }
        assertTrue(expected > 300)
    }
}
