package org.orbitmaps.app.map

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.junit.Test

/** The pan-vs-zoom/tilt decision: a pinch keeps the centre in place, a pan moves it. */
class GestureClassifierTest {
    private val amsterdam = LngLat(4.9, 52.37)

    @Test
    fun aPinchThatKeepsTheCentreIsNotAPan() {
        // Same centre, only the zoom changed (a pinch from 15 to 18): never a pan, however far it zooms.
        assertFalse(GestureClassifier.isPan(amsterdam, amsterdam, 15.0))
        assertFalse(GestureClassifier.isPan(amsterdam, amsterdam, 18.0))
        // A tiny wobble of a few pixels during the pinch still is not a pan.
        val mpp = GestureClassifier.metersPerPixel(amsterdam.lat, 17.0)
        val wobble = LngLat(amsterdam.lon + (5 * mpp) / (111_320 * Math.cos(amsterdam.lat * Math.PI / 180)), amsterdam.lat)
        assertFalse(GestureClassifier.isPan(amsterdam, wobble, 17.0))
    }

    @Test
    fun dragThatMovesTheCentreIsAPan() {
        // A clear drag across the screen (well over the pixel threshold) at a street zoom.
        val mpp = GestureClassifier.metersPerPixel(amsterdam.lat, 16.0)
        val far = LngLat(amsterdam.lon + (200 * mpp) / (111_320 * Math.cos(amsterdam.lat * Math.PI / 180)), amsterdam.lat)
        assertTrue(GestureClassifier.isPan(amsterdam, far, 16.0))
    }

    @Test
    fun theThresholdIsInScreenPixelsNotMetres() {
        // The same ground distance is a pan when zoomed in (many pixels) but not when zoomed far out.
        val north = LngLat(amsterdam.lon, amsterdam.lat + 0.0005) // ~55 m
        assertTrue(haversine(amsterdam, north) > 40.0)
        assertTrue(GestureClassifier.isPan(amsterdam, north, 18.0)) // zoomed in: many pixels
        assertFalse(GestureClassifier.isPan(amsterdam, north, 9.0)) // zoomed out: a pixel or two
    }

    @Test
    fun aDegenerateZoomNeverThrows() {
        assertFalse(GestureClassifier.isPan(amsterdam, amsterdam, Double.NEGATIVE_INFINITY))
    }
}
