package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.orbitmaps.app.places.PlaceRole
import org.orbitmaps.app.places.SavedPlace

/** The GeoJSON [SavedPins] feeds the map source (the symbol layer and sprites need a device). */
class SavedPinsTest {
    private fun place(name: String, role: PlaceRole, lat: Double, lon: Double) =
        SavedPlace(id = role.id, name = name, kind = null, lat = lat, lon = lon, role = role, savedAt = 1L)

    @Test
    fun emptyListIsTheSharedEmptyCollection() {
        assertEquals(SavedPins.EMPTY, SavedPins.features(emptyList()))
        // Same text as the other runtime sources so a style reload skips re-sending it.
        assertSame(SavedPins.EMPTY, SavedPins.features(emptyList()))
    }

    @Test
    fun aFeaturePerPlaceWithRoleNameAndCoordinates() {
        val places = listOf(
            place("Flat", PlaceRole.HOME, 52.3731, 4.8922),
            place("Office", PlaceRole.WORK, 52.3791, 4.9003),
            place("Rijksmuseum", PlaceRole.STARRED, 52.3600, 4.8852),
        )
        val fc = JSONObject(SavedPins.features(places))
        assertEquals("FeatureCollection", fc.getString("type"))
        val features = fc.getJSONArray("features")
        assertEquals(3, features.length())

        val home = features.getJSONObject(0)
        assertEquals("Feature", home.getString("type"))
        assertEquals("home", home.getJSONObject("properties").getString("role"))
        assertEquals("Flat", home.getJSONObject("properties").getString("name"))
        val geom = home.getJSONObject("geometry")
        assertEquals("Point", geom.getString("type"))
        // GeoJSON order is [lon, lat].
        assertEquals(4.8922, geom.getJSONArray("coordinates").getDouble(0), 1e-6)
        assertEquals(52.3731, geom.getJSONArray("coordinates").getDouble(1), 1e-6)

        assertEquals("work", features.getJSONObject(1).getJSONObject("properties").getString("role"))
        assertEquals("starred", features.getJSONObject(2).getJSONObject("properties").getString("role"))
    }

    @Test
    fun namesWithQuotesAndUnicodeStayValidJson() {
        val tricky = """Mum's "place" & café — 北京"""
        val fc = JSONObject(SavedPins.features(listOf(place(tricky, PlaceRole.STARRED, 39.9, 116.4))))
        assertEquals(tricky, fc.getJSONArray("features").getJSONObject(0).getJSONObject("properties").getString("name"))
    }
}
