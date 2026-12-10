package org.orbitmaps.search

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The search index read in place from its binary form (FORMAT.md), usually a memory-mapped file:
 * nothing is parsed or built when it opens; a query reads the pages it touches. Absolute reads
 * only, so the shared buffer is never repositioned; the typo tree's scratch, the word views and the
 * last entry's name are kept for [SearchIndex], which uses them under its lock.
 */
internal class BinaryData private constructor(private val b: ByteBuffer, private val file: BinaryFile) : IndexData() {
    override val size: Int = file.entries
    override val places: Int = file.places

    // ---- entries: an attribute number each, coordinates, names, tails and places as packed ints
    private val attrs = file.require(BinaryFormat.ENTRY_ATTRS)
    private val attrWidth = attrs.int(b, 0)
    private val attrAt = attrs.at + 8
    /** Each attribute's 8 bytes (kind, rank, words, descriptive words, flags, first byte), as one long. */
    private val attrBits: LongArray
    private val lonScale: Int
    private val latScale: Int
    private val coords: PackedPairsReader
    private val nameIds = PackedInts(b, file.require(BinaryFormat.ENTRY_NAMES))
    private val names = ByteList(b, file.require(BinaryFormat.NAMES))
    private val tails = PackedInts(b, file.require(BinaryFormat.ENTRY_TAILS))
    private val placeDeltas = PackedInts(b, file.require(BinaryFormat.ENTRY_PLACES))

    private val tailNames = ByteList(b, file.require(BinaryFormat.TAIL_NAMES))
    private val tailNorms = ByteList(b, file.require(BinaryFormat.TAIL_NORMS))
    private val kindNames: Array<String> = ByteList(b, file.require(BinaryFormat.KINDS)).let { l -> Array(l.count) { l.string(it) } }
    private val regionStart: IntArray
    private val regionNames: Array<String?>
    private val coreCount: Int
    private val coreIds: Int
    private val coreNorms: ByteList
    private val kindPlaces = VarList(b, file.require(BinaryFormat.KIND_PLACES))
    private val vocab = ByteList(b, file.require(BinaryFormat.VOCAB))
    private val wordCounts = PackedInts(b, file.require(BinaryFormat.WORD_COUNTS))
    private val postings = VarList(b, file.require(BinaryFormat.POSTINGS))
    private val tailEntries = VarList(b, file.require(BinaryFormat.TAIL_ENTRIES))
    private val skels = ByteList(b, file.require(BinaryFormat.SKELS))
    private val skelWords = VarList(b, file.require(BinaryFormat.SKEL_WORDS))
    private val vocabTrie = Trie(b, file.require(BinaryFormat.VOCAB_TRIE), vocab)
    private val skelTrie = Trie(b, file.require(BinaryFormat.SKEL_TRIE), skels)

    init {
        fun bad(what: String): Nothing = throw IndexFormatException("bad $what section")
        if (attrWidth != 2 && attrWidth != 4 || attrs.length < 8L + attrWidth.toLong() * size + 8) bad("entries")
        val table = file.require(BinaryFormat.ATTRS)
        val na = table.int(b, 0)
        if (na < 0 || 8L + na.toLong() * BinaryFormat.ATTR_BYTES > table.length || na == 0 && size > 0) bad("attributes")
        attrBits = LongArray(na) { b.getLong(table.at + 8 + it * BinaryFormat.ATTR_BYTES) }
        for (v in attrBits) if ((v.toInt() and 0xFF) >= kindNames.size) bad("attributes")
        val cs = file.require(BinaryFormat.ENTRY_COORDS)
        lonScale = cs.int(b, 0)
        latScale = cs.int(b, 4)
        if (lonScale !in 1..1_000_000 || latScale !in 1..1_000_000) bad("coordinates")
        coords = PackedPairsReader(b, cs.sub(8))
        if (coords.size != size || nameIds.size != size || tails.size != size || placeDeltas.size != size) bad("entries")
        if (kindNames.isEmpty() && size > 0 || kindPlaces.count != kindNames.size) bad("kinds")
        if (tailNorms.count != tailNames.count || tailEntries.count != tailNames.count) bad("tails")
        if (wordCounts.size != vocab.count || postings.count != vocab.count) bad("vocabulary")
        if (skelWords.count != skels.count) bad("skeletons")
        val r = file.require(BinaryFormat.REGIONS)
        val rn = r.int(b, 0)
        if (rn < 1 || 4L + 8L * rn > r.length) bad("regions")
        regionStart = IntArray(rn) { r.int(b, 4 + 4 * it) }
        val regionList = ByteList(b, r.sub(4 + 8 * rn))
        if (regionList.count != rn) bad("regions")
        regionNames = Array(rn) { if (r.int(b, 4 + 4 * rn + 4 * it) != 0) null else regionList.string(it) }
        val c = file.require(BinaryFormat.CORE)
        coreCount = c.int(b, 0)
        if (coreCount < 0 || 4L + 4L * coreCount > c.length) bad("names without brackets")
        coreIds = c.at + 4
        coreNorms = ByteList(b, c.sub(4 + 4 * coreCount))
        if (coreNorms.count != coreCount) bad("names without brackets")
    }

