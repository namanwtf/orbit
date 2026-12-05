package org.orbitmaps.app.stops

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.map.StopMarkers

class StopMarkersTest {
    @Test
    fun noStopsIsTheEmptyCollection() {
        assertEquals(StopMarkers.EMPTY, StopMarkers.features(emptyList()))
    }

    @Test
    fun aFeatureCarriesTheStopNumber() {
        val json = JSONObject(StopMarkers.features(listOf(2 to LngLat(4.5, 52.25), 3 to LngLat(5.0, 53.0))))
        val f = json.getJSONArray("features")
        assertEquals(2, f.length())
        assertEquals(2, f.getJSONObject(0).getJSONObject("properties").getInt("n"))
        val coords = f.getJSONObject(0).getJSONObject("geometry").getJSONArray("coordinates")
        assertEquals(4.5, coords.getDouble(0), 1e-9)
        assertEquals(52.25, coords.getDouble(1), 1e-9)
        assertEquals(3, f.getJSONObject(1).getJSONObject("properties").getInt("n"))
    }

    @Test
    fun numbersWithoutASpriteAreLeftOut() {
        assertEquals(StopMarkers.EMPTY, StopMarkers.features(listOf(0 to LngLat(1.0, 1.0), 10 to LngLat(2.0, 2.0))))
    }
}
