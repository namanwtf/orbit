package org.orbitmaps.app.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

/**
 * A pack index holds names as mapped; the app normalizes them when it loads the pack, so a pack
 * built before marks were kept finds Japanese, Thai and Tamil names apart just the same.
 */
class PlaceIndexScriptMarksTest {
    private val pack = """
        {"v":2,"region":"tokyo","attribution":"test","items":[
        ["パン","food",139.700,35.660,30],
        ["バン","food",139.701,35.661,30],
        ["ハン","food",139.702,35.662,30],
        ["ป่า","park",100.50,13.75,40],
        ["ปา","shop",100.51,13.76,25],
        ["பாலம்","landmark",80.27,13.08,40],
        ["பலம்","shop",80.28,13.09,25],
        ["Café Panorama","food",139.703,35.663,30],
        ["नई दिल्ली","city",77.20901,28.6139,100,"Nai Dilli"]
        ]}
    """.trimIndent()
    private val index = PlaceIndex.parse(pack)
    private val tokyo = LngLat(139.70, 35.66)

    private fun top(q: String, near: LngLat? = tokyo) = index.search(q, near, 3).map { it.name }

    @Test
    fun kanaWithAndWithoutVoicingMarksAreDifferentPlaces() {
        for (q in listOf("パン", "バン", "ハン")) {
            val hits = top(q)
            assertEquals(q, hits.first())
            assertEquals("$q finds only itself: $hits", 1, hits.count { it in setOf("パン", "バン", "ハン") })
        }
        assertEquals("パン", top("ﾊﾟﾝ").first())
    }

    @Test
    fun thaiAndTamilVowelSignsCount() {
        for (q in listOf("ป่า", "ปา", "பாலம்", "பலம்")) assertEquals(q, top(q, null).first())
        assertNotEquals(PlaceIndex.normalize("ป่า"), PlaceIndex.normalize("ปา"))
    }

    @Test
    fun accentsAndHindiAsBefore() {
        assertEquals("Café Panorama", top("cafe panorama").first())
        assertEquals("cafe", PlaceIndex.normalize("Café"))
        assertEquals("sao paulo", PlaceIndex.normalize("São Paulo"))
        assertEquals("नई दिल्ली", top("nai dilli", null).first())
        assertEquals("नई दिल्ली", top("नई दिल्ली", null).first())
    }
}
