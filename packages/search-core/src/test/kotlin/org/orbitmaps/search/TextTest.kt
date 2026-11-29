package org.orbitmaps.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransliteratorTest {
    @Test
    fun sharedCasesMatch() {
        val lines = javaClass.getResourceAsStream("/translit-cases.tsv")!!.bufferedReader().readLines()
        var n = 0
        for (line in lines) {
            if (line.isBlank() || line.startsWith("#")) continue
            val (src, want) = line.split('\t')
            val got = Transliterator.default.transliterate(src).split(' ').filter { it.isNotEmpty() }.joinToString(" ")
            assertEquals(want, got, "transliteration of $src")
            n++
        }
        assertTrue(n >= 30, "expected the shared case list, read $n")
    }

    @Test
    fun handlesOnlyKnownScripts() {
        assertTrue(Transliterator.default.handles("Нью-Йорк"))
        assertTrue(Transliterator.default.handles("Αθήνα"))
        assertTrue(Transliterator.default.handles("दिल्ली"))
        assertFalse(Transliterator.default.handles("Zócalo"))
        assertFalse(Transliterator.default.handles("東京"))
    }
}

class TextNormalizerTest {
    private fun n(s: String) = TextNormalizer.normalize(s)

    @Test
    fun foldsCaseDiacriticsAndPunctuation() {
        assertEquals("champs elysees", n("Champs-Élysées"))
        assertEquals("friedrichstrasse", n("Friedrichstraße"))
        assertEquals("kings cross st pancras", n("King's Cross St. Pancras"))
        assertEquals("praca da se", n("Praça da Sé"))
        assertEquals("sector 18", n("Sector18"))
        assertEquals("w 42 nd st", n("W 42nd St"))
        assertEquals("lodz", n("Łódź"))
        assertEquals("orebro", n("Örebro"))
        assertEquals("kobenhavn", n("København"))
        assertEquals("amsterdam", n("  AMSTERDAM  "))
        assertEquals("tokyo", n("ｔｏｋｙｏ")) // full-width forms
    }

    @Test
    fun transliteratesWhileNormalizing() {
        assertEquals("nai dilli", n("नई दिल्ली"))
        assertEquals("krasnaya ploshchad", n("Красная площадь"))
        assertEquals("akropoli", n("Ακρόπολη"))
        assertEquals("東京駅", n("東京駅"))
    }

    @Test
    fun skeletonFoldsRomanisationVariants() {
        fun s(a: String) = TextNormalizer.skeleton(a)
        assertEquals(s("chowk"), s("chauk"))
        assertEquals(s("rajeev"), s("rajiv"))
        assertEquals(s("connaught"), s("conaught"))
        assertEquals(s("sloterdijk"), s("sloterdyk"))
        assertEquals(s("khaas"), s("khas"))
        assertEquals(s("jordaan"), s("jordan"))
        assertEquals(s("phool"), s("ful"))
        assertNull(s("ab"))
        assertNull(s("东京"))
    }
}

class FuzzyTest {
    private val f = Fuzzy()

    @Test
    fun boundedDamerauLevenshtein() {
        assertTrue(f.compare("vondelprk", "vondelpark", 2)); assertEquals(1, f.full)
        assertTrue(f.compare("museumplien", "museumplein", 2)); assertEquals(1, f.full) // swap
        assertTrue(f.compare("kashmiri", "kashmere", 2)); assertEquals(2, f.full)
        assertFalse(f.compare("delhi", "mumbai", 1))
        assertTrue(f.compare("abc", "abc", 0)); assertEquals(0, f.full)
    }

    @Test
    fun prefixDistance() {
        // a half-typed word with a typo: "rijksmus" vs "rijksmuseum"
        assertTrue(f.compare("rijksmsu", "rijksmuseum", 1))
        assertEquals(1, f.prefix)
        assertTrue(f.full > 1)
        assertTrue(f.compare("airprt", "airport", 1)); assertEquals(1, f.full)
    }

    @Test
    fun editBudgetGrowsWithLength() {
        assertEquals(0, Fuzzy.maxEdits(3))
        assertEquals(1, Fuzzy.maxEdits(4))
        assertEquals(1, Fuzzy.maxEdits(7))
        assertEquals(2, Fuzzy.maxEdits(8))
    }
}

class JsonReaderTest {
    @Test
    fun readsNestedValues() {
        val v = JsonReader("""{"a":[1,-2.5e1,"x\"yé"],"b":{"c":true,"d":null},"e":[]}""".reader()).nextValue()
        assertEquals(
            mapOf("a" to listOf(1.0, -25.0, "x\"yé"), "b" to mapOf("c" to true, "d" to null), "e" to emptyList<Any>()),
            v,
        )
    }

    @Test
    fun streamsIndexItemsAndIgnoresUnknownKeys() {
        val text = """{"v":2,"region":"r","extra":{"k":[1,2]},
            "items":[["Alpha","city",1.5,2.5,100,"Alpha"],["Beta","road",3,4,30],["bad"],5]}"""
        val idx = SearchIndex.Builder().addJson(text).build()
        assertEquals(2, idx.size)
        // a single Latin letter waits for a second one
        assertTrue(idx.search("a").isEmpty())
        val hit = idx.search("alp").single()
        assertEquals("Alpha", hit.name)
        assertEquals("r", hit.region)
        assertEquals(100, hit.rank)
        assertTrue(hit.distanceM.isNaN())
    }

    @Test
    fun readsVersion1Indexes() {
        val idx = SearchIndex.parse("""{"v":1,"region":"x","items":[["Noida","city",77.3,28.5,100]]}""")
        assertEquals("Noida", idx.search("noi").single().name)
    }
}