    /** Entry [e]'s attribute bits, kept for the entry asked last: scoring asks several of them in a row. */
    private fun attr(e: Int): Long {
        if (e == attrEntry) return attrValue
        if (e.toUInt() >= size.toUInt()) throw IndexOutOfBoundsException("entry $e")
        val a = if (attrWidth == 2) b.getShort(attrAt + 2 * e).toInt() and 0xFFFF else b.getInt(attrAt + 4 * e)
        if (a.toUInt() >= attrBits.size.toUInt()) throw IndexFormatException("bad attribute $a")
        val v = attrBits[a]
        attrEntry = e
        attrValue = v
        return v
    }

    private var attrEntry = -1
    private var attrValue = 0L

    private fun attrByte(e: Int, i: Int): Int = (attr(e) ushr (8 * i)).toInt() and 0xFF

    override val kindCount: Int get() = kindNames.size
    override fun kindName(code: Int): String = kindNames[code]
    override fun codeOf(kind: String): Int = kindNames.indexOf(kind)
    override fun kindCode(e: Int): Int = attrByte(e, 0)
    override fun lon(e: Int): Double {
        coordsOf(e)
        return coordLon.toLong().times(lonScale) / 1e6
    }

    override fun lat(e: Int): Double {
        coordsOf(e)
        return coordLat.toLong().times(latScale) / 1e6
    }

    /** Both coordinates sit side by side, so the lat asked right after a lon costs nothing. */
    private fun coordsOf(e: Int) {
        if (e == coordEntry) return
        coords.get(e)
        coordLon = coords.first
        coordLat = coords.second
        coordEntry = e
    }

    private var coordEntry = -1
    private var coordLon = 0
    private var coordLat = 0

    override fun rank(e: Int): Int = attrByte(e, 1)
    override fun coreWords(e: Int): Int = attrByte(e, 2).toByte().toInt()
    override fun descriptive(e: Int): Int = attrByte(e, 3).toByte().toInt()
    override fun isCrossScript(e: Int): Boolean = attrByte(e, 4) and BinaryFormat.A_CROSS_SCRIPT != 0
    override fun hasCore(e: Int): Boolean = attrByte(e, 4) and BinaryFormat.A_CORE != 0
    override fun normFirstByte(e: Int): Byte = attrByte(e, 5).toByte()

