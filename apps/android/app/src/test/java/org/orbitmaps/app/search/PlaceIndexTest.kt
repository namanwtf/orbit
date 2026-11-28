package org.orbitmaps.app.search

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import java.io.File

/**
 * The app's search runs on packages/search-core; these tests use that
 * package's worldwide fixture index (read from the package, not copied) to
 * check the app wrapper: typos, abbreviations, scripts, ranking with
 * distance, the density grid and keystroke latency.
 */
class PlaceIndexTest {
    private val fixtureFile = File("../../../packages/search-core/src/test/resources/fixture-index.json")
    private val index: PlaceIndex by lazy {
        check(fixtureFile.isFile) { "search-core fixture not found at ${fixtureFile.absolutePath}" }
        PlaceIndex.read(fixtureFile)
    }
    private val amsterdam = LngLat(4.8952, 52.3702)
    private val delhi = LngLat(77.209, 28.6139)

    private fun top(q: String, near: LngLat?, n: Int = 3) = index.search(q, near, n).map { it.name }

    @Test
    fun readsTheFixture() {
        assertTrue(index.size > 60)
        assertTrue(index.places < index.size) // name variants are grouped into places
    }

    @Test
    fun toleratesTyposWhileTyping() {
        assertEquals("Vondelpark", top("vondelprk", amsterdam).first())
        assertTrue("Rijksmuseum" in top("rijksm", amsterdam))
        assertTrue("Connaught Place" in top("conn", delhi))
    }

    @Test
    fun expandsAbbreviations() {
        assertEquals("Dam Square", top("dam sq", amsterdam).first())
        assertTrue("Noida Sector 18" in top("sec 18 noida", delhi))
        assertEquals("St Pancras International", top("saint pancras intl", null).first())
    }

    @Test
    fun findsPlacesInAnyScript() {
        assertEquals("New Delhi", top("नई दिल्ली", delhi).first())
        assertEquals("New Delhi", top("nai dilli", delhi).first())
        assertEquals("Red Square", top("красная", amsterdam).first())
        assertEquals("Tokyo Station", top("東京", null).first())
    }

    @Test
    fun reportsTheVariantThatMatched() {
        val g = index.search("gurgaon", delhi).first()
        assertEquals("Gurugram", g.name)
        assertEquals("Gurgaon", g.matchedName)
    }

    @Test
    fun nearerPlaceWinsATie() {
        val noida = LngLat(77.33, 28.57)
        val hits = index.search("sector 18", noida, 5).filter { it.name == "Sector 18" }
        assertEquals(2, hits.size)
        assertTrue(hits[0].distanceM < hits[1].distanceM)
    }

    @Test
    fun worksWithoutAnOrigin() {
        val hit = index.search("rijksmuseum", null).first()
        assertEquals("Rijksmuseum", hit.name)
        assertTrue(hit.distanceM.isNaN())
    }

    @Test
    fun needsTwoCharacters() {
        assertTrue(index.search("a", amsterdam).isEmpty())
        assertTrue(index.search("  ", amsterdam).isEmpty())
        assertTrue(index.search("zzzzqqq", amsterdam).isEmpty())
    }

    @Test
    fun readsOldFiveElementRows() {
        val v1 = PlaceIndex.parse("""{"v":1,"items":[["Damrak","road",4.8946,52.3747,30],["bad"],["Rijksmuseum","landmark",4.8852,52.36,95]]}""")
        assertEquals(2, v1.size)
        assertEquals("Damrak", v1.search("damr", amsterdam).first().name)
    }

    @Test
    fun densityTellsTownFromCountry() {
        val rows = buildString {
            append("""{"v":2,"items":[""")
            // 30 shops and streets around one point, one fuel station far away.
            for (i in 0 until 30) {
                if (i > 0) append(',')
                append("""["Shop $i","shop",${4.9 + i * 0.0002},${52.37 + i * 0.0001},25]""")
            }
            append(""",["Fuel","fuel",5.5,52.9,30]]}""")
        }
        val idx = PlaceIndex.parse(rows)
        assertEquals(true, idx.density.isUrban(LngLat(4.903, 52.371)))
        assertEquals(false, idx.density.isUrban(LngLat(5.5, 52.9)))
        assertNull(PlaceDensity.EMPTY.isUrban(LngLat(0.0, 0.0)))
    }

    @Test
    fun keystrokesStayFast() = runBlocking {
        val search = PlaceSearch()
        val idx = search.index("fixture") { fixtureFile }
        assertNotNull(idx)
        // Warm up, then time a typing sequence the way the search box sends it.
        repeat(3) { search.search(idx!!, "amsterdam centraal", amsterdam) }
        val typed = "amsterdam centraal".let { q -> (2..q.length).map { q.substring(0, it) } }
        val t0 = System.nanoTime()
        for (q in typed) search.search(idx!!, q, amsterdam)
        val perKey = (System.nanoTime() - t0) / 1e6 / typed.size
        assertTrue("$perKey ms per keystroke", perKey < 20.0)
        assertEquals("Amsterdam Centraal", search.search(idx!!, "amsterdm centraal", amsterdam).first().name)
        // Cached: same object, the file is not parsed again.
        assertTrue(idx === search.index("fixture") { fixtureFile })
        assertEquals(1, search.loads)
    }
}
