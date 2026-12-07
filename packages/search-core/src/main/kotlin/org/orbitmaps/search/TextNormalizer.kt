package org.orbitmaps.search

import java.text.Normalizer

/**
 * Turns names and queries into comparable tokens.
 *
 * `normalize`: transliterate Cyrillic/Greek/Devanagari to Latin, lower case,
 * NFKD and drop the combining marks of Latin, Greek and Cyrillic letters
 * (é → e, ü → u; see [foldsMarks] for the few other scripts that drop them),
 * keep the marks of every other script (Japanese ハ/バ/パ, Thai and Indic
 * vowel signs carry meaning; kana with a voicing mark are composed back into
 * one letter), fold letters NFKD keeps
 * (ß → ss, æ → ae, ø → o, ł → l, …), drop apostrophes ("King's" → kings),
 * turn every other non-letter/digit into a space and split letters from
 * digits ("sector18" → "sector 18"). Scripts without a table (CJK, Arabic, …)
 * keep their letters, so exact and prefix matching still work there.
 *
 * `skeleton`: a coarse phonetic key for Latin words that folds common
 * romanisation and spelling variants together, so "chowk"/"chauk",
 * "delhi"/"dilli" (one edit apart as skeletons), "rajeev"/"rajiv",
 * "sloterdijk"/"sloterdyk" and "connaught"/"conaught" meet.
 */
object TextNormalizer {

    fun normalize(text: String, translit: Transliterator = Transliterator.default): String {
        if (isAscii(text)) return normalizeAscii(text)
        val t = translit.transliterate(text)
        val d = Normalizer.normalize(t, Normalizer.Form.NFKD)
        val out = StringBuilder(d.length)
        var lastType = SPACE
        // the character the current run of marks belongs to (NFKD puts marks right after it)
        var base = ' '
        fun put(c: Char) {
            val type = if (c.isDigit()) DIGIT else LETTER
            if (lastType != SPACE && lastType != type) out.append(' ')
            out.append(c)
            lastType = type
        }
        for (c in d) {
            if (isMark(c)) {
                // a kept mark follows its letter, which was just written (letters are always written)
                if (keepsMark(base) && c !in '\uFE00'..'\uFE0F') putMark(out, c) // (variation selectors: a glyph choice)
                continue
            }
            base = c
            when {
                isApostrophe(c) -> {}
                c.isLetterOrDigit() -> {
                    // (every folded letter is from ß on: no lookup, and no boxed Char, for the others)
                    val fold = if (c < 'ß') null else FOLD[c]
                    if (fold != null) fold.forEach(::put) else put(c)
                }
                else -> if (lastType != SPACE) {
                    out.append(' ')
                    lastType = SPACE
                }
            }
        }
        if (out.isNotEmpty() && out[out.length - 1] == ' ') out.setLength(out.length - 1)
        return out.toString()
    }

    /** The words of a normalized string: split at each space, as `split(' ')` does. */
    fun tokens(normalized: String): List<String> {
        if (normalized.isEmpty()) return emptyList()
        var cut = normalized.indexOf(' ')
        if (cut < 0) return listOf(normalized)
        val out = ArrayList<String>(4)
        var from = 0
        while (cut >= 0) {
            out.add(normalized.substring(from, cut))
            from = cut + 1
            cut = normalized.indexOf(' ', from)
        }
        out.add(normalized.substring(from))
        return out
    }

    internal fun isAscii(s: String): Boolean {
        for (i in s.indices) if (s[i].code >= 0x80) return false
        return true
    }

    /**
     * [normalize] for plain ASCII text, which most names are: there is no
     * script to transliterate, nothing for NFKD to decompose, no mark and
     * nothing to fold, so only lower case, apostrophes and the spacing rules
     * apply. Gives exactly what the general path gives, without its
     * per-character lookups (loading an index normalizes every name).
     */
    private fun normalizeAscii(text: String): String {
        // at most a space before each character; the buffer is reused (an index normalizes every name)
        var out = asciiScratch.get()
        if (out == null || out.size < text.length * 2) {
            out = CharArray(maxOf(text.length * 2, 128))
            asciiScratch.set(out)
        }
        val n = normalizeAscii(text.length, { text[it] }, out)
        return String(out, 0, n)
    }

    /** Per thread: indexes are read and queries normalized on different threads. */
    private val asciiScratch = ThreadLocal<CharArray>()

    /**
     * [normalize] of the ASCII text [src] from 0 until [len], written to [out] (at least 2 × [len]
     * long); returns its length. For names read into a buffer: no String is made.
     */
    internal fun normalizeAscii(src: CharArray, len: Int, out: CharArray): Int = normalizeAscii(len, { src[it] }, out)

    private inline fun normalizeAscii(len: Int, at: (Int) -> Char, out: CharArray): Int {
        var n = 0
        var lastType = SPACE
        for (i in 0 until len) {
            val c = at(i)
            if (c == '\'' || c == '`') continue
            val type = when (c) {
                in '0'..'9' -> DIGIT
                in 'a'..'z', in 'A'..'Z' -> LETTER
                else -> SPACE
            }
            if (type == SPACE) {
                if (lastType != SPACE) {
                    out[n++] = ' '
                    lastType = SPACE
                }
                continue
            }
            if (lastType != SPACE && lastType != type) out[n++] = ' '
            out[n++] = if (c in 'A'..'Z') c + 32 else c
            lastType = type
        }
        if (n > 0 && out[n - 1] == ' ') n--
        return n
    }