    override fun region(e: Int): String? {
        var lo = 0
        var hi = regionStart.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (regionStart[mid] <= e) lo = mid else hi = mid - 1
        }
        return regionNames[lo]
    }

    override fun placeOf(e: Int): Int {
        val p = e - placeDeltas[e]
        if (p < 0 || p > e) throw IndexFormatException("bad place of $e")
        return p
    }

    private val kindCursor = BinaryCursor()

    override fun placesOfKind(code: Int, out: IntList) {
        val c = kindCursor.ascending(kindPlaces, code)
        while (c.next()) out.add(c.value)
    }

    // ---- names: an entry's (head, normalized head) pair in NAMES, and its shared tail

    /** The entry whose name [load] read last, and its parts. */
    private var nameEntry = -1

    /** The tail as [EntryTable] keeps it: -1 none, else its id with [EntryTable.OWN_NORM] when the head holds the whole normalized name. */
    private var nTail = -1
    private var nHead = 0
    private var nHeadLen = 0
    private var nNorm = 0
    private var nNormLen = 0
    private var nLower = false

    private fun load(e: Int) {
        if (e == nameEntry) return
        val t = tails[e]
        val id = nameIds[e]
        var p = names.start(id)
        val end = names.end(id)
        // varint(head length << 2 | rule): a head is at most MAX_NAME chars, so at most 3 bytes
        var x = 0
        var shift = 0
        while (true) {
            if (p >= end || shift > 14) throw IndexFormatException("bad name")
            val c = b.get(p++).toInt() and 0xFF
            x = x or ((c and 0x7F) shl shift)
            if (c and 0x80 == 0) break
            shift += 7
        }
        val headLen = x ushr 2
        val rule = x and 3
        if (p + headLen > end) throw IndexFormatException("bad name")
        nTail = if (t == 0) -1 else ((t - 1) ushr 1) or (if ((t - 1) and 1 != 0) EntryTable.OWN_NORM else 0)
        if (t < 0 || (t - 1) ushr 1 >= tailNames.count && t != 0) throw IndexFormatException("bad tail of $e")
        nHead = p
        nHeadLen = headLen
        when (rule) {
            BinaryFormat.NORM_SAME, BinaryFormat.NORM_LOWER -> {
                if (p + headLen != end) throw IndexFormatException("bad name")
                nNorm = p
                nNormLen = headLen
            }
            BinaryFormat.NORM_STORED -> {
                nNorm = p + headLen
                nNormLen = end - nNorm
            }
            else -> throw IndexFormatException("bad name")
        }
        nLower = rule == BinaryFormat.NORM_LOWER
        nameEntry = e
    }

    override fun name(e: Int): String {
        load(e)
        val head = Read.utf8(b, nHead, nHeadLen)
        val t = nTail
        return if (t < 0) head else head + ", " + tailNames.string(t and EntryTable.OWN_NORM.inv())
    }

    /** The shared tail whose normalized form follows the loaded entry's normalized head, or -1. */
    private fun normTail(): Int {
        val t = nTail
        return if (t < 0 || t and EntryTable.OWN_NORM != 0) -1 else t
    }

    override fun normMatches(e: Int, q: ByteArray, mode: Int): Boolean {
        load(e)
        val t = normTail()
        return if (t < 0) matches(nNorm, nNorm + nNormLen, nLower, 0, 0, q, mode)
        else matches(nNorm, nNorm + nNormLen, nLower, tailNorms.start(t), tailNorms.end(t), q, mode)
    }

    override fun coreMatches(e: Int, q: ByteArray, mode: Int): Boolean {
        if (!hasCore(e)) return false
        val i = coreIndex(e)
        if (i < 0) return false
        return matches(coreNorms.start(i), coreNorms.end(i), false, 0, 0, q, mode)
    }

    private fun coreIndex(e: Int): Int {
        var lo = 0
        var hi = coreCount - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val v = b.getInt(coreIds + 4 * mid)
            when {
                v < e -> lo = mid + 1
                v > e -> hi = mid - 1
                else -> return mid
            }
        }
        return -1
    }

    override fun sameNorm(a: Int, b: Int): Boolean {
        load(a)
        val ta = nTail
        val sa = nNorm
        val la = nNormLen
        val lowerA = nLower
        load(b)
        if (ta == nTail && ta >= 0 && ta and EntryTable.OWN_NORM == 0) {
            if (la != nNormLen) return false
            for (i in 0 until la) if (byteAt(sa + i, lowerA) != byteAt(nNorm + i, nLower)) return false
            return true
        }
        return normString(a) == normString(b)
    }

    private fun byteAt(p: Int, lower: Boolean): Byte = b.get(p).let { if (lower) BinaryIndexWriter.lowerAscii(it) else it }

    override fun normString(e: Int): String {
        load(e)
        val head = if (!nLower) Read.utf8(b, nNorm, nNormLen) else {
            val bytes = ByteArray(nNormLen)
            for (i in 0 until nNormLen) bytes[i] = byteAt(nNorm + i, true)
            String(bytes, Charsets.UTF_8)
        }
        val t = normTail()
        if (t < 0) return head
        val tail = tailNorms.string(t)
        return if (head.isEmpty()) tail else "$head $tail"
    }

    override fun coreString(e: Int): String {
        if (!hasCore(e)) return normString(e)
        val i = coreIndex(e)
        return if (i < 0) normString(e) else coreNorms.string(i)
    }

    /** [EntryTable]'s comparison over the buffer: [from, to) (in ASCII lower case when [lower]) (+ " " + [tailFrom, tailTo)) against [q]. */
    private fun matches(from: Int, to: Int, lower: Boolean, tailFrom: Int, tailTo: Int, q: ByteArray, mode: Int): Boolean {
        val compact = mode == EntryTable.COMPACT
        var j = 0
        for (i in from until to) {
            var c = b.get(i)
            if (lower && c in UPPER_A..UPPER_Z) c = (c + 32).toByte()
            if (compact && c == SPACE) continue
            if (j == q.size) return mode == EntryTable.PREFIX
            if (q[j] != c) return false
            j++
        }
        if (tailTo > tailFrom) {
            if (to > from && !compact) {
                if (j == q.size) return mode == EntryTable.PREFIX
                if (q[j] != SPACE) return false
                j++
            }
            for (i in tailFrom until tailTo) {
                val c = b.get(i)
                if (compact && c == SPACE) continue
                if (j == q.size) return mode == EntryTable.PREFIX
                if (q[j] != c) return false
                j++
            }
        }
        return j == q.size
    }

    // ---- vocabulary and skeletons: CESU-8, so byte order is String order

    override val vocabSize: Int get() = vocab.count
    override fun findWord(key: String): Int = vocab.find(key)
    override fun lowerBoundWord(key: String): Int = vocab.lowerBound(key)
    override fun wordStartsWith(w: Int, prefix: String): Boolean = vocab.startsWith(w, prefix)
    override fun wordLength(w: Int): Int = vocab.charLength(w)
    private val wordView = CharView()
    override fun word(w: Int): CharSequence = vocab.decode(w, wordView)
    override fun wordCount(w: Int): Int = wordCounts[vocab.checkIndex(w)]

    override fun postings(w: Int, c: Cursor) = (c as BinaryCursor).postings(postings, w)
    override fun tailEntries(t: Int, c: Cursor) {
        (c as BinaryCursor).gaps(tailEntries, t)
    }
    override fun newCursor(): Cursor = BinaryCursor()

    override fun typoCandidates(token: String, k: Int, sink: IntSink) = vocabTrie.candidates(token, k, sink)

    override val skelSize: Int get() = skels.count
    override fun findSkel(key: String): Int = skels.find(key)
    override fun lowerBoundSkel(key: String): Int = skels.lowerBound(key)
    override fun skelStartsWith(s: Int, prefix: String): Boolean = skels.startsWith(s, prefix)
    override fun skelLength(s: Int): Int = skels.charLength(s)
    private val skelView = CharView()
    override fun skel(s: Int): CharSequence = skels.decode(s, skelView)

    private val skelCursor = BinaryCursor()
    override fun skelWords(s: Int, sink: IntSink) {
        val c = skelCursor.ascending(skelWords, s)
        while (c.next()) sink.accept(c.value)
    }

    override fun skelTypoCandidates(sk: String, sink: IntSink) = skelTrie.candidates(sk, 1, sink)

    /** Reads the list layouts (FORMAT.md): runs of ascending ints, postings, or gaps. */
    private inner class BinaryCursor : Cursor() {
        private var p = 0
        private var end = 0
        private var mode = RUNS
        private var lastEntry = 0
        private var lastTail = 0

        /** The run being read: the next value and the last one. */
        private var runNext = 0
        private var runLast = -1

        fun ascending(list: VarList, i: Int): BinaryCursor {
            p = list.start(i)
            end = list.end(i)
            mode = RUNS
            runNext = 0
            runLast = -1
            return this
        }

        fun postings(list: VarList, w: Int) {
            p = list.start(w)
            end = list.end(w)
            mode = POSTINGS
            lastEntry = 0
            lastTail = 0
        }

        /** Ascending ints as varint(gap - 1) from -1. */
        fun gaps(list: VarList, i: Int) {
            p = list.start(i)
            end = list.end(i)
            mode = GAPS
            value = -1
        }

        /** An unsigned varint of at most 35 bits (the data is bounded by [end]; lists are followed by 8 spare bytes). */
        private fun varint(): Long {
            if (p >= end) throw IndexFormatException("list past its end")
            // one 8-byte read instead of one per byte: a varint is rarely longer than 3 bytes
            val w = b.getLong(p)
            if (w and 0x80L == 0L) {
                p++
                return w and 0x7F
            }
            if (w and 0x8000L == 0L) {
                p += 2
                if (p > end) throw IndexFormatException("list past its end")
                return (w and 0x7F) or ((w ushr 1) and 0x3F80)
            }
            var x = 0L
            var shift = 0
            for (i in 0 until 5) {
                val v = (w ushr (8 * i)).toInt() and 0xFF
                x = x or ((v and 0x7F).toLong() shl shift)
                if (v and 0x80 == 0) {
                    p += i + 1
                    if (p > end) throw IndexFormatException("list past its end")
                    return x
                }
                shift += 7
            }
            throw IndexFormatException("bad varint")
        }

        override fun next(): Boolean {
            when (mode) {
                GAPS -> {
                    if (p >= end) return false
                    val v = value + 1 + varint()
                    if (v > SearchIndex.ID_MASK) throw IndexFormatException("bad list")
                    value = v.toInt()
                    return true
                }
                RUNS -> {
                    if (runNext <= runLast) {
                        value = runNext++
                        return true
                    }
                    if (p >= end) return false
                    val start = runNext + varint()
                    val last = start + varint()
                    if (last > SearchIndex.ID_MASK) throw IndexFormatException("bad list")
                    value = start.toInt()
                    runNext = value + 1
                    runLast = last.toInt()
                    return true
                }
                else -> {
                    if (p >= end) return false
                    val x = varint()
                    val flags = (x and 7).toInt()
                    val zig = (x ushr 3).toInt()
                    val delta = (zig ushr 1) xor -(zig and 1)
                    val id: Int
                    if (flags and 1 != 0) {
                        id = lastTail + delta
                        lastTail = id
                    } else {
                        id = lastEntry + delta
                        lastEntry = id
                    }
                    if (id < 0 || id > SearchIndex.ID_MASK) throw IndexFormatException("bad posting")
                    value = id or (flags shl 29)
                    return true
                }
            }
        }
    }

    companion object {
        private const val SPACE = ' '.code.toByte()
        private const val UPPER_A = 'A'.code.toByte()
        private const val UPPER_Z = 'Z'.code.toByte()
        private const val RUNS = 0
        private const val POSTINGS = 1
        private const val GAPS = 2

        /** Opens the index in [buffer] (checked: header, sections, word lists and Unicode tables). */
        fun open(buffer: ByteBuffer, translit: Transliterator): Pair<BinaryData, BinaryFile> {
            val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            val file = BinaryFile.read(b, translit)
            return BinaryData(b, file) to file
        }
    }
}

