package org.orbitmaps.app.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

/** Railway level crossings matched onto a car's route (features/RailCrossings, RoadFeatures.matchRoute). */
class RailCrossingsTest {
    // 2 km due north along lon 77.2; 0.001 deg of latitude is about 111 m, 0.0001 deg of longitude about 9.8 m here.
    private val line = listOf(LngLat(77.2, 28.6), LngLat(77.2, 28.609), LngLat(77.2, 28.618))

    private fun rail(vararg rows: String) = RoadFeatures.parse("""{"v":1,"items":[${rows.joinToString(",")}]}""").matchRoute(line).rail

    @Test
    fun aRoadCrossingOnTheRouteLineIsMatched() {
        val r = rail("""["level_crossing",77.20005,28.605,"","road"]""")
        assertEquals(1, r.size)
        assertEquals(555.0, r[0].at, 5.0)
        assertTrue(r[0].offset < 6.0)
    }

    @Test
    fun aCrossingThirtyMetresOffTheLineIsNot() {
        // A railway beside the road: its crossing 30 m to the side is another road's.
        assertTrue(rail("""["level_crossing",77.20031,28.605,"","road"]""").isEmpty())
        // 12 m is the limit (the crossing is a node of the road itself).
        assertTrue(rail("""["level_crossing",77.20014,28.605,"","road"]""").isEmpty())
        assertEquals(1, rail("""["level_crossing",77.20011,28.605,"","road"]""").size)
    }

    @Test
    fun aFootpathCrossingIsNeverACars() {
        assertTrue(rail("""["level_crossing",77.2,28.605,"","foot"]""").isEmpty())
        assertFalse(RailCrossings.isRoad(RoadFeature("level_crossing", LngLat(77.2, 28.605), "", "foot")))
        assertFalse(RailCrossings.isRoad(RoadFeature("steps", LngLat(77.2, 28.605), "", "")))
        // A footpath crossing stays a walking note.
        val walk = RoadFeatures.parse("""{"v":1,"items":[["level_crossing",77.2,28.605,"","foot"]]}""").matchRoute(line).walk
        assertEquals(1, walk.size)
    }

    @Test
    fun packsBuiltBeforeTheMarkCountOnlyOnTheLine() {
        // Extra "" (either kind of crossing): on the line it counts, 30 m off it does not.
        assertEquals(1, rail("""["level_crossing",77.2,28.605,"",""]""").size)
        assertTrue(rail("""["level_crossing",77.20031,28.605,"",""]""").isEmpty())
    }

    @Test
    fun rowsWithinFiftyMetresAreOneCrossing() {
        // Two tracks 22 m apart, and a footpath crossing beside the road in an old pack: one crossing, the row on the line.
        val r = rail(
            """["level_crossing",77.20008,28.6050,"",""]""",
            """["level_crossing",77.2,28.6052,"","road"]""",
            """["level_crossing",77.2,28.6120,"","road"]""",
        )
        assertEquals(2, r.size)
        assertEquals(LngLat(77.2, 28.6052), r[0].feature.position)
        assertEquals(1_332.0, r[1].at, 5.0)
    }

    @Test
    fun crossingsStayOutOfTheOtherCarFeatures() {
        // The camera chip, highway panel, voice landmarks and map markers of a drive see no new rows.
        val m = RoadFeatures.parse("""{"v":1,"items":[["level_crossing",77.2,28.605,"","road"]]}""").matchRoute(line)
        assertTrue(m.ahead.isEmpty())
        assertEquals(1, m.rail.size)
    }

    @Test
    fun notAtTheVeryStartOrEndOfTheRoute() {
        assertTrue(rail("""["level_crossing",77.2,28.6,"","road"]""", """["level_crossing",77.2,28.618,"","road"]""").isEmpty())
    }
}
