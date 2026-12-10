package org.orbitmaps.search

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.text.Normalizer
import java.util.BitSet

/**
 * Layout constants and helpers of the binary search index (packages/search-core/FORMAT.md):
 * little-endian, a 64-byte header, a section table, sections 8-byte aligned.
 */
internal object BinaryFormat {
    /** "ORBSIDX" and a newline: a file mangled as text (CRLF) fails the check. */
    val MAGIC = byteArrayOf(0x4F, 0x52, 0x42, 0x53, 0x49, 0x44, 0x58, 0x0A)
    const val VERSION = 1
    const val HEADER = 64
    const val SECTION_ENTRY = 24

    /** Where the header keeps the CRC32 of itself and the section table. */
    const val CRC_AT = 56

    /** Header flags. */
    const val FLAG_PACK = 1 // the pack sections (rows, tags, localities, details) are present
    const val FLAG_ADDRESSES = 2 // the pack JSON had address rows

    // ---- index sections
    const val ENTRIES = 1
    const val ENTRY_KINDS = 2
    const val ENTRY_META = 23
    const val TEXT = 3
    const val TAIL_NAMES = 4
    const val TAIL_NORMS = 5
    const val KINDS = 6
    const val REGIONS = 7
    const val CORE = 8
    const val VARIANTS = 9
    const val KIND_PLACES = 10
    const val VOCAB = 11
    const val WORD_COUNTS = 12
    const val POSTINGS = 14
    const val TAIL_ENTRIES = 16
    const val SKELS = 17
    const val SKEL_WORDS = 19
    const val VOCAB_TRIE = 20
    const val SKEL_TRIE = 21
    const val CHARS = 22

    // ---- pack sections: what the app's place index keeps besides the search index (PackIndex)
    const val ROWS = 32
    const val ROW_TEXT = 33
    const val ROW_KINDS = 34
    const val TAGS = 35
    const val TAG_POSITIONS = 36
    const val LOC = 37
    const val DETAILS = 39
    const val DETAILS_KEYS = 40

    /** The search file the index was written from: its length and SHA-256. */
    const val SOURCE = 41

    const val ENTRY_BYTES = 16
    const val META_BYTES = 8
    const val ROW_BYTES = 40
    const val KEY_BYTES = 16
    const val TRIE_NODE = 12

    /** Entry flags. */
    const val E_CROSS_SCRIPT = 1
    const val E_CORE = 2
    const val E_VARIANT = 4

    /**
     * Bumped whenever the index builder's own logic changes what it writes for the same input
     * (normalization, word splitting, extras, ranks of words…): a phone whose search-core differs
     * from the one that wrote a pack's binary index then reads the pack's JSON instead, so it never
     * answers differently from it. Lexicon and transliteration tables are checked by content
     * ([fingerprint]); `BinaryIndexTest.goldenFixture` fails when the output changes without this.
     */
    const val INDEX_LOGIC_VERSION = 1

    /**
     * What the index builder's output depends on besides its input and its code: the word lists
     * of [Lexicon] it uses (expansions, spelling variants, compound suffixes, stopwords, kind words)
     * and the transliteration table. 64 bits of a SHA-256 of their canonical text.
     */
    fun fingerprint(translit: Transliterator): Long {
        val sb = StringBuilder()
        sb.append("orbit-search-index logic=").append(INDEX_LOGIC_VERSION).append('\n')
        fun lists(name: String, m: Map<String, Collection<String>>, sortValues: Boolean) {
            sb.append(name).append('\n')
            for (k in m.keys.sorted()) {
                val v = m.getValue(k).let { if (sortValues) it.sorted() else it.toList() }
                sb.append(k).append('=').append(v.joinToString(",")).append('\n')
            }
        }
        lists("expansions", Lexicon.EXPANSIONS, false)
        lists("synonyms", Lexicon.SYNONYMS, false)
        lists("kinds", Lexicon.KIND_WORDS, true)
        sb.append("compound=").append(Lexicon.COMPOUND_SUFFIXES.joinToString(",")).append(" stem=").append(Lexicon.MIN_STEM).append('\n')
        sb.append("stop=").append(Lexicon.NAME_STOPWORDS.sorted().joinToString(",")).append('\n')
        sb.append("translit\n").append(translit.canonical())
        return first8(sb.toString())
    }

    /**
     * The Unicode properties the normalizer reads for each code point of [points] (category, letter,
     * digit, space, script, NFKD, NFC, lower case), hashed: the runtime that wrote an index and the one
     * reading it normalize the names in it alike when this matches (Unicode tables differ between Java
     * and Android versions only for a few characters, which a pack rarely has).
     */
    fun charProperties(points: IntArray): Long {
        val sb = StringBuilder(points.size * 16)
        for (cp in points) {
            val s = String(Character.toChars(cp))
            sb.append(cp).append(':').append(Character.getType(cp)).append(if (Character.isLetter(cp)) 'L' else '-')
                .append(if (Character.isDigit(cp)) 'D' else '-').append(if (Character.isLetterOrDigit(cp)) 'A' else '-')
                .append(if (Character.isWhitespace(cp)) 'W' else '-').append(Character.UnicodeScript.of(cp).name).append(':')
                .append(Normalizer.normalize(s, Normalizer.Form.NFKD)).append(':')
                .append(Normalizer.normalize(s, Normalizer.Form.NFC)).append(':').append(s.lowercase()).append('\n')
        }
        return first8(sb.toString())
    }

