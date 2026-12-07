package org.orbitmaps.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkImportFixesTest {
    private fun point(link: String): LinkTarget.Point {
        val t = MapLinks.parse(link)
        assertTrue("$link gave $t", t is LinkTarget.Point)
        return t as LinkTarget.Point
    }

    @Test
    fun aStrayPercentInTheGeoLabelKeepsTheCoordinates() {
        val p = point("geo:0,0?q=52.37,4.89(100% Pure)")
        assertEquals(52.37, p.lat, 1e-9)
        assertEquals(4.89, p.lon, 1e-9)
        // The badly escaped text is not shown as the name.
        assertNull(p.label)
        // Escaped properly, the label is kept as before.
        assertEquals("100% Pure", point("geo:0,0?q=52.37,4.89(100%25%20Pure)").label)
        // Broken text with no coordinates still says it has no position.
        assertEquals(MapLinks.NO_POSITION, (MapLinks.parse("geo:0,0?q=%E0%A5") as LinkTarget.Unresolved).reason)
        assertEquals(MapLinks.NO_POSITION, (MapLinks.parse("geo:0,0?q=0,0(50% off)") as LinkTarget.Unresolved).reason)
    }

    private val code = "8FVC9G8F+6X"
    private val zurich = PlusCode.decode(code)!!

    private fun assertZurich(link: String) {
        val p = point(link)
        assertEquals(zurich.lat, p.lat, 1e-9)
        assertEquals(zurich.lon, p.lon, 1e-9)
    }

    @Test
    fun googlePlusCodeLinksAreDecodedNotSearched() {
        assertZurich("https://www.google.com/maps/place/8FVC9G8F%2B6X")
        assertZurich("https://www.google.com/maps/place/8FVC9G8F+6X")
        assertZurich("https://www.google.com/maps/search/8FVC9G8F%2B6X")
        assertZurich("https://www.google.com/maps?q=8FVC9G8F+6X")
        assertZurich("https://www.google.com/maps/search/?api=1&query=8FVC9G8F+6X")
        // Names with '+' for spaces are still names.
        assertEquals("India Gate", (MapLinks.parse("https://www.google.com/maps/place/India+Gate") as LinkTarget.Search).query)
        assertEquals("Cafe Central", (MapLinks.parse("https://www.google.com/maps?q=Cafe+Central") as LinkTarget.Search).query)
        // A short code with nothing to place it near stays a name search.
        assertTrue(MapLinks.parse("https://www.google.com/maps/place/9G8F%2B6X") is LinkTarget.Search)
    }

    @Test
    fun mergingAnImportNeverRepeatsAList() {
        val saved = SavedPlace("p1", "Dam", null, 52.3731, 4.8932, PlaceRole.STARRED, 1L)
        val r = PlacesMerge.apply(
            PlacesData(saved = listOf(saved)),
            listOf(ImportItem("Dam", 52.3731, 4.8932, lists = listOf("Trip", "trip", "Trip "))),
            emptyList(), 2L,
        ) { "list1" }
        val lists = r.data.saved.single().lists
        assertEquals(listOf("list1"), lists)
        assertEquals(1, r.merged)
    }
}