/** A word decoded from CESU-8 into reused chars: valid until the next decode into it. */
internal class CharView : CharSequence {
    var chars = CharArray(32)
    var len = 0
    override val length: Int get() = len
    override fun get(index: Int): Char {
        if (index >= len) throw IndexOutOfBoundsException("$index of $len")
        return chars[index]
    }
    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = String(chars, startIndex, endIndex - startIndex)
    override fun toString(): String = String(chars, 0, len)
}

/** A section's place in the buffer. */
internal class Section(val at: Int, val length: Long) {
    fun int(b: ByteBuffer, off: Int): Int {
        if (off < 0 || off + 4L > length) throw IndexFormatException("read past a section")
        return b.getInt(at + off)
    }

    fun sub(off: Int): Section {
        if (off < 0 || off > length) throw IndexFormatException("read past a section")
        return Section(at + off, length - off)
    }
}

/**
 * The list layout (FORMAT.md): packed offsets, then the data. Offsets are checked when read (first 0,
 * ascending, within the data), so opening reads none of them.
 */
internal open class ListSection(protected val b: ByteBuffer, s: Section) {
    /** The offsets as packed ints, or null when they are plain u32 at [plainAt]. */
    private val packed: PackedInts?
    private val plainAt: Int
    protected val data: Int
    private val dataLen: Long
    val count: Int

