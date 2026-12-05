package org.orbitmaps.app.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

/**
 * Index version 3 (infra/scripts/build_search_index.py): address entries and
 * the details object of a row, read by the same pass as before, with files of
 * the older versions loading and searching unchanged.
 */
class PlaceIndexV3Test {
    private val gurgaon = LngLat(77.06, 28.44)

    private fun item(name: String, kind: String, lon: Double, lat: Double, rank: Int, vararg rest: String) =
        "[\"$name\",\"$kind\",$lon,$lat,$rank${rest.joinToString("") { ",$it" }}]"

    private val v3 = """
        {"v":3,"region":"test","tags":{"amenity=restaurant":[3],"amenity=pharmacy":[4]},"loc":["Gurgaon 122001","Sector 29, Gurgaon"],"items":[
          ${item("Gurgaon", "city", 77.03, 28.46, 100)},
          ${item("Sector 29", "area", 77.06, 28.44, 70)},
          ${item("Max Hospital", "hospital", 77.0612, 28.4412, 60)},
          ${item("Spice Garden", "food", 77.062, 28.442, 30, """{"p":"+91 124 400 0000","h":"Mo-Su 11:00-23:00","w":"www.spicegarden.example","c":"north_indian;mughlai","wc":"l","a":"H-36, Sector 29","l":0}""")},
          ${item("Chemist Plus", "amenity", 77.063, 28.443, 25, """{"p":"+91 11 2222 3333"}""")},
          ${item("H-34, Sector 29, Gurgaon", "address", 77.0601, 28.4401, 10)},
          ${item("H-35, Sector 29, Gurgaon", "address", 77.0602, 28.4402, 10)},
          ${item("H-36, Sector 29, Gurgaon", "address", 77.0603, 28.4403, 10)},
          ${item("221B, Baker Street, London", "address", -0.1585, 51.5237, 10)},
          ${item("मसाला", "food", 77.07, 28.45, 30, "\"Masala\"", """{"c":"indian"}""")}
        ]}
    """.trimIndent()

    private fun index() = PlaceIndex.parse(v3)

    @Test
    fun anAddressTypedTheIndianWayFindsItsEntry() {
        val hits = index().search("H-34 Sector 29", gurgaon, 5)
        assertEquals("H-34, Sector 29, Gurgaon", hits.first().name)
        assertEquals("address", hits.first().kind)
    }

    @Test
    fun houseNumberFirstWithTheCityFindsIt() {
        assertEquals("H-35, Sector 29, Gurgaon", index().search("35 sector 29 gurgaon", gurgaon, 5).first().name)
        assertEquals("H-34, Sector 29, Gurgaon", index().search("h34 sector 29 gurgaon", gurgaon, 5).first().name)
    }

    @Test
    fun aBakerStreetStyleAddressFindsItFromAnywhere() {
        assertEquals("221B, Baker Street, London", index().search("221B Baker Street", gurgaon, 5).first().name)
        assertEquals("221B, Baker Street, London", index().search("221b baker street london", null, 5).first().name)
    }

    @Test
    fun aPlaceNameStillComesBeforeItsAddresses() {
        // "sector 29" is a place; the addresses in it follow, capped
        val hits = index().search("sector 29", gurgaon, 8)
        assertEquals("Sector 29", hits.first().name)
        assertEquals("area", hits.first().kind)
        assertTrue(hits.count { it.kind == "address" } <= AddressQuery.MAX_WITHOUT_ADDRESS_QUERY)
    }

    @Test
    fun anAddressQueryLeavesTheAddressesUncapped() {
        val hits = index().search("34 sector 29", gurgaon, 8)
        assertEquals("H-34, Sector 29, Gurgaon", hits.first().name)
    }

    @Test
    fun detailsReachTheHitAndTheCard() {
        val hit = index().search("spice garden", gurgaon, 3).first()
        assertEquals("Spice Garden", hit.name)
        val d = hit.details!!
        assertEquals("+91 124 400 0000", d.phone)
        assertEquals("Mo-Su 11:00-23:00", d.openingHours)
        assertEquals("www.spicegarden.example", d.website)
        assertEquals(listOf("North Indian", "Mughlai", "Partly wheelchair accessible"), d.tags)
        assertEquals("H-36, Sector 29, Gurgaon 122001", d.address)
    }

    @Test
    fun aPlaceWithNoDetailsHasNone() {
        assertNull(index().search("max hospital", gurgaon, 3).first().details)
        assertNull(index().search("h-35 sector 29", gurgaon, 3).first().details)
        assertEquals("+91 11 2222 3333", index().search("chemist plus", gurgaon, 3).first().details?.phone)
    }

    @Test
    fun theLatinFormAndTheDetailsObjectBothFollowTheFixedElements() {
        // row: [name, kind, lon, lat, rank, latin, details]
        val hit = index().search("masala", gurgaon, 3).first()
        assertEquals("मसाला", hit.name)
        assertEquals(listOf("Indian"), hit.details?.tags)
    }

    @Test
    fun addressesDoNotCountAsPlacesOrAsCategoryEntries() {
        val idx = index()
        // category entries come only from the tags section: the restaurant (3) and pharmacy (4)
        assertEquals(2, idx.categories.size)
        assertTrue(idx.hasAddresses)
        assertEquals(1, idx.categories.extras.count { it?.phone == "+91 11 2222 3333" })
        assertEquals("Mo-Su 11:00-23:00", idx.categories.extras.firstNotNullOf { it?.hours })
        // and the locator (landmarks near a pin) never offers an address
        assertNull(idx.locator.landmark(LngLat(77.0601, 28.4401), 5.0))
    }

    @Test
    fun filesOfEarlierVersionsLoadAndSearchAsBefore() {
        val v2 = """{"v":2,"items":[["Dam","square",4.893,52.373,9],["Damrak","street",4.894,52.376,7,"Damrak"]]}"""
        val idx = PlaceIndex.parse(v2)
        assertFalse(idx.hasAddresses)
        assertEquals("Dam", idx.search("dam", null, 3).first().name)
        assertNull(idx.search("dam", null, 3).first().details)
        val v1 = """{"v":1,"items":[["Dam","square",4.893,52.373,9]]}"""
        assertNotNull(PlaceIndex.parse(v1).search("dam", null, 3).firstOrNull())
    }

    @Test
    fun aBrokenDetailsObjectOrLocalityIndexIsIgnored() {
        val json = """{"v":3,"loc":["A"],"items":[["Cafe Z","food",1.0,2.0,30,{"l":9,"p":"","wc":"x"}],["Cafe Y","food",1.1,2.0,30,{"l":0,"a":"1 Road"}]]}"""
        val idx = PlaceIndex.parse(json)
        assertNull(idx.search("cafe z", null, 3).first().details)
        assertEquals("1 Road, A", idx.search("cafe y", null, 3).first().details?.address)
    }
}
