package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class PlacesTest {
    private val dam = LngLat(4.8922, 52.3731)
    private val rijks = LngLat(4.8852, 52.36)
    private val centraal = LngLat(4.9003, 52.3791)
    private var ids = 0
    private fun id() = "id${ids++}"

    // ---- Recents --------------------------------------------------------------------

    @Test
    fun newestFirst() {
        var d = PlacesData()
        d = Places.addRecent(d, "Dam", null, dam, 1)
        d = Places.addRecent(d, "Rijksmuseum", "museum", rijks, 2)
        d = Places.addRecent(d, "Centraal", "station", centraal, 3)
        assertEquals(listOf("Centraal", "Rijksmuseum", "Dam"), d.recents.map { it.name })
    }

    @Test
    fun samePlaceMovesUpInsteadOfRepeating() {
        var d = PlacesData()
        d = Places.addRecent(d, "Dam", null, dam, 1)
        d = Places.addRecent(d, "Rijksmuseum", null, rijks, 2)
        d = Places.addRecent(d, "Dam", null, dam, 3)
        assertEquals(listOf("Dam", "Rijksmuseum"), d.recents.map { it.name })
        assertEquals(3L, d.recents.first().usedAt)
    }

    @Test
    fun aPinOnTheSameSpotReplacesTheEntryAndTakesTheNewName() {
        var d = PlacesData()
        d = Places.addRecent(d, "Pinned place", null, dam, 1)
        // 5 m away, now with a name from the index.
        d = Places.addRecent(d, "Dam Square", "square", LngLat(dam.lon + 0.00007, dam.lat), 2)
        assertEquals(1, d.recents.size)
        assertEquals("Dam Square", d.recents.single().name)
        assertEquals("square", d.recents.single().kind)
    }

    @Test
    fun sameNameNearbyIsOnePlaceButFarAwayIsAnother() {
        var d = PlacesData()
        d = Places.addRecent(d, "Albert Heijn", "supermarket", dam, 1)
        // 100 m away, same name (another entrance of the same shop): one entry.
        d = Places.addRecent(d, "albert heijn", "supermarket", LngLat(dam.lon, dam.lat + 0.0009), 2)
        assertEquals(1, d.recents.size)
        // 2 km away: another branch, kept separately.
        d = Places.addRecent(d, "Albert Heijn", "supermarket", rijks, 3)
        assertEquals(2, d.recents.size)
        // Different names in the same building, 30 m apart: different places.
        d = Places.addRecent(d, "Cafe A", null, centraal, 4)
        d = Places.addRecent(d, "Cafe B", null, LngLat(centraal.lon + 0.00044, centraal.lat), 5)
        assertEquals(4, d.recents.size)
    }

    @Test
    fun keepsTwentyAndDropsTheOldest() {
        var d = PlacesData()
        for (i in 0 until 25) d = Places.addRecent(d, "P$i", null, LngLat(4.0 + i * 0.01, 52.0), i.toLong())
        assertEquals(PlacesData.MAX_RECENTS, d.recents.size)
        assertEquals("P24", d.recents.first().name)
        assertEquals("P5", d.recents.last().name)
        // Using an old one again brings it back to the top without growing the list.
        d = Places.addRecent(d, "P10", null, LngLat(4.10, 52.0), 100)
        assertEquals(PlacesData.MAX_RECENTS, d.recents.size)
        assertEquals("P10", d.recents.first().name)
        assertEquals(1, d.recents.count { it.name == "P10" })
    }

    @Test
    fun clearAndOff() {
        var d = PlacesData()
        d = Places.addRecent(d, "Dam", null, dam, 1)
        d = Places.addRecent(d, "Rijksmuseum", null, rijks, 2)
        d = Places.removeRecent(d, d.recents.first())
        assertEquals(listOf("Dam"), d.recents.map { it.name })
        assertTrue(Places.clearRecents(d).recents.isEmpty())
        val off = Places.setKeepRecents(d, false)
        assertTrue(off.recents.isEmpty())
        // While off nothing is remembered.
        assertSame(off, Places.addRecent(off, "Centraal", null, centraal, 3))
        val on = Places.setKeepRecents(off, true)
        assertEquals(1, Places.addRecent(on, "Centraal", null, centraal, 4).recents.size)
    }

    @Test
    fun invalidPositionsAreIgnored() {
        val d = PlacesData()
        assertSame(d, Places.addRecent(d, "x", null, LngLat(Double.NaN, 1.0), 1))
        assertSame(d, Places.addRecent(d, "x", null, LngLat(200.0, 1.0), 1))
        assertSame(d, Places.save(d, "x", null, LngLat(1.0, -95.0), PlaceRole.STARRED, 1, ::id))
    }

    // ---- Saved places -------------------------------------------------------------------

    @Test
    fun homeAndWorkAreSingle() {
        var d = PlacesData()
        d = Places.save(d, "Flat", null, dam, PlaceRole.HOME, 1, ::id)
        d = Places.save(d, "New flat", null, rijks, PlaceRole.HOME, 2, ::id)
        assertEquals("New flat", d.home?.name)
        assertEquals(1, d.saved.size)
        d = Places.save(d, "Office", null, centraal, PlaceRole.WORK, 3, ::id)
        assertEquals("Office", d.work?.name)
        assertEquals("New flat", d.home?.name)
    }

    @Test
    fun savingTheSameSpotAgainChangesTheEntry() {
        var d = PlacesData()
        d = Places.save(d, "Dam", "square", dam, PlaceRole.STARRED, 1, ::id)
        val first = d.saved.single()
        d = Places.save(d, "Dam", null, dam, PlaceRole.HOME, 2, ::id)
        val again = d.saved.single()
        assertEquals(first.id, again.id)
        assertEquals(PlaceRole.HOME, again.role)
        assertEquals("square", again.kind) // kept from the first save
        assertEquals(1L, again.savedAt)
        assertEquals(again, d.savedAt(LngLat(dam.lon + 0.0001, dam.lat), "Dam")) // 7 m away, same name
        assertNull(d.savedAt(rijks))
    }

    @Test
    fun starredAreMany() {
        var d = PlacesData()
        d = Places.save(d, "Dam", null, dam, PlaceRole.STARRED, 1, ::id)
        d = Places.save(d, "Rijksmuseum", null, rijks, PlaceRole.STARRED, 2, ::id)
        assertEquals(listOf("Dam", "Rijksmuseum"), d.starred.map { it.name })
    }

    @Test
    fun renameRemoveAndMove() {
        var d = PlacesData()
        d = Places.save(d, "Dam", null, dam, PlaceRole.STARRED, 1, ::id)
        d = Places.save(d, "Old home", null, rijks, PlaceRole.HOME, 2, ::id)
        val damId = d.starred.single().id
        d = Places.rename(d, damId, "  Dam Square  ")
        assertEquals("Dam Square", d.starred.single().name)
        assertEquals(d, Places.rename(d, damId, "   ")) // blank names are refused
        d = Places.setRole(d, damId, PlaceRole.HOME)
        assertEquals("Dam Square", d.home?.name)
        assertTrue("the previous home is replaced", d.saved.none { it.name == "Old home" })
        d = Places.remove(d, damId)
        assertTrue(d.saved.isEmpty())
    }

    @Test
    fun blankAndLongNames() {
        var d = Places.save(PlacesData(), "   ", null, dam, PlaceRole.STARRED, 1, ::id)
        assertEquals(Places.UNNAMED, d.saved.single().name)
        d = Places.save(PlacesData(), "x".repeat(500), null, dam, PlaceRole.STARRED, 1, ::id)
        assertEquals(Places.MAX_NAME, d.saved.single().name.length)
    }

    // ---- Share text ---------------------------------------------------------------------

    @Test
    fun shareTextIsPlainCoordinatesAndAGeoUri() {
        val t = PlaceShare.text("Dam Square", 52.3731, 4.8922)
        assertEquals("Dam Square\n52.37310, 4.89220\ngeo:52.37310,4.89220?q=52.37310,4.89220(Dam%20Square)", t)
        assertEquals("geo:-23.55050,-46.63330", PlaceShare.geoUri(-23.5505, -46.6333, null))
        // Labels that would break the URI are encoded, and the result reads back.
        val uri = PlaceShare.geoUri(28.6129, 77.2295, "India Gate (Rajpath) & more")
        val back = MapLinks.parse(uri) as LinkTarget.Point
        assertEquals("India Gate (Rajpath) & more", back.label)
        assertEquals(28.6129, back.lat, 1e-9)
        val hindi = MapLinks.parse(PlaceShare.geoUri(28.6129, 77.2295, "इंडिया गेट")) as LinkTarget.Point
        assertEquals("इंडिया गेट", hindi.label)
        // No web link, whatever the locale.
        assertTrue(!t.contains("http"))
        val de = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("52.37310, 4.89220", PlaceShare.coordinates(52.3731, 4.8922))
        } finally {
            java.util.Locale.setDefault(de)
        }
    }
}