    init {
        val offsetsLen = s.int(b, 0)
        val plain = s.int(b, 4)
        if (offsetsLen < 4 || plain !in 0..1 || 8L + offsetsLen + 8 > s.length) throw IndexFormatException("bad list section")
        plainAt = s.at + 8
        packed = if (plain == 1) null else PackedInts(b, Section(plainAt, offsetsLen.toLong()))
        count = (if (packed != null) packed.size else offsetsLen / 4) - 1
        data = s.at + 8 + offsetsLen
        dataLen = s.length - 8 - offsetsLen - 8 // the data is followed by 8 spare bytes
        if (count < 0 || offset(0) != 0) throw IndexFormatException("bad list section")
    }

    private fun offset(i: Int): Int = packed?.get(i) ?: b.getInt(plainAt + 4 * i)

    fun checkIndex(i: Int): Int {
        if (i < 0 || i >= count) throw IndexOutOfBoundsException("item $i of $count")
        return i
    }

    fun start(i: Int): Int {
        val o = offset(checkIndex(i))
        if (o < 0 || o > dataLen) throw IndexFormatException("bad list offset")
        return data + o
    }

    fun end(i: Int): Int {
        val o = offset(checkIndex(i) + 1)
        if (o < 0 || o > dataLen) throw IndexFormatException("bad list offset")
        return data + o
    }
}

