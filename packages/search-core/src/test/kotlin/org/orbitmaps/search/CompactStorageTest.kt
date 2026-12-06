package org.orbitmaps.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The compact entry storage gives back exactly what was added. */
class CompactStorageTest {
    private val here = LngLat(4.9, 52.36)

    private fun addresses(): SearchIndex = SearchIndex.Builder()
        .add("Linnaeusstraat", "road", 4.92611, 52.35944, 30)
        .add("2, Linnaeusstraat, Amsterdam", "address", 4.92601, 52.36011, 10)
        .add("2C, Linnaeusstraat, Amsterdam", "address", 4.92603, 52.36013, 10)
        .add("4, Linnaeusstraat, Amsterdam", "address", 4.92621, 52.36001, 10)
        .add("2, Linnaeusstraat, Zaandam", "address", 4.82, 52.44, 10)
        .add("Café 't Smalle, Egelantiersgracht", "food", 4.88123, 52.37712, 40)
        .add("Ünïcode Straße, Köln", "road", 6.95, 50.94, 30)
        .add("Hall, !!", "landmark", 4.9, 52.37, 30)
        .build()

    @Test
    fun namesWithASharedTailComeBackWhole() {
        val idx = addresses()
        val hits = idx.search("2 linnaeusstraat", here, 10)
        assertEquals("2, Linnaeusstraat, Amsterdam", hits.first().name)
        assertEquals("address", hits.first().kind)
        assertEquals(4.92601, hits.first().lon)
        assertEquals(52.36011, hits.first().lat)
        assertEquals(10, hits.first().rank)
        assertTrue(hits.any { it.name == "2, Linnaeusstraat, Zaandam" }, hits.toString())
        assertEquals("Café 't Smalle, Egelantiersgracht", idx.search("smalle", here).first().name)
        assertEquals("Ünïcode Straße, Köln", idx.search("unicode strasse koln").first().name)
        // a tail without words is not shared but still part of the name
        assertEquals("Hall, !!", idx.search("hall", here).first().name)
    }

    @Test
    fun wordsOfASharedTailFindEveryEntryUnderIt() {
        val idx = addresses()
        val names = idx.search("linnaeusstraat amsterdam", here, 10).map { it.name }
        assertTrue(names.containsAll(listOf("2, Linnaeusstraat, Amsterdam", "2C, Linnaeusstraat, Amsterdam", "4, Linnaeusstraat, Amsterdam")), names.toString())
        // the compound part ("linnaeus" + "straat") is a word of the tail too
        assertTrue(idx.search("linnaeus straat 4", here).first().name.startsWith("4, "))
        // the whole name typed scores as equal: the same as a name without a tail
        val exact = idx.search("2 linnaeusstraat zaandam", here).first()
        assertEquals("2, Linnaeusstraat, Zaandam", exact.name)
    }

    @Test
    fun regionsFollowTheirPacks() {
        val idx = SearchIndex.Builder()
            .add("Loose Place", "landmark", 1.0, 1.0, 50)
            .addJson("""{"v":3,"region":"north","items":[["North Hall","landmark",2.0,2.0,50]]}""")
            .add("Named Place", "landmark", 3.0, 3.0, 50, region = "own")
            .addJson("""{"v":3,"items":[["South Hall","landmark",4.0,4.0,50]]}""", region = "south")
            .build()
        assertNull(idx.search("loose place").first().region)
        assertEquals("north", idx.search("north hall").first().region)
        assertEquals("own", idx.search("named place").first().region)
        assertEquals("south", idx.search("south hall").first().region)
    }

    @Test
    fun variantsInOtherScriptsStayVariants() {
        val idx = SearchIndex.parse(
            """{"v":3,"region":"x","items":[["Moscow","city",37.6176,55.7558,100],["Москва","city",37.6176,55.7558,100,"Moskva"],["Moscow Bar, Main Street","food",4.9,52.36,40]]}""",
        )
        val hit = idx.search("москва").first()
        assertEquals("Moscow", hit.name)
        assertEquals("Москва", hit.matchedName)
        assertEquals(2, idx.places)
        assertEquals(3, idx.size)
    }
}
