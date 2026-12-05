package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.places.PlaceRole
import org.orbitmaps.app.places.Places
import org.orbitmaps.app.places.PlacesData

/** Which saved places are on the map and in which colour (the sprites need a device). */
class SavedPinListsTest {
    private var n = 0
    private fun id() = "i${n++}"

    private fun data(): PlacesData {
        var d = Places.save(PlacesData(), "Flat", null, LngLat(4.0, 52.0), PlaceRole.HOME, 1, ::id)
        d = Places.save(d, "Loose star", null, LngLat(5.0, 52.0), PlaceRole.STARRED, 2, ::id)
        d = Places.createList(d, "Teal list", "teal", ::id)
        d = Places.createList(d, "Hidden list", "red", ::id)
        d = Places.saveToList(d, "In teal", null, LngLat(6.0, 52.0), d.listNamed("Teal list")!!.id, 3, ::id)
        d = Places.saveToList(d, "In hidden", null, LngLat(7.0, 52.0), d.listNamed("Hidden list")!!.id, 4, ::id)
        d = Places.saveToList(d, "In both", null, LngLat(8.0, 52.0), d.listNamed("Hidden list")!!.id, 5, ::id)
        d = Places.addToList(d, d.savedAt(LngLat(8.0, 52.0))!!.id, d.listNamed("Teal list")!!.id)
        return Places.setListOnMap(d, d.listNamed("Hidden list")!!.id, false)
    }

    @Test
    fun iconsFollowRoleAndListColour() {
        val d = data()
        fun icon(name: String) = SavedPins.iconOf(d, d.saved.first { it.name == name })
        assertEquals("orbit-saved-home", icon("Flat"))
        assertEquals("orbit-saved-star", icon("Loose star"))
        assertEquals("orbit-saved-list-teal", icon("In teal"))
        // A list switched off hides its places...
        assertNull(icon("In hidden"))
        // ...unless another list that is on holds them.
        assertEquals("orbit-saved-list-teal", icon("In both"))
    }

    @Test
    fun featuresCarryTheIconAndOmitHiddenPlaces() {
        val fc = JSONObject(SavedPins.features(data()))
        val features = fc.getJSONArray("features")
        val names = (0 until features.length()).map { features.getJSONObject(it).getJSONObject("properties").getString("name") }
        assertEquals(listOf("Flat", "Loose star", "In teal", "In both"), names)
        assertEquals("orbit-saved-list-teal", features.getJSONObject(2).getJSONObject("properties").getString("icon"))
    }

    @Test
    fun noListsKeepsTheOldBehaviour() {
        val d = Places.save(PlacesData(), "A", null, LngLat(1.0, 2.0), PlaceRole.STARRED, 1, ::id)
        assertEquals(SavedPins.features(d.saved), SavedPins.features(d))
        assertEquals(SavedPins.EMPTY, SavedPins.features(PlacesData()))
    }
}
