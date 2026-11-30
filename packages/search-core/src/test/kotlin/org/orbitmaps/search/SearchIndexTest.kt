package org.orbitmaps.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SearchIndexTest {
    private val index: SearchIndex = Fixtures.fixture
    private val amsterdam = LngLat(4.8952, 52.3702)
    private val delhi = LngLat(77.209, 28.6139)

    private fun top(q: String, near: LngLat? = null, n: Int = 3) = index.search(q, near, n).map { it.name }

    @Test
    fun groupsNameVariantsIntoOnePlace() {
        val hits = index.search("gurgaon", delhi)
        val g = hits.first()
        assertEquals("Gurugram", g.name)
        assertEquals("Gurgaon", g.matchedName)
        assertEquals(1, hits.count { it.name == "Gurugram" }, "variants of one place collapse: $hits")
    }

    @Test
    fun anyScriptFindsThePlace() {
        assertEquals("New Delhi", top("नई दिल्ली", delhi).first())
        assertEquals("New Delhi", top("nai dilli", delhi).first())
        assertEquals("Red Square", top("красная", amsterdam).first())
        assertEquals("Acropolis of Athens", top("ακρόπολη").first())
        assertEquals("Tokyo Station", top("東京").first())
    }

    @Test
    fun typosAndAbbreviations() {
        assertEquals("Vondelpark", top("vondelprk", amsterdam).first())
        assertEquals("Dam Square", top("dam sq", amsterdam).first())
        assertTrue("Noida Sector 18" in top("sec 18 noida", delhi))
        assertEquals("Friedrichstraße", top("friedrichstr").first())
        assertEquals("St Pancras International", top("saint pancras intl").first())
    }

    @Test
    fun exactNameBeatsLongerNames() {
        // "Dam" (the square) beats "Damrak" and "Dam Square Souvenirs"
        val hits = index.search("dam", amsterdam, 5)
        assertEquals("Dam Square", hits.first().name, hits.toString())
    }

    @Test
    fun importanceAndDistanceBreakTies() {
        // two "Sector 18" areas: the one nearer the origin first
        val noida = LngLat(77.33, 28.57)
        val hits = index.search("sector 18", noida, 5).filter { it.name == "Sector 18" }
        assertEquals(2, hits.size, hits.toString())
        assertTrue(hits[0].distanceM < hits[1].distanceM)
    }

    @Test
    fun prefixWhileTyping() {
        for ((typed, want) in listOf("ams" to "Amsterdam", "vond" to "Vondelpark", "conn" to "Connaught Place", "rijksm" to "Rijksmuseum")) {
            assertTrue(want in top(typed, if (want == "Connaught Place") delhi else amsterdam, 5), "$typed → ${top(typed, amsterdam, 5)}")
        }
    }

    @Test
    fun partialBusinessNameFindsThePlace() {
        // A business/office park is found by any run of its words, not only a
        // leading prefix: "Advant Navis Business Park" offline.
        val near = LngLat(77.4, 28.5)
        assertEquals("Advant Navis Business Park", top("advant navis", near).first())
        assertEquals("Advant Navis Business Park", top("navis business", near).first())
        assertEquals("Advant Navis Business Park", top("navis business park", near).first())
        assertEquals("Advant Navis Business Park", top("business park advant", near).first()) // any order
        assertTrue("Advant Navis Business Park" in top("navis", near, 5))
        // a named building (modest "building" kind) is searchable the same way
        val gurgaon = LngLat(77.09, 28.5)
        assertEquals("DLF Cyber Hub", top("cyber hub", gurgaon).first())
        assertEquals("building", index.search("cyber hub", gurgaon).first().kind)
    }

    @Test
    fun noMatchMeansNoResults() {
        assertTrue(index.search("zzzzqqq", amsterdam).isEmpty())
        assertTrue(index.search("", amsterdam).isEmpty())
        assertTrue(index.search("   ", amsterdam).isEmpty())
    }

    @Test
    fun mergesSeveralPacks() {
        val idx = SearchIndex.Builder()
            .addJson("""{"v":2,"region":"a","items":[["Central Park","park",-73.97,40.78,55]]}""")
            .addJson("""{"v":2,"region":"b","items":[["Central Park","park",-73.97,40.78,55]]}""")
            .build()
        val hits = idx.search("central park")
        assertNotNull(hits.firstOrNull())
        // the same place in two overlapping packs appears once
        assertEquals(1, hits.size, hits.toString())
    }
}
