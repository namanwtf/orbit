package org.orbitmaps.app.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class PlaceIndexTest {
    private val index = PlaceIndex.parse(
        """{"v":2,"region":"test","items":[
            ["Amsterdam Centraal","station",4.9003,52.3789,90],
            ["Centrale Bibliotheek","landmark",4.9080,52.3762,40],
            ["Nieuw-Amsterdam","area",4.95,52.38,20],
            ["Café de Jaren","food",4.8945,52.3681,10],
            ["Damrak","road",4.8946,52.3747,30],
            ["Damrak","road",4.8950,52.3760,30],
            ["Rijksmuseum","landmark",4.8852,52.3600,95],
            ["नई दिल्ली","city",77.209,28.6139,100,"Nai Dilli"],
            ["Connaught Place","area",77.2167,28.6315,80]
        ]}""",
    )
    private val dam = LngLat(4.8936, 52.3731)

    @Test
    fun wholeNamePrefixBeatsWordPrefixAndSubstring() {
        val hits = index.search("amster", dam)
        assertEquals("Amsterdam Centraal", hits[0].name)
        assertEquals("Nieuw-Amsterdam", hits[1].name)
    }

    @Test
    fun everyQueryWordMayStartAWord() {
        assertEquals("Amsterdam Centraal", index.search("centraal amst", dam).first().name)
    }

    @Test
    fun ignoresAccentsAndPunctuation() {
        assertEquals("Café de Jaren", index.search("cafe de", dam).first().name)
        assertEquals("Nieuw-Amsterdam", index.search("nieuw amsterdam", dam).first().name)
    }

    @Test
    fun collapsesSplitRoads() {
        assertEquals(1, index.search("damrak", dam).count { it.name == "Damrak" })
    }

    @Test
    fun matchesTheLatinTransliteration() {
        val hits = index.search("nai dil", LngLat(77.2, 28.6))
        assertEquals("नई दिल्ली", hits.first().name)
        assertEquals("नई दिल्ली", index.search("नई", LngLat(77.2, 28.6)).first().name)
    }

    @Test
    fun needsTwoCharacters() {
        assertTrue(index.search("a", dam).isEmpty())
        assertTrue(index.search("  ", dam).isEmpty())
    }

    @Test
    fun matchTierWinsOverRank() {
        // The library's name starts with "cen"; the higher-ranked station only has a word that does.
        val hits = index.search("cen", dam)
        assertEquals("Centrale Bibliotheek", hits[0].name)
        assertEquals("Amsterdam Centraal", hits[1].name)
    }

    @Test
    fun rankWinsWithinATier() {
        val hits = index.search("r", dam) + index.search("ri", dam)
        assertEquals("Rijksmuseum", hits.first().name)
    }
}