    /** The code points of [text] from U+0080 up, added to [into]. */
    fun addNonAscii(text: CharSequence, into: BitSet) {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.code < 0x80) { i++; continue }
            val cp = Character.codePointAt(text, i)
            into.set(cp)
            i += Character.charCount(cp)
        }
    }

    private fun first8(text: String): Long {
        val d = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (d[i].toLong() and 0xFF)
        return v
    }

    // ---- CESU-8: each UTF-16 unit encoded on its own as in UTF-8, so byte order is String order

    fun cesuLength(s: CharSequence): Int {
        var n = 0
        for (c in s) n += if (c.code < 0x80) 1 else if (c.code < 0x800) 2 else 3
        return n
    }

    /** Writes [s] as CESU-8 into [out] from [at]; returns the end. */
    fun putCesu(s: CharSequence, out: ByteArray, at: Int): Int {
        var p = at
        for (ch in s) {
            val c = ch.code
            when {
                c < 0x80 -> out[p++] = c.toByte()
                c < 0x800 -> {
                    out[p++] = (0xC0 or (c shr 6)).toByte()
                    out[p++] = (0x80 or (c and 0x3F)).toByte()
                }
                else -> {
                    out[p++] = (0xE0 or (c shr 12)).toByte()
                    out[p++] = (0x80 or ((c shr 6) and 0x3F)).toByte()
                    out[p++] = (0x80 or (c and 0x3F)).toByte()
                }
            }
        }
        return p
    }

    fun cesu(s: CharSequence): ByteArray = ByteArray(cesuLength(s)).also { putCesu(s, it, 0) }
}

/** A growable little-endian byte array for writing sections. */
internal class Bytes(capacity: Int = 1024) {
    var a = ByteArray(capacity)
        private set
    var size = 0
        private set

    private fun room(n: Int) {
        if (size + n > a.size) a = a.copyOf(maxOf(size + n, a.size + (a.size shr 1)))
    }

    fun byte(v: Int) {
        room(1)
        a[size++] = v.toByte()
    }

    fun short(v: Int) {
        room(2)
        a[size++] = v.toByte()
        a[size++] = (v shr 8).toByte()
    }

    fun int(v: Int) {
        room(4)
        for (i in 0 until 4) a[size++] = (v shr (8 * i)).toByte()
    }

    fun long(v: Long) {
        room(8)
        for (i in 0 until 8) a[size++] = (v shr (8 * i)).toByte()
    }

    fun bytes(b: ByteArray, from: Int = 0, len: Int = b.size - from) {
        room(len)
        System.arraycopy(b, from, a, size, len)
        size += len
    }

    /** Unsigned LEB128. */
    fun varint(v: Int) {
        var x = v
        while (x and 0x7F.inv() != 0) {
            byte((x and 0x7F) or 0x80)
            x = x ushr 7
        }
        byte(x)
    }

    /** Unsigned LEB128 of a long. */
    fun varlong(v: Long) {
        var x = v
        while (x and 0x7FL.inv() != 0L) {
            byte(((x and 0x7F) or 0x80).toInt())
            x = x ushr 7
        }
        byte(x.toInt())
    }

    fun cesu(s: CharSequence) {
        room(BinaryFormat.cesuLength(s))
        size = BinaryFormat.putCesu(s, a, size)
    }

    fun utf8(s: String) = bytes(s.toByteArray(Charsets.UTF_8))

    fun align(n: Int = 8) {
        while (size % n != 0) byte(0)
    }

    fun setInt(at: Int, v: Int) {
        for (i in 0 until 4) a[at + i] = (v shr (8 * i)).toByte()
    }

    fun toArray(): ByteArray = a.copyOf(size)
}

/** Reads what [Bytes] writes, bounds-checked by the buffer itself. */
internal object Read {
    fun u8(b: ByteBuffer, at: Int): Int = b.get(at).toInt() and 0xFF
    fun u16(b: ByteBuffer, at: Int): Int = b.getShort(at).toInt() and 0xFFFF

    /** A string list (count, offsets, UTF-8 bytes) at [at]. */
    fun strings(b: ByteBuffer, at: Int, end: Int): Array<String> {
        val n = b.getInt(at)
        if (n < 0 || at.toLong() + 4 + 4L * (n + 1) > end) throw IndexFormatException("bad string list")
        val base = at + 4 + 4 * (n + 1)
        return Array(n) { i ->
            val from = b.getInt(at + 4 + 4 * i)
            val to = b.getInt(at + 8 + 4 * i)
            if (from < 0 || to < from || base.toLong() + to > end) throw IndexFormatException("bad string list")
            utf8(b, base + from, to - from)
        }
    }

    fun utf8(b: ByteBuffer, at: Int, len: Int): String {
        if (len == 0) return ""
        val bytes = ByteArray(len)
        for (i in 0 until len) bytes[i] = b.get(at + i)
        return String(bytes, Charsets.UTF_8)
    }
}

/** The binary index is not one this code can read (truncated, corrupt, another version, written from other word lists). */
class IndexFormatException(message: String) : java.io.IOException(message)

/** Writes a list of byte strings: count, count + 1 offsets (from the end of the offsets), then the bytes. */
internal fun Bytes.byteList(items: List<ByteArray>) {
    int(items.size)
    var off = 0
    int(0)
    for (e in items) {
        off += e.size
        int(off)
    }
    for (e in items) bytes(e)
}

internal fun Bytes.strings(list: List<String>) = byteList(list.map { it.toByteArray(Charsets.UTF_8) })
