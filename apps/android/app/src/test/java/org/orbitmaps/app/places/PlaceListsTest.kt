package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class PlaceListsTest {
    private val dam = LngLat(4.8922, 52.3731)
    private val gate = LngLat(77.2295, 28.6129)
    private var n = 0
    private fun id() = "id${n++}"

    /** A places.json as version 1 of the app wrote it (no lists, no notes). */
    private val v1 = """
        {"version":1,"keepRecents":true,
         "saved":[
           {"id":"a1","name":"Flat","kind":null,"lat":52.3731,"lon":4.8922,"role":"home","savedAt":1000},
           {"id":"a2","name":"Office","kind":"office","lat":52.3791,"lon":4.9003,"role":"work","savedAt":2000},
           {"id":"a3","name":"India Gate","kind":"monument","lat":28.6129,"lon":77.2295,"role":"starred","savedAt":3000}],
         "recents":[{"name":"Rijksmuseum","kind":"museum","lat":52.36,"lon":4.8852,"usedAt":4000}]}
    """.trimIndent()

    @Test
    fun versionOneFileMigratesLosslessly() {
        val d = PlacesJson.decode(v1)
        assertEquals(3, d.saved.size)
        assertEquals(SavedPlace("a1", "Flat", null, 52.3731, 4.8922, PlaceRole.HOME, 1000), d.saved[0])
        assertEquals(SavedPlace("a2", "Office", "office", 52.3791, 4.9003, PlaceRole.WORK, 2000), d.saved[1])
        assertEquals(SavedPlace("a3", "India Gate", "monument", 28.6129, 77.2295, PlaceRole.STARRED, 3000), d.saved[2])
        assertTrue(d.saved.all { it.note.isEmpty() && it.lists.isEmpty() })
        assertTrue(d.lists.isEmpty())
        assertEquals(listOf(RecentPlace("Rijksmuseum", "museum", 52.36, 4.8852, 4000)), d.recents)
        assertEquals(listOf(d.saved[2]), d.starred)
        // Written again it is version 2 and reads back the same.
        val text = PlacesJson.encode(d)
        assertEquals(2, org.json.JSONObject(text).getInt("version"))
        assertEquals(d, PlacesJson.decode(text))
    }

    @Test
    fun listsNotesAndMembershipRoundTrip() {
        var d = PlacesData()
        d = Places.createList(d, "Want to go", "teal", ::id)
        d = Places.createList(d, "Cafés", null, ::id)
        val want = d.listNamed("want to go")!!
        val cafes = d.listNamed("Cafés")!!
        d = Places.saveToList(d, "India Gate", "monument", gate, want.id, 5, ::id)
        d = Places.saveToList(d, "Blue Door", null, dam, cafes.id, 6, ::id)
        val gateId = d.savedAt(gate)!!.id
        d = Places.addToList(d, gateId, cafes.id)
        d = Places.setNote(d, gateId, "  go at sunset ")
        d = Places.setListOnMap(d, cafes.id, false)
        d = Places.setListColor(d, want.id, "pink")
        val back = PlacesJson.decode(PlacesJson.encode(d))
        assertEquals(d, back)
        assertEquals("go at sunset", back.savedAt(gate)!!.note)
        assertEquals(listOf(want.id, cafes.id), back.savedAt(gate)!!.lists)
        assertEquals(false, back.list(cafes.id)!!.onMap)
        assertEquals("pink", back.list(want.id)!!.color)
    }

    @Test
    fun readingIsLenientAboutLists() {
        val text = """{"version":2,"lists":[{"id":"l1","name":"A","color":"nope"},{"id":"l1","name":"dup"},{"id":"","name":"x"},{"name":"noid"}],
            "saved":[{"id":"p","name":"P","lat":1.0,"lon":2.0,"role":"starred","lists":["l1","ghost","l1"],"note":"n"}],"recents":[]}"""
        val d = PlacesJson.decode(text)
        assertEquals(listOf(PlaceList("l1", "A", ListColors.DEFAULT, true)), d.lists)
        assertEquals(listOf("l1"), d.saved[0].lists)
        assertEquals("n", d.saved[0].note)
    }

    @Test
    fun listEditsAreSane() {
        var d = PlacesData()
        d = Places.createList(d, "  ", null, ::id)
        assertTrue(d.lists.isEmpty())
        d = Places.createList(d, "Trips", "red", ::id)
        d = Places.createList(d, "trips", "red", ::id)
        assertEquals(1, d.lists.size)
        d = Places.createList(d, "Food", "red", ::id)
        val food = d.listNamed("Food")!!
        // A name in use is refused on rename.
        assertEquals(d, Places.renameList(d, food.id, "TRIPS"))
        d = Places.renameList(d, food.id, "Eats")
        assertEquals("Eats", d.list(food.id)!!.name)
        assertEquals(d, Places.setListColor(d, food.id, "not a colour"))
        // Deleting a list keeps its places.
        d = Places.saveToList(d, "X", null, dam, food.id, 1, ::id)
        val p = d.savedAt(dam)!!
        d = Places.deleteList(d, food.id)
        assertNull(d.list(food.id))
        assertEquals(emptyList<String>(), d.savedAt(dam)!!.lists)
        assertEquals(p.id, d.savedAt(dam)!!.id)
        // Unknown list: nothing happens.
        assertEquals(d, Places.addToList(d, p.id, "ghost"))
        assertEquals(d, Places.saveToList(d, "Y", null, gate, "ghost", 1, ::id))
    }

    @Test
    fun savingAgainKeepsNoteAndLists() {
        var d = Places.createList(PlacesData(), "L", null, ::id)
        val l = d.lists[0].id
        d = Places.saveToList(d, "India Gate", null, gate, l, 1, ::id)
        val pid = d.savedAt(gate)!!.id
        d = Places.setNote(d, pid, "note")
        d = Places.save(d, "India Gate (renamed)", "monument", gate, PlaceRole.HOME, 9, ::id)
        val p = d.savedAt(gate)!!
        assertEquals("note", p.note)
        assertEquals(listOf(l), p.lists)
        assertEquals(PlaceRole.HOME, p.role)
        assertEquals(1L, p.savedAt)
        d = Places.setRole(d, pid, PlaceRole.STARRED)
        assertEquals("note", d.savedAt(gate)!!.note)
    }

    @Test
    fun starredSectionHoldsOnlyPlacesInNoList() {
        var d = Places.save(PlacesData(), "Loose", null, dam, PlaceRole.STARRED, 1, ::id)
        d = Places.createList(d, "L", null, ::id)
        d = Places.saveToList(d, "Listed", null, gate, d.lists[0].id, 2, ::id)
        assertEquals(listOf("Loose"), d.starred.map { it.name })
        assertEquals(listOf("Listed"), d.inList(d.lists[0].id).map { it.name })
    }

    @Test
    fun colourFromHexPicksTheNearest() {
        assertEquals("teal", ListColors.fromHex("#0D9488"))
        assertEquals("red", ListColors.fromHex("#ff0000"))
        assertNull(ListColors.fromHex("red"))
        assertNotNull(ListColors.valid("amber"))
    }
}
