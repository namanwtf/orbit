package org.orbitmaps.search

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The shortcuts that make loading a large index fast give exactly what the
 * general code gives: ASCII normalization, word splitting, and plain decimals
 * and strings in the JSON reader.
 */
class LoadPathTest {
    private val random = Random(7)

    @Test
    fun asciiNormalizationMatchesTheGeneralPath() {
        val samples = listOf(
            "37, Marinierskade, Amsterdam", "H-34, Sector 29, Gurgaon", "King's Cross", "sector18", "A.I.I.M.S.", "R. K. Puram",
            "  Hauptstr.  12a ", "`quoted' name", "1e Jan Steenstraat 12-3/4", "", "   ", "a_b-c", "MG Road (Metro)",
        )
        val randomTexts = (1..20_000).map { String(CharArray(random.nextInt(0, 24)) { random.nextInt(0, 128).toChar() }) }
        for (s in samples + randomTexts) {
            // a trailing combining mark sends the text down the general path and is dropped there
            assertEquals(TextNormalizer.normalize(s + "́"), TextNormalizer.normalize(s), "normalize of \"$s\"")
        }
    }

    @Test
    fun tokensSplitAtEverySpace() {
        for (s in listOf("a", "ab cd", "a  b", " a", "a ", " ", "  ", "x y z 1 2")) {
            assertEquals(s.split(' '), TextNormalizer.tokens(s), "tokens of \"$s\"")
        }
        assertEquals(emptyList(), TextNormalizer.tokens(""))
    }

    @Test
    fun numbersAndStringsReadTheSameAcrossTheBuffer() {
        // enough rows that values straddle the reader's 16 KB buffer many times
        val numbers = ArrayList<String>()
        repeat(30_000) {
            numbers += when (it % 8) {
                0 -> "%.5f".format(java.util.Locale.ROOT, random.nextDouble(-180.0, 180.0))
                1 -> random.nextInt(-1000, 1000).toString()
                2 -> "0.1"
                3 -> "-0"
                4 -> "1234567890.123456789" // more digits than the shortcut takes
                5 -> "1.5e3"
                6 -> "52.3" + random.nextLong(0, 1_000_000_000_000L)
                else -> "%.15f".format(java.util.Locale.ROOT, random.nextDouble())
            }
        }
        val strings = List(numbers.size) { i -> if (i % 5 == 0) "esc\\\"aped \\u00e9 $i" else "plain name $i" }
        val text = numbers.indices.joinToString(",", "[", "]") { "[\"${strings[it]}\",${numbers[it]}]" }
        val json = JsonReader(text.reader())
        json.beginArray()
        var i = 0
        while (json.hasNext()) {
            json.beginArray()
            val s = json.nextString()
            val d = json.nextDouble()
            json.endArray()
            assertEquals(strings[i].replace("\\\"", "\"").replace("\\u00e9", "é"), s)
            assertEquals(numbers[i].toDouble().toRawBits(), d.toRawBits(), "number ${numbers[i]}")
            i++
        }
        json.endArray()
        assertEquals(numbers.size, i)
    }
}