/**
 * A list of byte strings (FORMAT.md). Strings of a sorted list (vocabulary, skeletons) are CESU-8 and
 * compared with Strings char by char.
 */
internal class ByteList(b: ByteBuffer, s: Section) : ListSection(b, s) {
    /** UTF-8 (or CESU-8 of BMP text) as a String. */
    fun string(i: Int): String {
        val s = start(i)
        return Read.utf8(b, s, end(i) - s)
    }

    fun charLength(i: Int): Int {
        var n = 0
        for (p in start(i) until end(i)) if (b.get(p).toInt() and 0xC0 != 0x80) n++
        return n
    }

    fun decode(i: Int, out: CharView): CharView {
        var p = start(i)
        val e = end(i)
        if (e - p > out.chars.size) out.chars = CharArray(maxOf(e - p, out.chars.size * 2))
        var n = 0
        while (p < e) {
            val c = b.get(p).toInt() and 0xFF
            p = decodeAt(p, c)
            out.chars[n++] = decoded
        }
        out.len = n
        return out
    }

    /** The char decoded last by [decodeAt]. */
    private var decoded = ' '

    /** Decodes the char at [p] (its first byte [c]) into [decoded]; returns the next position. */
    private fun decodeAt(p: Int, c: Int): Int = when {
        c < 0x80 -> { decoded = c.toChar(); p + 1 }
        c < 0xE0 -> { decoded = (((c and 0x1F) shl 6) or (b.get(p + 1).toInt() and 0x3F)).toChar(); p + 2 }
        else -> {
            decoded = (((c and 0x0F) shl 12) or ((b.get(p + 1).toInt() and 0x3F) shl 6) or (b.get(p + 2).toInt() and 0x3F)).toChar()
            p + 3
        }
    }

    /** Item [i] compared with [key] in String order. */
    fun compare(i: Int, key: String): Int {
        var p = start(i)
        val e = end(i)
        var j = 0
        while (p < e && j < key.length) {
            p = decodeAt(p, b.get(p).toInt() and 0xFF)
            val d = decoded.compareTo(key[j])
            if (d != 0) return d
            j++
        }
        return if (p < e) 1 else if (j < key.length) -1 else 0
    }

    fun startsWith(i: Int, prefix: String): Boolean {
        var p = start(i)
        val e = end(i)
        for (j in prefix.indices) {
            if (p >= e) return false
            p = decodeAt(p, b.get(p).toInt() and 0xFF)
            if (decoded != prefix[j]) return false
        }
        return true
    }

    fun lowerBound(key: String): Int {
        var lo = 0
        var hi = count
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compare(mid, key) < 0) lo = mid + 1 else hi = mid
        }
        return lo
    }

    fun find(key: String): Int {
        val i = lowerBound(key)
        return if (i < count && compare(i, key) == 0) i else -1
    }

    /** Decodes chars of item [i] from byte offset [from] for [len] bytes into [out] from [at]; returns the chars written. */
    fun chars(i: Int, from: Int, len: Int, out: CharArray, at: Int): Int {
        var p = start(i) + from
        val e = p + len
        if (e > end(i)) throw IndexFormatException("label past its word")
        var n = at
        while (p < e) {
            p = decodeAt(p, b.get(p).toInt() and 0xFF)
            if (n == out.size) return -1
            out[n++] = decoded
        }
        return n - at
    }
}