    fun isNumeric(token: String): Boolean = token.isNotEmpty() && token[0].isDigit()

    /** Phonetic key for a lower-case Latin token, or null when it is not plain a–z or too short. */
    fun skeleton(token: String): String? {
        if (token.length < 3) return null
        for (c in token) if (c !in 'a'..'z') return null
        val s = StringBuilder(token.length)
        var i = 0
        val n = token.length
        while (i < n) {
            val c = token[i]
            val next = if (i + 1 < n) token[i + 1] else '\u0000'
            when {
                c == 'c' && next == 'h' -> { s.append('c'); i += 2; continue }
                c == 'p' && next == 'h' -> { s.append('f'); i += 2; continue }
                c == 'c' && next == 'k' -> { s.append('k'); i += 2; continue }
                c == 'i' && next == 'j' -> { s.append('i'); i += 2; continue }
                c == 'o' && (next == 'w' || next == 'u') &&
                    (i + 2 >= n || !isVowel(token[i + 2])) -> { s.append("au"); i += 2; continue }
                c == 'e' && next == 'e' -> { s.append('i'); i += 2; continue }
                c == 'o' && next == 'o' -> { s.append('u'); i += 2; continue }
                c == 'c' || c == 'q' -> s.append('k')
                c == 'x' -> s.append("ks")
                c == 'w' -> s.append('v')
                c == 'y' -> s.append('i')
                c == 'h' -> {
                    val prev = if (s.isEmpty()) '\u0000' else s[s.length - 1]
                    // keep a word-initial h and an h between vowels; drop it after consonants and at the end
                    if (s.isEmpty() || (isVowel(prev) && i + 1 < n && isVowel(next))) s.append('h')
                }
                else -> s.append(c)
            }
            i++
        }
        // collapse doubled letters (aa → a, ll → l)
        val out = StringBuilder(s.length)
        for (c in s) if (out.isEmpty() || out[out.length - 1] != c) out.append(c)
        return if (out.length >= 2) out.toString() else null
    }

    private fun isVowel(c: Char) = c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u'

    /**
     * Whether a combining mark on [base] is kept: only on a letter of a script whose marks are
     * meaningful (Japanese, Korean, Thai, Bengali, Tamil, …). Marks on anything else are dropped.
     */
    private fun keepsMark(base: Char): Boolean {
        if (base < '\u0370' || !base.isLetter()) return false // Latin (and Latin-1, IPA) letters, digits, spaces
        return !foldsMarks(Character.UnicodeScript.of(base.code))
    }

    /**
     * Scripts whose combining marks are dropped: Latin, Greek and Cyrillic accents (é → e, ά → α,
     * й → и; Greek and Cyrillic are mostly transliterated first), Devanagari (transliterated first;
     * a letter the table lacks keeps the old behaviour, so Hindi search is unchanged), and Arabic
     * and Hebrew, whose vowel points are optional and usually left out when typing.
     */
    internal fun foldsMarks(script: Character.UnicodeScript): Boolean = when (script) {
        Character.UnicodeScript.LATIN, Character.UnicodeScript.GREEK, Character.UnicodeScript.CYRILLIC,
        Character.UnicodeScript.DEVANAGARI, Character.UnicodeScript.ARABIC, Character.UnicodeScript.HEBREW,
        Character.UnicodeScript.COMMON, Character.UnicodeScript.INHERITED, Character.UnicodeScript.UNKNOWN -> true
        else -> false
    }

    /**
     * Writes the kept mark [m] after its letter. A kana voicing mark (゙ ゚, which NFKD splits off
     * バ and パ) is composed back with its kana, so a kana stays one letter as typed.
     */
    private fun putMark(out: StringBuilder, m: Char) {
        val last = out.length - 1
        if ((m == '\u3099' || m == '\u309A') && last >= 0 && out[last] in '\u3041'..'\u30FF') {
            val composed = Normalizer.normalize(charArrayOf(out[last], m).concatToString(), Normalizer.Form.NFC)
            if (composed.length == 1) {
                out.setCharAt(last, composed[0])
                return
            }
        }
        out.append(m)
    }

    private fun isMark(c: Char): Boolean {
        val t = Character.getType(c)
        return t == Character.NON_SPACING_MARK.toInt() || t == Character.ENCLOSING_MARK.toInt() ||
            t == Character.COMBINING_SPACING_MARK.toInt()
    }

    private const val SPACE = 0
    private const val LETTER = 1
    private const val DIGIT = 2

    private fun isApostrophe(c: Char) = c == '\'' || c == '’' || c == '‘' || c == 'ʼ' || c == '`' || c == '´'

    private val FOLD: Map<Char, String> = mapOf(
        'ß' to "ss", 'æ' to "ae", 'œ' to "oe", 'ø' to "o", 'ł' to "l", 'đ' to "d", 'ð' to "d",
        'þ' to "th", 'ı' to "i", 'ħ' to "h", 'ŋ' to "ng", 'ſ' to "s", 'ŀ' to "l",
    )
}
