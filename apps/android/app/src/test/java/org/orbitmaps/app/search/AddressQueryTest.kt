package org.orbitmaps.app.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressQueryTest {
    @Test
    fun addressesAreRecognised() {
        for (q in listOf(
            "H-34 Sector 29", "34 sector 29 gurgaon", "221B Baker Street", "12/3 MG Road", "34-36 High Street",
            "H 34 Sector 29", "sector 29 H-34", "B-12, Sector 62 Noida", "1600 Pennsylvania Avenue",
        )) assertTrue(q, AddressQuery.looksLikeAddress(q))
    }

    @Test
    fun placeNamesWithANumberAreNot() {
        for (q in listOf("sector 29", "Sec 18 Noida", "Terminal 3", "NH 48", "2nd Street", "dam", "", "  ", "Ikea", "Route 66 Diner")) {
            assertFalse(q, AddressQuery.looksLikeAddress(q))
        }
    }

    private fun hit(name: String, kind: String) = PlaceHit(name, kind, 0.0, 0.0, 0, 0.0)

    private val mixed = listOf(
        hit("Sector 29", "area"), hit("H-1, Sector 29", "address"), hit("H-2, Sector 29", "address"),
        hit("H-3, Sector 29", "address"), hit("Sector 29 Market", "shop"), hit("H-4, Sector 29", "address"),
    )

    @Test
    fun withoutAnAddressQueryAddressesAreCappedAndKeepTheirOrder() {
        val out = AddressQuery.arrange(mixed, "sector 29", 8)
        assertEquals(listOf("Sector 29", "H-1, Sector 29", "H-2, Sector 29", "Sector 29 Market"), out.map { it.name })
    }

    @Test
    fun anAddressQueryKeepsThem() {
        val out = AddressQuery.arrange(mixed, "h-3 sector 29", 8)
        assertEquals(mixed.map { it.name }, out.map { it.name })
        assertEquals(3, AddressQuery.arrange(mixed, "h-3 sector 29", 3).size)
    }

    @Test
    fun noAddressesNoChange() {
        val places = listOf(hit("A", "shop"), hit("B", "food"), hit("C", "area"))
        assertEquals(places, AddressQuery.arrange(places, "x", 8))
        assertEquals(2, AddressQuery.arrange(places, "x", 2).size)
    }
}
