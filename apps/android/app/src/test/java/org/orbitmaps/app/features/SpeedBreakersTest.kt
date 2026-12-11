package org.orbitmaps.app.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

/** Speed breakers on a car route (features/SpeedBreakers): on the line only, grouped within 100 m. */
class SpeedBreakersTest {
    // A straight route north along lon 77.2, about 2 km long (0.001° of latitude is about 111 m).
    private val line = listOf(LngLat(77.2, 28.6), LngLat(77.2, 28.609), LngLat(77.2, 28.618))

    private fun bump(at: Double, extra: String = "bump") = RouteFeature(RoadFeature("bump", LngLat(77.2, 28.6 + at / 111_195.0), "", extra), at)

    @Test
    fun aBumpOnTheLineIsMatchedOneThirtyMetresOffIsNot() {
        val m = RoadFeatures.parse(
            // On the line; 30 m east (lon +0.000307 at 28.6°N); 6 m east (still on the road).
            """{"v":1,"kinds":["bump"],"items":[["bump",77.2,28.605,"","bump"],["bump",77.200307,28.612,"","hump"],["bump",77.20006,28.615,"","table"]]}""",
        ).matchRoute(line)
        val rows = m.bumps.flatMap { it.rows }.map { it.feature.extra }
        assertEquals(listOf("bump", "table"), rows)
        assertEquals(2, m.bumps.size)
        // Bumps are not part of the features listed ahead (the highway panel, counts, the map).
        assertTrue(m.ahead.none { it.feature.kind == "bump" })
    }

    @Test
    fun bumpsWithin100mAlongTheRouteAreOneWarning() {
        val groups = SpeedBreakers.clusters(listOf(bump(500.0), bump(580.0), bump(670.0), bump(800.0), bump(1_500.0)))
        // 500, 580 and 670 chain (each under 100 m after the last); 800 is 130 m on: its own; 1500 alone.
        assertEquals(listOf(3, 1, 1), groups.map { it.rows.size })
        assertEquals(500.0, groups[0].start, 0.0)
        assertEquals(670.0, groups[0].end, 0.0)
        assertTrue(groups[0].several)
        assertFalse(groups[1].several)
    }

    @Test
    fun oneBumpMappedTwiceIsStillOne() {
        val groups = SpeedBreakers.clusters(listOf(bump(500.0), bump(504.0)))
        assertEquals(1, groups.size)
        assertFalse(groups[0].several)
    }

    @Test
    fun aPackWithoutBumpRowsHasNone() {
        val m = RoadFeatures.parse("""{"v":1,"items":[["camera",77.2,28.605,"","maxspeed=50"],["signals",77.2,28.606,"",""]]}""").matchRoute(line)
        assertTrue(m.bumps.isEmpty())
        assertTrue(SpeedBreakers.clusters(emptyList()).isEmpty())
    }

    @Test
    fun bumpsAtTheVeryStartOrEndAreLeftOut() {
        // The first and last 5 m are where the car stands or arrives, as for the other features.
        val m = RoadFeatures.parse("""{"v":1,"items":[["bump",77.2,28.6,"","bump"],["bump",77.2,28.618,"","bump"]]}""").matchRoute(line)
        assertTrue(m.bumps.isEmpty())
    }
}
