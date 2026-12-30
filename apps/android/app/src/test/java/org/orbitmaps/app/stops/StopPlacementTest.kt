package org.orbitmaps.app.stops

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.map.RouteExtras
import org.orbitmaps.app.map.StopMarkers

class StopPlacementTest {
    private val a = LngLat(4.8900, 52.3700)
    private val b = LngLat(4.9000, 52.3600)
    private val dest = LngLat(4.8850, 52.3600)

    /** [p] moved [m] metres north. */
    private fun north(p: LngLat, m: Double) = p.copy(lat = p.lat + m / 111_195.0)

    @Test
    fun thePinOnTheNextStopTakesItsNumber() {
        val placed = StopMarkers.place(listOf(2 to a, 3 to b), pin = a, destination = dest)
        assertEquals(2, placed.pinNumber)
        assertTrue(placed.stops[0].merged)
        assertFalse(placed.stops[1].merged)
        // The merged stop stays in the source (its disc is filtered out by the layer).
        assertEquals(2, placed.stops.size)
    }

    @Test
    fun aPinApartFromEveryStopStaysPlain() {
        val placed = StopMarkers.place(listOf(1 to a), pin = north(a, StopMarkers.MERGE_M + 10), destination = dest)
        assertNull(placed.pinNumber)
        assertFalse(placed.stops[0].merged)
        assertNull(StopMarkers.place(listOf(1 to a), pin = null, destination = dest).pinNumber)
    }

    @Test
    fun onlyOneStopMergesIntoThePin() {
        val placed = StopMarkers.place(listOf(1 to a, 2 to north(a, 5.0)), pin = a, destination = null)
        assertEquals(1, placed.pinNumber)
        assertEquals(listOf(true, false), placed.stops.map { it.merged })
    }

    @Test
    fun aStopOnTheDestinationIsABadgeBesideIt() {
        val placed = StopMarkers.place(listOf(1 to a, 2 to north(dest, 40.0)), pin = null, destination = dest)
        assertEquals(listOf(false, true), placed.stops.map { it.badge })
        val far = StopMarkers.place(listOf(1 to north(dest, StopMarkers.BADGE_M + 20)), pin = null, destination = dest)
        assertFalse(far.stops[0].badge)
    }

    @Test
    fun aMergedStopIsNeverAlsoABadge() {
        val placed = StopMarkers.place(listOf(1 to dest), pin = dest, destination = dest)
        assertTrue(placed.stops[0].merged)
        assertFalse(placed.stops[0].badge)
    }

    @Test
    fun featuresCarryTheMergeAndBadgeFlags() {
        val placed = StopMarkers.place(listOf(1 to a, 2 to dest, 3 to b), pin = a, destination = dest)
        val f = JSONObject(StopMarkers.markerFeatures(placed.stops)).getJSONArray("features")
        assertEquals(3, f.length())
        val p0 = f.getJSONObject(0).getJSONObject("properties")
        val p1 = f.getJSONObject(1).getJSONObject("properties")
        val p2 = f.getJSONObject(2).getJSONObject("properties")
        assertEquals(1, p0.getInt(StopMarkers.NUMBER))
        assertTrue(p0.has(StopMarkers.MERGED))
        assertTrue(p1.has(StopMarkers.BADGE))
        assertFalse(p2.has(StopMarkers.MERGED) || p2.has(StopMarkers.BADGE))
    }

    @Test
    fun numbersWithoutASpriteNeverMerge() {
        val placed = StopMarkers.place(listOf(12 to a), pin = a, destination = null)
        assertNull(placed.pinNumber)
        assertTrue(placed.stops.isEmpty())
    }

    @Test
    fun thePinFeatureCarriesTheStopNumber() {
        assertEquals(RouteExtras.EMPTY, RouteExtras.pinFeature(null, 2))
        assertEquals(RouteExtras.point(a), RouteExtras.pinFeature(a, null))
        assertEquals(RouteExtras.point(a), RouteExtras.pinFeature(a, 0))
        val p = JSONObject(RouteExtras.pinFeature(a, 3))
        assertEquals(3, p.getJSONObject("properties").getInt(StopMarkers.NUMBER))
        assertEquals(4.89, p.getJSONObject("geometry").getJSONArray("coordinates").getDouble(0), 1e-6)
    }
}
