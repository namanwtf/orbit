package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class RouteBadgesTest {
    @Test
    fun labelsTheDifferenceToTheSelectedRoute() {
        assertEquals("+3 min", RouteBadges.label(180.0))
        assertEquals("+3 min", RouteBadges.label(170.0))
        assertEquals("−2 min", RouteBadges.label(-125.0))
        assertEquals("Same time", RouteBadges.label(20.0))
        assertEquals("Same time", RouteBadges.label(-29.0))
        assertEquals("+1 h", RouteBadges.label(3600.0))
        assertEquals("+1 h 5 min", RouteBadges.label(3900.0))
    }

    /** Two routes from A to B: straight east, and one that bows north in the middle. */
    private val straight = (0..100).map { LngLat(4.80 + it * 0.002, 52.37) }
    private val bowed = (0..100).map { i -> LngLat(4.80 + i * 0.002, 52.37 + 0.01 * Math.sin(Math.PI * i / 100)) }

    @Test
    fun theBadgeSitsWhereTheAlternativeIsFarthestFromTheSelectedRoute() {
        val at = RouteBadges.anchor(bowed, straight)
        assertNotNull(at)
        // The bow's top: half way along, about 1.1 km north.
        assertEquals(4.90, at!!.lon, 0.005)
        assertEquals(52.38, at.lat, 0.0005)
        // The same road: no badge on top of the selected route.
        assertNull(RouteBadges.anchor(straight, straight))
        assertNull(RouteBadges.anchor(emptyList(), straight))
    }

    @Test
    fun oneBadgePerOtherRoute() {
        val json = JSONObject(RouteBadges.geoJson(listOf(straight, bowed), listOf(600.0, 780.0), selected = 0))
        val f = json.getJSONArray("features")
        assertEquals(1, f.length())
        assertEquals("+3 min", f.getJSONObject(0).getJSONObject("properties").getString(RouteBadges.TEXT))
        // The bowed one selected: the straight one is three minutes faster.
        val back = JSONObject(RouteBadges.geoJson(listOf(straight, bowed), listOf(600.0, 780.0), selected = 1)).getJSONArray("features")
        assertEquals("−3 min", back.getJSONObject(0).getJSONObject("properties").getString(RouteBadges.TEXT))
        // A single route (navigating): none.
        assertEquals(0, JSONObject(RouteBadges.geoJson(listOf(straight), listOf(600.0), selected = 0)).getJSONArray("features").length())
        assertTrue(RouteBadges.geoJson(emptyList(), emptyList(), 0).contains("\"features\":[]"))
    }
}
