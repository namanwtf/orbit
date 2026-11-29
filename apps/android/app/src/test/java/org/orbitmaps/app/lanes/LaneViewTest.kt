package org.orbitmaps.app.lanes

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which maneuver the lane view shows, and that its GeoJSON is made once per maneuver. */
class LaneViewTest {
    private val ams = LaneFixtures.amsterdam()
    private val view = LaneView(ams.second, ams.third)

    @Test
    fun showsTheNextManeuverOnceItIsClose() {
        val a4 = view.maneuvers[3]!! // the A4 fork, motorway-like: from 1.2 km
        assertEquals(-1, view.select(a4.along - LaneView.SHOW_FAST_M - 50))
        assertEquals(3, view.select(a4.along - LaneView.SHOW_FAST_M + 50))
        assertEquals(3, view.select(a4.along - 10))
        // Passed: the next maneuver (the A9 exit, 3.4 km on) is not close yet.
        assertEquals(-1, view.select(a4.along + 10))
        val turn = view.maneuvers[0]!! // an urban turn: from 500 m
        assertEquals(-1, view.select(turn.along - LaneView.SHOW_URBAN_M - 20))
        assertEquals(0, view.select(turn.along - 100))
        // After the last maneuver, nothing.
        assertEquals(-1, view.select(ams.second.lineLength))
    }

    @Test
    fun geoJsonIsBuiltOncePerManeuverAndDrawing() {
        val drawing = LaneDrawing(country = "NL")
        val a = view.geoJson(3, drawing)
        assertSame(a, view.geoJson(3, drawing))
        val f = JSONObject(a).getJSONArray("features")
        val kinds = (0 until f.length()).map { f.getJSONObject(it).getJSONObject("properties").getString("k") }.groupingBy { it }.eachCount()
        assertEquals(5, kinds["lane"])
        assertEquals(1, kinds["sign"])
        assertTrue(kinds.getValue("arrow") >= 5)
        // Battery saver: the sign only.
        val saver = JSONObject(view.geoJson(3, drawing.copy(ribbon = false))).getJSONArray("features")
        assertEquals(1, saver.length())
        assertEquals(LaneGeoJson.EMPTY, view.geoJson(-1, drawing))
        assertEquals(LaneGeoJson.EMPTY, view.geoJson(10, drawing)) // the arrival
    }

    @Test
    fun theCountryComesFromTheAnswerElseFromTheMap() {
        fun sign(v: LaneView) = JSONObject(v.geoJson(3, LaneDrawing())).getJSONArray("features").let { f ->
            (0 until f.length()).map { f.getJSONObject(it).getJSONObject("properties") }.single { it.getString("k") == "sign" }
        }
        // The answer's admins say NL: blue motorway signs.
        assertEquals("orbit-sign-1f4e9a", sign(view).getString("bg"))
        assertEquals("A4\nSchiphol\nHaarlem\nRotterdam", sign(view).getString("text"))
        // Ferrostar's model alone has no country: the offline country table finds the Netherlands.
        assertEquals("orbit-sign-1f4e9a", sign(LaneView(ams.second, null)).getString("bg"))
    }
}
