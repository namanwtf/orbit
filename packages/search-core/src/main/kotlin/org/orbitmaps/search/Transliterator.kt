package org.orbitmaps.search

import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.Normalizer

/**
 * Table-driven transliteration of Cyrillic, Greek and Devanagari to Latin.
 *
 * The table (`translit.tsv`, next to this class) is shared with
 * `infra/scripts/build_search_index.py`, which writes the same Latin form
 * into v2 search indexes; both implement the same algorithm:
 *
 *  - longest-match substitution of table entries (so digraphs such as Greek
 *    "ου" or Cyrillic "ий" win over single letters);
 *  - for Devanagari, consonants carry an inherent "a" that a matra replaces
 *    and a virama removes; Hindi schwa deletion then drops the inherent "a"
 *    at word end and in V C _ C V positions (नगर → nagar, कमला → kamla);
 *    anusvara is "m" before a labial, else "n" (चंपा → champa, हिंदी → hindi);
 *  - characters the table does not know pass through unchanged, so Latin, CJK
 *    or Arabic text is left alone.
 *
 * Output is lower case. More scripts are a later milestone; adding one is a
 * table change for simple alphabets.
 */
class Transliterator private constructor(
    private val table: Map<String, Rule>,
    private val maxKey: Int,
) {
    private class Rule(val script: String, val cls: String, val latin: String)

    private class Unit(val consonant: String, var vowel: String, var inherent: Boolean, var nasal: Boolean)

    /** The table as sorted text: two transliterators with equal tables give the same output ([BinaryFormat.fingerprint]). */
    internal fun canonical(): String = buildString {
        for (k in table.keys.sorted()) {
            val r = table.getValue(k)
            append(k).append('\t').append(r.script).append('\t').append(r.cls).append('\t').append(r.latin).append('\n')
        }
    }

    /** True when [text] contains a character of a script this table covers. */
    fun handles(text: CharSequence): Boolean {
        for (c in text) if (scriptOf(c) != null) return true
        return false
    }

    fun transliterate(text: String): String {
        if (!handles(text)) return text.lowercase()
        val s = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase()
        val out = StringBuilder(s.length + 8)
        val units = ArrayList<Unit>()
        var i = 0
        while (i < s.length) {
            val (n, rule) = match(s, i)
            if (rule != null && rule.script == "deva" && rule.cls != "sign") {
                val last = units.lastOrNull()
                when {
                    rule.cls == "consonant" -> units.add(Unit(rule.latin, "a", inherent = true, nasal = false))
                    (rule.cls == "matra" || rule.cls == "virama") && last != null && last.inherent &&
                        last.vowel == "a" && !last.nasal -> {
                        last.vowel = rule.latin
                        last.inherent = false
                    }
                    rule.cls == "anusvara" ->
                        if (last != null) last.nasal = true else units.add(Unit("", "", inherent = false, nasal = true))
                    rule.cls == "vowel" || rule.cls == "matra" ->
                        units.add(Unit("", rule.latin, inherent = false, nasal = false))
                }
                i += n
                continue
            }
            if (units.isNotEmpty()) {
                devaWord(units, out)
                units.clear()
            }
            if (rule != null) {
                out.append(rule.latin)
                i += n
            } else {
                out.append(s[i])
                i++
            }
        }
        if (units.isNotEmpty()) devaWord(units, out)
        return out.toString()
    }

    /** The ASCII characters some key of the table starts with. */
    private val asciiFirst = BooleanArray(0x80).also { a -> for (k in table.keys) if (k.isNotEmpty() && k[0].code < 0x80) a[k[0].code] = true }

    private fun match(s: String, i: Int): Pair<Int, Rule?> {
        // an ASCII character no key starts with (the Latin part of a mixed name) has no rule, nor a base letter
        if (s[i].code < 0x80 && !asciiFirst[s[i].code]) return NO_MATCH
        var n = minOf(maxKey, s.length - i)
        while (n > 0) {
            val r = table[s.substring(i, i + n)]
            if (r != null) return n to r
            n--
        }
        // Accented letters (Greek tonos, Cyrillic with diacritics): use the base letter.
        val base = Normalizer.normalize(s[i].toString(), Normalizer.Form.NFD)[0]
        if (base != s[i]) {
            val r = table[base.toString()]
            if (r != null && r.cls == "letter") return 1 to r
        }
        return NO_MATCH
    }

    private fun devaWord(units: List<Unit>, out: StringBuilder) {
        val n = units.size
        val last = units[n - 1]
        if (n > 1 && last.inherent && !last.nasal) last.vowel = ""
        for (i in n - 2 downTo 1) {
            val u = units[i]
            val prev = units[i - 1]
            val next = units[i + 1]
            if (u.inherent && u.vowel == "a" && !u.nasal && u.consonant.isNotEmpty() &&
                prev.vowel.isNotEmpty() && next.consonant.isNotEmpty() && next.vowel.isNotEmpty()
            ) {
                u.vowel = ""
            }
        }
        var i = 0
        while (i < n) {
            val u = units[i]
            out.append(u.consonant).append(u.vowel)
            if (u.nasal) {
                val next = if (i + 1 < n) units[i + 1] else null
                if (next != null && i + 2 == n && u.vowel == "a" && next.consonant == "v" && next.vowel.isEmpty()) {
                    out.append("on") // -गांव / -गाँव is written "-gaon" (Gurgaon, Goregaon)
                    i++
                } else {
                    out.append(if (next != null && next.consonant.firstOrNull() in LABIALS) 'm' else 'n')
                }
            }
            i++
        }
    }

    companion object {
        private val NO_MATCH: Pair<Int, Nothing?> = 0 to null
        private val LABIALS = setOf('p', 'b', 'm')
        // Absolute path: a shrinker (R8 in the Android release build) renames
        // and moves this class, which would break a lookup relative to it.
        private const val RESOURCE = "/org/orbitmaps/search/translit.tsv"

        /** The bundled table, parsed once. */
        val default: Transliterator by lazy {
            val stream = Transliterator::class.java.getResourceAsStream(RESOURCE)
                ?: error("missing resource $RESOURCE")
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { parse(it.readLines()) }
        }

        fun parse(lines: List<String>): Transliterator {
            val table = HashMap<String, Rule>()
            var maxKey = 1
            for (line in lines) {
                if (line.isEmpty() || line.startsWith("#")) continue
                val cols = line.split('\t')
                require(cols.size >= 4) { "bad transliteration row: $line" }
                val latin = if (cols[3] == "_") " " else cols[3]
                table[cols[2]] = Rule(cols[0], cols[1], latin)
                maxKey = maxOf(maxKey, cols[2].length)
            }
            return Transliterator(table, maxKey)
        }

        internal fun scriptOf(c: Char): String? {
            val o = c.code
            return when {
                o in 0x0400..0x052F -> "cyrl"
                o in 0x0370..0x03FF || o in 0x1F00..0x1FFF -> "grek"
                o in 0x0900..0x097F -> "deva"
                else -> null
            }
        }
    }
}
