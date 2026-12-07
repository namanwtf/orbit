package org.orbitmaps.app.places

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.Place
import org.orbitmaps.app.geo.LngLat
import java.io.File

/**
 * A place next to a saved place is not that place (report: a cafe 10 m from Home
 * showed as Home, and saving it moved and renamed Home), and Private mode keeps
 * no recent destinations.
 */
class SamePlaceTest {
    private val home = LngLat(4.8922, 52.3731)
    // About 10 m east of Home.
    private val cafe = LngLat(4.8922 + 0.000147, 52.3731)
    // About 1 m east of Home.
    private val sameSpot = LngLat(4.8922 + 0.000015, 52.3731)
    private var ids = 0
    private fun id() = "id${ids++}"

    @Test
    fun aDifferentlyNamedPlaceNextDoorIsNotTheSavedPlace() {
        val d = Places.save(PlacesData(), "Home sweet home", null, home, PlaceRole.HOME, 1, ::id)
        assertNull(d.savedAt(cafe, "Corner Cafe"))
        assertNull(d.savedAt(cafe))
        // The same name close by, or the very spot whatever the name: it is.
        assertEquals(d.home, d.savedAt(cafe, "home SWEET home"))
        assertEquals(d.home, d.savedAt(sameSpot, "Corner Cafe"))
        assertEquals(d.home, d.savedAt(sameSpot))
        // The same name further than 15 m is another place.
        assertNull(d.savedAt(LngLat(home.lon + 0.0003, home.lat), "Home sweet home"))
    }

    @Test
    fun savingTheCafeNextDoorLeavesHomeAlone() {
        var d = Places.save(PlacesData(), "Home sweet home", null, home, PlaceRole.HOME, 1, ::id)
        d = Places.save(d, "Corner Cafe", "cafe", cafe, PlaceRole.STARRED, 2, ::id)
        assertEquals(2, d.saved.size)
        assertEquals("Home sweet home", d.home!!.name)
        assertEquals(home.lat, d.home!!.lat, 0.0)
        assertEquals(home.lon, d.home!!.lon, 0.0)
        // Saving the cafe into a list makes a new place too.
        d = Places.createList(d, "Coffee", null, ::id)
        d = Places.saveToList(d, "Other Cafe", null, LngLat(home.lon, home.lat + 0.0001), d.listNamed("Coffee")!!.id, 3, ::id)
        assertEquals(3, d.saved.size)
        assertTrue(d.home!!.lists.isEmpty())
    }

    @Test
    fun anImportedNeighbourIsAddedNotMerged() {
        val d = Places.save(PlacesData(), "Flat", null, home, PlaceRole.HOME, 1, ::id)
        val r = PlacesMerge.apply(
            d,
            listOf(
                ImportItem("Corner Cafe", cafe.lat, cafe.lon, note = "good coffee"),
                ImportItem("FLAT", home.lat + 0.00009, home.lon, note = "mine"), // 10 m north
                ImportItem("Anything", sameSpot.lat, sameSpot.lon),
            ),
            emptyList(), 5, ::id,
        )
        assertEquals(1, r.added)
        assertEquals(2, r.merged)
        assertEquals("Flat", r.data.home!!.name)
        assertEquals("mine", r.data.home!!.note)
        assertEquals("good coffee", r.data.saved.single { it.name == "Corner Cafe" }.note)
    }

    @Test
    fun aRecentNeighbourIsKeptApart() {
        var d = PlacesData()
        d = Places.addRecent(d, "Corner Cafe", null, cafe, 1)
        d = Places.addRecent(d, "Bakery", null, home, 2)
        assertEquals(listOf("Bakery", "Corner Cafe"), d.recents.map { it.name })
        // The very spot is one entry whatever the name.
        d = Places.addRecent(d, "Bakery & Co", null, sameSpot, 3)
        assertEquals(listOf("Bakery & Co", "Corner Cafe"), d.recents.map { it.name })
    }

    @Test
    fun privateModeKeepsNoRecentDestination() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dir = File.createTempFile("private-recents", "").apply { delete(); mkdirs() }
        var private = true
        try {
            val book = PlacesBook(scope, dir, Dispatchers.IO, clock = { 1000 }, privateMode = { private })
            book.awaitLoaded()
            book.remember(Place("Clinic", null, home))
            assertTrue(book.data.value.recents.isEmpty())
            private = false
            book.remember(Place("Bakery", null, cafe))
            assertEquals(listOf("Bakery"), book.data.value.recents.map { it.name })
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }
}
