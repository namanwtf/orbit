package org.orbitmaps.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Everyday Noida and Delhi NCR queries, each on a small hand-made index with places from the real one. */
class IndiaQueriesTest {
    private val noida62 = LngLat(77.3649, 28.6271)

    private val towns = SearchIndex.Builder()
        .add("Noida", "city", 77.32721, 28.57063, 100)
        .add("Greater Noida", "city", 77.51376, 28.46707, 100)
        .add("Gurugram", "city", 77.02992, 28.46461, 100)
        .add("Gate No 1, Deepali Chowk", "station", 77.1191, 28.69855, 85)
        .add("G.N Surgicals", "landmark", 77.45618, 28.65724, 50)
        .add("Gurugram University", "education", 77.0700, 28.4300, 60)
        .add("Sector 29", "area", 77.06713, 28.46692, 70) // Gurugram
        .add("Sector 29", "area", 77.33510, 28.56877, 70) // Noida, nearer the user
        .add("Sector 18", "area", 77.32600, 28.57000, 70) // Noida
        .add("Sector 18", "area", 77.06900, 28.48900, 70) // Gurugram
        .add("McDonald's", "food", 77.32550, 28.56950, 30) // Noida
        .add("McDonald's", "food", 77.36400, 28.62800, 30) // next to the user
        .add("201301", "area", 77.36157, 28.58584, 50)
        .add("201301", "shop", 77.36727, 28.53951, 25)
        .add("India Expo Mart", "mall", 77.49989, 28.46161, 65) // Greater Noida
        .add("Noida Special Economic Zone", "office", 77.39307, 28.54614, 35)
        .add("OYO Flagship 273 Noida Expressway SEZ", "hotel", 77.36500, 28.61000, 30)
        .add("Jawaharlal Nehru Stadium", "park", 77.23172, 28.58455, 88)
        .add("Noida Cricket Stadium", "park", 77.33700, 28.59800, 60)
        .add("DLF Mall Of India", "mall", 77.32116, 28.56744, 65)
        .build()

    private fun first(q: String) = towns.search(q, noida62, 3).first()

    @Test
    fun shortFormsOfTownsAndNamesAreSpeltOut() {
        assertEquals("Greater Noida", first("gn").name, towns.search("gn", noida62, 3).toString())
        assertEquals("Jawaharlal Nehru Stadium", first("jln stadium").name)
        assertEquals("Noida Special Economic Zone", first("noida sez").name)
    }

    @Test
    fun aTownNamedFirstSaysWhereTheRestIs() {
        // the Sector 29 of Gurugram, not the nearer one of Noida
        val sector = first("gurugram sector 29")
        assertEquals("Sector 29", sector.name)
        assertEquals(77.06713, sector.lon)
        // the McDonald's in Noida is still a McDonald's, the one next to the user is in Noida too
        assertEquals("McDonald's", first("noida mcdonalds").name)
        // a PIN code after the town
        val pin = first("noida 201301")
        assertEquals("201301", pin.name)
        assertEquals("area", pin.kind)
        // a short form of the town, and any name in it after it
        assertEquals("India Expo Mart", first("gn india expo mart").name)
    }

    @Test
    fun aTownNamedLastStillWinsOverAPlaceNamedFirst() {
        val hit = first("sector 18 noida")
        assertEquals("Sector 18", hit.name)
        assertEquals(77.326, hit.lon)
    }

    @Test
    fun aJoiningWordInsideAWordWrittenAsOneIsFound() {
        assertEquals("DLF Mall Of India", first("mallofindia").name)
    }

    @Test
    fun aBlockOfACampusIsFoldedUnderIt() {
        val idx = SearchIndex.Builder()
            .add("Logix Cyber Park", "office", 77.36632, 28.61237, 35)
            .add("Logix Cyber Park Blcok -A", "office", 77.36715, 28.61232, 35)
            .add("Logix Cyber Park Blcok -B", "office", 77.36663, 28.61235, 35)
            .add("Logix Cyber Park Blcok - C & D", "office", 77.36578, 28.61238, 35)
            .add("Logix City Centre Mall", "mall", 77.34100, 28.57400, 60)
            .add("Logix Infotech Park", "office", 77.40000, 28.50000, 35) // 14 km away: another place
            .build()
        val names = idx.search("logix", noida62, 3).map { it.name }
        assertEquals("Logix Cyber Park", names.first(), names.toString())
        assertTrue("Logix City Centre Mall" in names, names.toString())
        assertTrue(names.none { it.startsWith("Logix Cyber Park Blcok") }, names.toString())
    }

    @Test
    fun aBlockLetterFindsTheHouseNumbersInThatBlock() {
        val idx = SearchIndex.Builder()
            .add("H block", "building", 77.36156, 28.63666, 15)
            .add("13, H block, pratap vihar", "hotel", 77.41052, 28.64827, 40)
            .add("H 150, Sector 63, Noida", "address", 77.37657, 28.62593, 10)
            .add("Sector 63", "area", 77.38200, 28.62600, 70)
            .build()
        val names = idx.search("h block sector 63", noida62, 3).map { it.name }
        assertTrue(names.indexOf("H 150, Sector 63, Noida") in 0..1, names.toString())
    }
}
