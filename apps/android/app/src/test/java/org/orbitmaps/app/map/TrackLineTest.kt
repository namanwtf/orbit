package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

/** The GeoJSON [TrackLine] feeds the map source (the line layer itself needs a device). */
class TrackLineTest {
    @Test
    fun emptyForNullOrTooFewPoints() {
        assertEquals(TrackLine.EMPTY, TrackLine.line(null))
        assertEquals(TrackLine.EMPTY, TrackLine.line(emptyList()))
        assertEquals(TrackLine.EMPTY, TrackLine.line(listOf(LngLat(4.89, 52.37))))
        // Same text as the other runtime sources so a style reload skips re-sending it.
        assertSame(TrackLine.EMPTY, TrackLine.line(null))
    }

    @Test
    fun lineFeatureHasCoordinatesInGeoJsonOrder() {
        val json = TrackLine.line(listOf(LngLat(4.8922, 52.3731), LngLat(4.8930, 52.3740)))
        val feature = JSONObject(json)
        assertEquals("Feature", feature.getString("type"))
        val geom = feature.getJSONObject("geometry")
        assertEquals("LineString", geom.getString("type"))
        val coords = geom.getJSONArray("coordinates")
        assertEquals(2, coords.length())
        // [lon, lat]
        assertEquals(4.8922, coords.getJSONArray(0).getDouble(0), 1e-6)
        assertEquals(52.3731, coords.getJSONArray(0).getDouble(1), 1e-6)
    }

    @Test
    fun trackColoursAreDistinctFromTheRouteBlue() {
        // The route line is #3b82f6; the track must not read as the route.
        assertEquals("#a78bfa", TrackLine.trackColor(MapTheme.NIGHT))
        assertEquals("#7c3aed", TrackLine.trackColor(MapTheme.DAY))
    }
}