/** Lists of varints (FORMAT.md). */
internal class VarList(b: ByteBuffer, s: Section) : ListSection(b, s)
/**
 * The typo tree (FORMAT.md): a radix tree over a sorted word list, walked with the columns of the
 * edit-distance table so a keystroke visits only the words that can be within k edits of the token,
 * instead of trying every word. Yields, ascending, every word with a prefix p, |token| - k ≤ |p| ≤
 * |token| + k, within k edits of the token: all the words the typo scan can accept (by the whole word
 * or by a prefix), and a few more, which it rejects as it does in the in-memory index.
 */
internal class Trie(private val b: ByteBuffer, s: Section, private val words: ByteList) {
    private val count: Int = s.int(b, 0)
    private val nodes: Int = s.at + 8

    init {
        if (count < 1 || 8L + count.toLong() * BinaryFormat.TRIE_NODE > s.length) throw IndexFormatException("bad typo tree")
    }

    private fun first(n: Int): Int = b.getInt(nodes + n * BinaryFormat.TRIE_NODE)
    private fun subtreeEnd(n: Int): Int = b.getInt(nodes + n * BinaryFormat.TRIE_NODE + 4)
    private fun labelFrom(n: Int): Int = Read.u16(b, nodes + n * BinaryFormat.TRIE_NODE + 8)
    private fun labelLen(n: Int): Int = Read.u16(b, nodes + n * BinaryFormat.TRIE_NODE + 10)
    private fun endWord(n: Int): Int {
        val e = subtreeEnd(n)
        return if (e >= count) words.count else first(e)
    }

    // scratch, reused (under the search lock)
    private var cols = IntArray(0)
    private var path = CharArray(64)
    private var label = CharArray(64)
    private var token = ""
    private var la = 0
    private var k = 0
    private var sink: IndexData.IntSink? = null

    fun candidates(token: String, k: Int, sink: IndexData.IntSink) {
        val la = token.length
        if (la <= k) {
            for (w in 0 until words.count) sink.accept(w)
            return
        }
        this.token = token
        this.la = la
        this.k = k
        this.sink = sink
        val maxDepth = la + k
        val need = (maxDepth + 1) * (la + 1)
        if (cols.size < need) cols = IntArray(need)
        if (path.size < maxDepth + 1) path = CharArray(maxDepth + 16)
        for (i in 0..la) cols[i] = i
        children(0, 0)
        this.sink = null
    }

    /** Walks the children of node [n], whose words share [depth] chars (the path so far). */
    private fun children(n: Int, depth: Int) {
        val end = subtreeEnd(n)
        if (end <= n || end > count) throw IndexFormatException("bad typo tree")
        var c = n + 1
        while (c < end) {
            child(c, depth)
            val next = subtreeEnd(c)
            if (next <= c || next > end) throw IndexFormatException("bad typo tree")
            c = next
        }
    }

    private fun child(c: Int, depth: Int) {
        val len = labelLen(c)
        if (len > label.size) label = CharArray(len)
        val chars = words.chars(first(c), labelFrom(c), len, label, 0)
        if (chars <= 0) throw IndexFormatException("bad typo tree") // every node below the root has a label: the walk goes deeper
        val maxDepth = la + k
        var j = depth
        for (x in 0 until chars) {
            if (j == maxDepth) return
            path[j] = label[x]
            j++
            column(j)
            val base = j * (la + 1)
            if (j >= la - k && cols[base + la] <= k) {
                // every word below shares this prefix, within k edits of the token
                val s = sink!!
                for (w in first(c) until endWord(c)) s.accept(w)
                return
            }
            if (j >= 2 && minOf(j) > k && minOf(j - 1) > k) return
        }
        if (j < maxDepth) children(c, j)
    }

    /** The least value of column [j] within the band (cells outside it exceed k). */
    private fun minOf(j: Int): Int {
        val base = j * (la + 1)
        var m = Int.MAX_VALUE
        for (i in maxOf(0, j - k)..minOf(la, j + k)) if (cols[base + i] < m) m = cols[base + i]
        return m
    }

