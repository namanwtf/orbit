package org.orbitmaps.search

import java.io.File
import java.text.Normalizer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Combining marks are dropped only where they are accents (Latin, Greek, Cyrillic, and the
 * scripts [TextNormalizer.foldsMarks] lists); elsewhere they tell words apart.
 */
class ScriptMarksTest {
    private fun n(s: String) = TextNormalizer.normalize(s)

    /** What normalize gave before marks were kept: every mark dropped after NFKD. */
    private fun legacy(s: String): String {
        val d = Normalizer.normalize(Transliterator.default.transliterate(s), Normalizer.Form.NFKD)
        val noMarks = d.filter {
            val t = Character.getType(it)
            t != Character.NON_SPACING_MARK.toInt() && t != Character.ENCLOSING_MARK.toInt() &&
                t != Character.COMBINING_SPACING_MARK.toInt()
        }
        return n(noMarks)
    }

    @Test
    fun japaneseVoicingMarksTellKanaApart() {
        val forms = listOf("パン", "バン", "ハン").map(::n)
        assertEquals(listOf("パン", "バン", "ハン"), forms, "kana stay single letters")
        assertEquals(3, forms.toSet().size)
        assertEquals(n("パン"), n("ﾊﾟﾝ"), "half-width kana compose the same")
        assertEquals(n("パン"), n("パン"), "a decomposed kana composes")
        assertEquals("ぱん", n("ぱん"))
        assertNotEquals(n("ぱん"), n("はん"))
        assertEquals("東京駅", n("東京駅"))
        assertEquals("渋谷 109", n("渋谷109"))
    }

    @Test
    fun thaiAndIndicVowelSignsTellWordsApart() {
        assertNotEquals(n("ป่า"), n("ปา"))      // Thai: forest / throw (tone mark)
        assertNotEquals(n("กิน"), n("กน"))      // Thai vowel sign
        assertNotEquals(n("কাল"), n("কল"))      // Bengali: vowel sign aa
        assertNotEquals(n("பாலம்"), n("பலம்"))   // Tamil: bridge / strength
        assertNotEquals(n("చెన్నై"), n("చన"))     // Telugu
        assertNotEquals(n("ਪਾਣੀ"), n("ਪਣ"))     // Gurmukhi
        for (s in listOf("ป่า", "কলকাতা", "சென்னை", "ಬೆಂಗಳೂರು", "തിരുവനന്തപുരം", "અમદાવાદ")) {
            assertEquals(n(s), n(n(s)), "normalized $s is stable")
            assertEquals(s.length, n(s).length, "$s keeps every sign")
        }
        // the same word written composed or decomposed (Bengali o = e + aa) normalizes the same
        assertEquals(n("কোলকাতা"), n("কোলকাতা"))
    }

    @Test
    fun accentsStillFold() {
        assertEquals("cafe", n("Café"))
        assertEquals("strasse", n("Straße"))
        assertEquals("sao paulo", n("São Paulo"))
        assertEquals("champs elysees", n("Champs-Élysées"))
        assertEquals("ha noi", n("Hà Nội"))
        assertEquals("nai dilli", n("नई दिल्ली"))
        assertEquals("krasnaya ploshchad", n("Красная площадь"))
        assertEquals("akropoli", n("Ακρόπολη"))
        assertEquals(n("محمد"), n("مُحَمَّد"), "Arabic vowel points are optional")
        assertEquals(n("شالیمار باغ"), n("شالیمار باغ"))
    }

    @Test
    fun accentedScriptsNormalizeAsBefore() {
        val samples = listOf(
            "Café de Flore", "Straße des 17. Juni", "São Paulo", "Łódź Fabryczna", "Ålesund", "Hà Nội", "İstanbul",
            "नई दिल्ली", "गुरुग्राम", "हौज़ ख़ास", "क़ुतुब मीनार", "चाँदनी चौक", "Красная площадь", "Йошкар-Ола", "Ακρόπολη",
            "Θεσσαλονίκη", "شالیمار باغ", "مُحَمَّد", "תֵּל אָבִיב", "ｔｏｋｙｏ", "Ⓐ ① ㎞",
        )
        for (s in samples) assertEquals(legacy(s), n(s), "normalize of $s")
    }

    @Test
    fun builderSamplesNormalizeAsBeforeOutsideTheKeptScripts() {
        val names = ArrayList<String>()
        for (line in javaClass.getResourceAsStream("/translit-cases.tsv")!!.bufferedReader().readLines()) {
            if (line.isNotBlank() && !line.startsWith("#")) names += line.split('\t')[0]
        }
        names += packNames(javaClass.getResourceAsStream("/fixture-index.json")!!.bufferedReader().readText())
        // the real pack indexes, when present (Amsterdam, Delhi NCR: Latin, Devanagari, Urdu names)
        val dir = System.getProperty("orbit.searchData")?.let(::File)
            ?: System.getProperty("orbit.repoRoot")?.let { File(it, "infra/data/search") }
        dir?.listFiles { f -> f.name.endsWith(".json") && !f.name.endsWith("-features.json") }?.forEach { names += packNames(it.readText()) }
        var changed = 0
        for (s in names) {
            if (keepsMarks(s)) {
                changed++
                continue
            }
            assertEquals(legacy(s), n(s), "normalize of $s")
        }
        println("[script-marks] ${names.size} names: ${names.size - changed} normalize as before, $changed keep their marks")
        assertTrue(names.size > 100)
    }

    @Test
    fun searchTellsKanaApart() {
        val tokyo = LngLat(139.70, 35.66)
        val index = SearchIndex.Builder()
            .add("パン", "shop", 139.700, 35.660, 25)
            .add("バン", "shop", 139.701, 35.661, 25)
            .add("ハン", "shop", 139.702, 35.662, 25)
            .add("ป่า", "park", 100.50, 13.75, 40)
            .add("ปา", "shop", 100.51, 13.76, 25)
            .add("பாலம்", "landmark", 80.27, 13.08, 40)
            .add("பலம்", "shop", 80.28, 13.09, 25)
            .add("Café Panorama", "food", 4.89, 52.37, 30)
            .build()
        for (q in listOf("パン", "バン", "ハン")) {
            val hits = index.search(q, tokyo, 3)
            assertEquals(q, hits.first().name, "$q → $hits")
            assertEquals(1, hits.count { it.name in setOf("パン", "バン", "ハン") }, "$q matches only itself: $hits")
        }
        assertEquals("パン", index.search("ﾊﾟﾝ", tokyo, 3).first().name)
        for (q in listOf("ป่า", "ปา", "பாலம்", "பலம்")) assertEquals(q, index.search(q, null, 3).first().name)
        assertEquals("Café Panorama", index.search("cafe pano", null, 3).first().name)
    }

    /** Whether [s] has a letter of a script whose marks are kept now. */
    private fun keepsMarks(s: String): Boolean = s.any { it.isLetter() && !TextNormalizer.foldsMarks(Character.UnicodeScript.of(it.code)) }

    private fun packNames(json: String): List<String> {
        val out = ArrayList<String>()
        val r = JsonReader(java.io.StringReader(json))
        r.beginObject()
        while (r.hasNext()) {
            if (r.nextName() != "items") {
                r.skipValue()
                continue
            }
            r.beginArray()
            while (r.hasNext()) {
                r.beginArray()
                out += r.nextString()
                while (r.hasNext()) r.skipValue()
                r.endArray()
            }
            r.endArray()
        }
        r.endObject()
        return out
    }
}