    /**
     * Column [j] of the edit-distance table of the token against path[0, j), from columns j - 1 and j - 2.
     * Only the band |i - j| ≤ k is computed: a cell outside it is at least |i - j| > k and is kept as k + 1,
     * which changes no value within k (the walk only asks which cells are within k).
     */
    private fun column(j: Int) {
        val w = la + 1
        val cur = j * w
        val prev = cur - w
        val prev2 = prev - w
        val wc = path[j - 1]
        val over = k + 1
        val lo = maxOf(1, j - k)
        val hi = minOf(la, j + k)
        cols[cur] = if (j <= k) j else over
        if (lo > 1) cols[cur + lo - 1] = over
        for (i in lo..hi) {
            val qa = token[i - 1]
            val cost = if (qa == wc) 0 else 1
            var v = minOf(cols[prev + i] + 1, cols[cur + i - 1] + 1, cols[prev + i - 1] + cost)
            if (i > 1 && j > 1 && qa == path[j - 2] && token[i - 2] == wc) v = minOf(v, cols[prev2 + i - 2] + 1)
            cols[cur + i] = if (v > over) over else v
        }
        if (hi < la) cols[cur + hi + 1] = over
    }
}

/** The header and section table of a binary index, checked. */
internal class BinaryFile private constructor(
    val flags: Int,
    val entries: Int,
    val places: Int,
    val packVersion: Int,
    private val sections: Map<Int, Section>,
) {
    fun has(id: Int): Boolean = id in sections
    fun require(id: Int): Section = sections[id] ?: throw IndexFormatException("missing section $id")

    companion object {
        fun read(b: ByteBuffer, translit: Transliterator): BinaryFile {
            val size = b.limit()
            if (size < BinaryFormat.HEADER) throw IndexFormatException("too short for a binary index")
            for (i in BinaryFormat.MAGIC.indices) if (b.get(i) != BinaryFormat.MAGIC[i]) throw IndexFormatException("not a binary search index")
            // the file whole and its header intact first (both versions share the header), then whether this code reads it
            if (b.getLong(16) != size.toLong()) throw IndexFormatException("truncated: ${b.getLong(16)} bytes expected, $size found")
            val count = b.getInt(40)
            if (count < 1 || count > 256) throw IndexFormatException("bad section count")
            val tableEnd = BinaryFormat.HEADER + count * BinaryFormat.SECTION_ENTRY
            if (tableEnd > size) throw IndexFormatException("truncated section table")
            val head = ByteArray(tableEnd)
            for (i in 0 until tableEnd) head[i] = b.get(i)
            if (BinaryIndexWriter.headerCrc(head, tableEnd) != b.getInt(BinaryFormat.CRC_AT)) throw IndexFormatException("header checksum")
            val version = b.getInt(8)
            if (version != BinaryFormat.VERSION) throw IndexMismatchException("binary index version $version, this app reads ${BinaryFormat.VERSION}")
            val flags = b.getInt(12)
            if (b.getLong(24) != fingerprint(translit)) throw IndexMismatchException("written from other word lists or index logic")
            val sections = HashMap<Int, Section>()
            for (i in 0 until count) {
                val at = BinaryFormat.HEADER + i * BinaryFormat.SECTION_ENTRY
                val id = b.getInt(at)
                val off = b.getLong(at + 8)
                val len = b.getLong(at + 16)
                if (off < tableEnd || off % 8 != 0L || len < 0 || off + len > size || sections.put(id, Section(off.toInt(), len)) != null) {
                    throw IndexFormatException("bad section $id")
                }
            }
            val entries = b.getInt(44)
            val places = b.getInt(48)
            if (entries < 0 || entries > SearchIndex.ID_MASK || places < 0 || places > entries) throw IndexFormatException("bad entry count")
            val file = BinaryFile(flags, entries, places, b.getInt(52), sections)
            // the names were normalized with this runtime's Unicode tables only if they agree on their characters
            val chars = file.require(BinaryFormat.CHARS)
            val n = chars.int(b, 0)
            if (n < 0 || 4L + 4L * n > chars.length) throw IndexFormatException("bad characters section")
            val points = IntArray(n) { chars.int(b, 4 + 4 * it) }
            if (BinaryFormat.charProperties(points) != b.getLong(32)) throw IndexMismatchException("written with other Unicode tables")
            return file
        }

        private var cached: Pair<Transliterator, Long>? = null

        @Synchronized
        private fun fingerprint(t: Transliterator): Long {
            cached?.let { if (it.first === t) return it.second }
            return BinaryFormat.fingerprint(t).also { cached = t to it }
        }
    }
}
