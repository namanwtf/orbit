package org.orbitmaps.search

import java.io.OutputStream
import java.util.zip.CRC32

/** What a pack's binary index keeps besides the search index: what the app's place index builds from the rest of the file. */
internal class PackSide(
    val version: Int,
    val addresses: Boolean,
    /** The `"tags"` section read before the items, or null when the file has none there. */
    val tags: Map<String, IntArray>?,
    val loc: List<String>,
    /** The rows the app keeps something of (all but plain address rows), in file order: position in `"items"`. */
    val rowIndex: IntArray,
    /** The entry each row made, or -1 (a row without a name makes none). */
    val rowEntry: IntArray,
    val rowNames: List<String>,
    val rowKinds: List<String>,
    val rowLon: DoubleArray,
    val rowLat: DoubleArray,
    val rowRank: IntArray,
    /** Each row's details object ([JsonReader.nextValue]), or null. */
    val rowDetails: List<Map<*, *>?>,
    /** Length of the search file (uncompressed), or -1 when not known. */
    var sourceBytes: Long = -1,
    /** SHA-256 of the search file, or null. */
    var sourceSha256: ByteArray? = null,
)

/** Writes the binary index (FORMAT.md) of an index built in memory. */
internal class BinaryIndexWriter(
    private val d: HeapData,
    private val translit: Transliterator,
    /** The code points from U+0080 up of every name and Latin form the index was built from, ascending. */
    private val chars: IntArray,
    private val side: PackSide?,
) {
    private val sections = ArrayList<Pair<Int, Bytes>>()

    private fun section(id: Int, fill: Bytes.() -> Unit) {
        sections.add(id to Bytes().apply(fill))
    }

    private fun packed(id: Int, values: IntArray) = section(id) { Packed.write(values, out = this) }

    fun write(out: OutputStream) {
        val t = d.entries
        val n = t.size
        attributes()
        coordinates()
        names()
        packed(BinaryFormat.ENTRY_TAILS, IntArray(n) { e ->
            val x = t.tails[e]
            if (x < 0) 0 else 1 + 2 * (x and EntryTable.OWN_NORM.inv()) + (if (x and EntryTable.OWN_NORM != 0) 1 else 0)
        })
        packed(BinaryFormat.ENTRY_PLACES, IntArray(n) { e -> e - d.placeOf[e].also { check(it <= e) { "a place after its variant" } } })
        section(BinaryFormat.TAIL_NAMES) { strings(t.tailNames.asList()) }
        section(BinaryFormat.TAIL_NORMS) { byteList(t.tailNorms.asList()) }
        section(BinaryFormat.KINDS) { strings(t.kindNames.asList()) }
        section(BinaryFormat.REGIONS) {
            int(t.regionNames.size)
            for (s in t.regionStart) int(s)
            for (r in t.regionNames) int(if (r == null) 1 else 0)
            strings(t.regionNames.map { it.orEmpty() })
        }
        section(BinaryFormat.CORE) {
            int(t.coreIds.size)
            for (e in t.coreIds) int(e)
            byteList(t.coreNorms.asList())
        }
        section(BinaryFormat.KIND_PLACES) {
            val lists = Array(t.kindCount) { IntList() }
            for (e in 0 until n) if (d.placeOf[e] == e) lists[t.kindCode(e)].add(e)
            ascendingLists(lists.size) { i, sink -> for (j in 0 until lists[i].size) sink(lists[i][j]) }
        }
        section(BinaryFormat.VOCAB) { byteList(d.vocab.map { BinaryFormat.cesu(it) }, plain = true) }
        packed(BinaryFormat.WORD_COUNTS, d.wordCounts)
        section(BinaryFormat.POSTINGS) { postings() }
        section(BinaryFormat.TAIL_ENTRIES) { tailEntries() }
        section(BinaryFormat.SKELS) { byteList(d.skels.map { BinaryFormat.cesu(it) }, plain = true) }
        section(BinaryFormat.SKEL_WORDS) { ascendingLists(d.skels.size) { i, sink -> for (w in d.skelWordIds[i]) sink(w) } }
        section(BinaryFormat.VOCAB_TRIE) { trie(d.vocab) }
        section(BinaryFormat.SKEL_TRIE) { trie(d.skels) }
        section(BinaryFormat.CHARS) {
            int(chars.size)
            for (c in chars) int(c)
        }
        if (side != null) packSections(side)
        layout(out)
    }

    /**
     * What scoring reads of every entry a query touches (kind, rank, word counts, flags, first byte of the
     * normalized name) takes few distinct values: each distinct combination is kept once (ATTRS) and an
     * entry holds its number (ENTRY_ATTRS), one read for all of them.
     */
    private fun attributes() {
        val t = d.entries
        val n = t.size
        val ids = HashMap<Long, Int>()
        val table = ArrayList<Long>()
        val of = IntArray(n)
        for (e in 0 until n) {
            var f = 0
            if (d.isCrossScript(e)) f = f or BinaryFormat.A_CROSS_SCRIPT
            if (t.hasCore(e)) f = f or BinaryFormat.A_CORE
            val v = (t.kindCodes[e].toLong() and 0xFF) or
                ((t.ranks[e].toLong() and 0xFF) shl 8) or
                ((d.coreWords[e].toLong() and 0xFF) shl 16) or
                ((d.descriptive[e].toLong() and 0xFF) shl 24) or
                (f.toLong() shl 32) or
                ((t.normFirstByte(e).toLong() and 0xFF) shl 40)
            of[e] = ids.getOrPut(v) { table.add(v); table.size - 1 }
        }
        section(BinaryFormat.ATTRS) {
            int(table.size)
            int(0)
            for (v in table) long(v)
        }
        val wide = table.size > 0x10000
        section(BinaryFormat.ENTRY_ATTRS) {
            int(if (wide) 4 else 2)
            int(0)
            for (a in of) if (wide) int(a) else short(a)
            long(0)
        }
    }

    /**
     * Coordinates in micro-degrees, divided by the largest of 10 and 1 that divides them all (packs carry
     * five decimals), as packed ints: neighbouring entries are near each other.
     */
    private fun coordinates() {
        val t = d.entries
        val n = t.size
        fun scale(c: IntArray) = if ((0 until n).all { c[it] % 10 == 0 }) 10 else 1
        val lonScale = scale(t.lonE6)
        val latScale = scale(t.latE6)
        section(BinaryFormat.ENTRY_COORDS) {
            int(lonScale)
            int(latScale)
            PackedPairs.write(IntArray(n) { t.lonE6[it] / lonScale }, IntArray(n) { t.latE6[it] / latScale }, this)
        }
    }

    /**
     * Names: an entry's name head and normalized head ("12a" and "12a", "Albert Heijn" and "albert heijn")
     * are kept once for every entry that has the same pair (house numbers repeat on every street, chains
     * in every street), the most used first so their numbers are small; the normalized head is not kept
     * when it is the head itself or the head in ASCII lower case.
     */
    private fun names() {
        val t = d.entries
        val n = t.size
        class Name(val first: Int, val record: ByteArray) {
            var uses = 0
        }
        val byKey = HashMap<String, Name>()
        val keys = arrayOfNulls<Name>(n)
        for (e in 0 until n) {
            val s = t.textStart[e]
            val hl = t.nameLen[e].toInt()
            val end = t.textStart[e + 1]
            // the bytes and where the head ends identify the pair
            val key = String(t.text, s, end - s, Charsets.ISO_8859_1) + '\u0000' + hl
            val name = byKey.getOrPut(key) { Name(e, nameRecord(t.text, s, hl, end)) }
            name.uses++
            keys[e] = name
        }
        val order = byKey.values.sortedWith(compareByDescending<Name> { it.uses }.thenBy { it.first })
        val idOf = HashMap<Name, Int>(order.size * 2)
        for ((i, x) in order.withIndex()) idOf[x] = i
        packed(BinaryFormat.ENTRY_NAMES, IntArray(n) { idOf.getValue(keys[it]!!) })
        section(BinaryFormat.NAMES) { byteList(order.map { it.record }) }
    }

    /** varint(head length << 2 | how the normalized head is kept), the head, the normalized head when stored. */
    private fun nameRecord(text: ByteArray, s: Int, hl: Int, end: Int): ByteArray {
        val nl = end - s - hl
        var same = nl == hl
        var lower = nl == hl
        if (nl == hl) for (i in 0 until hl) {
            val c = text[s + i]
            val m = text[s + hl + i]
            if (c != m) same = false
            if (lowerAscii(c) != m) lower = false
        }
        val rule = if (same) BinaryFormat.NORM_SAME else if (lower) BinaryFormat.NORM_LOWER else BinaryFormat.NORM_STORED
        val out = Bytes(hl + nl + 4)
        out.varint((hl shl 2) or rule)
        out.bytes(text, s, hl)
        if (rule == BinaryFormat.NORM_STORED) out.bytes(text, s + hl, nl)
        return out.toArray()
    }

    private fun Bytes.postings() {
        val v = d.vocab.size
        val starts = IntArray(v + 1)
        val data = Bytes(d.post.size * 2)
        for (w in 0 until v) {
            starts[w] = data.size
            var lastEntry = 0
            var lastTail = 0
            for (i in d.postStart[w] until d.postStart[w + 1]) {
                val x = d.post[i]
                val id = x and SearchIndex.ID_MASK
                val flags = x ushr 29
                val tail = x and SearchIndex.TAIL_FLAG != 0
                val delta = if (tail) id - lastTail else id - lastEntry
                if (tail) lastTail = id else lastEntry = id
                val zig = ((delta shl 1) xor (delta shr 31)).toLong() and 0xFFFFFFFFL
                data.varlong((zig shl 3) or flags.toLong())
            }
        }
        starts[v] = data.size
        list(starts, data.a, data.size)
    }

    /** The entries of each shared tail: varint(gap to the previous one, less one), from -1. */
    private fun Bytes.tailEntries() {
        val count = d.tailStart.size - 1
        val starts = IntArray(count + 1)
        val data = Bytes(d.tailEntryIds.size * 2)
        for (i in 0 until count) {
            starts[i] = data.size
            var last = -1
            for (j in d.tailStart[i] until d.tailStart[i + 1]) {
                val x = d.tailEntryIds[j]
                check(x > last) { "tail $i is not ascending" }
                data.varint(x - last - 1)
                last = x
            }
        }
        starts[count] = data.size
        list(starts, data.a, data.size)
    }

    /**
     * Lists of ascending ints as runs of consecutive ones: varint(gap from the end of the previous run, or
     * the first value), varint(run length - 1).
     */
    private inline fun Bytes.ascendingLists(count: Int, items: (Int, (Int) -> Unit) -> Unit) {
        val starts = IntArray(count + 1)
        val data = Bytes()
        for (i in 0 until count) {
            starts[i] = data.size
            var last = -1
            var runStart = -1
            var prevEnd = 0 // one past the previous run
            items(i) { x ->
                check(x > last) { "list $i is not ascending" }
                if (runStart >= 0 && x == last + 1) {
                    last = x
                    return@items
                }
                if (runStart >= 0) {
                    data.varint(runStart - prevEnd)
                    data.varint(last - runStart)
                    prevEnd = last + 1
                }
                runStart = x
                last = x
            }
            if (runStart >= 0) {
                data.varint(runStart - prevEnd)
                data.varint(last - runStart)
            }
        }
        starts[count] = data.size
        list(starts, data.a, data.size)
    }

    /**
     * A radix tree over sorted [words] (FORMAT.md, "Typo tree"): nodes in preorder, each one
     * the run of words that share its prefix; a node's label is read from its first word.
     */
    private fun Bytes.trie(words: Array<String>) {
        val out = IntList()
        fun byteOffset(w: Int, chars: Int): Int {
            if (chars == 0) return 0 // also the root of an empty list, which has no word to read
            var p = 0
            val s = words[w]
            for (i in 0 until chars) p += if (s[i].code < 0x80) 1 else if (s[i].code < 0x800) 2 else 3
            return p
        }
        fun emit(first: Int, depthChars: Int, labelChars: Int): Int {
            val id = out.size / 4
            val from = byteOffset(first, depthChars)
            val to = byteOffset(first, depthChars + labelChars)
            check(to <= 0xFFFF) { "word too long for the typo tree" }
            out.add(first); out.add(0); out.add(from); out.add(to - from)
            return id
        }
        // the node of words [lo, hi), which share `depth` chars, its label starting at char `labelFrom`
        fun subtree(lo: Int, hi: Int, depth: Int, labelFrom: Int) {
            val id = emit(lo, labelFrom, depth - labelFrom)
            var i = lo
            if (i < hi && words[i].length == depth) i++ // the word that is the prefix itself comes first
            while (i < hi) {
                val c = words[i][depth]
                var j = i + 1
                while (j < hi && words[j].length > depth && words[j][depth] == c) j++
                // sorted words: the group's common prefix is that of its first and last word
                val a = words[i]
                val b = words[j - 1]
                var k = depth + 1
                while (k < a.length && k < b.length && a[k] == b[k]) k++
                subtree(i, j, if (j - 1 == i) a.length else k, depth)
                i = j
            }
            out.setEnd(id, out.size / 4)
        }
        if (words.isNotEmpty()) subtree(0, words.size, 0, 0) else out.setEnd(emit(0, 0, 0), 1)
        val count = out.size / 4
        int(count)
        int(0)
        for (x in 0 until count) {
            int(out[4 * x])
            int(out[4 * x + 1])
            short(out[4 * x + 2])
            short(out[4 * x + 3])
        }
    }

    private fun IntList.setEnd(node: Int, end: Int) = set(4 * node + 1, end)

    private fun packSections(s: PackSide) {
        val t = d.entries
        val rows = s.rowIndex.size
        packed(BinaryFormat.ROW_ENTRIES, s.rowEntry)
        packed(BinaryFormat.ROW_ITEMS, IntArray(rows) { r -> s.rowIndex[r] - maxOf(s.rowEntry[r], 0) })
        // A row is read from its entry; one that has none, or whose entry does not give back the row exactly
        // (a name cut short, a rank out of a byte's range, coordinates with more decimals), is kept whole.
        val others = Bytes()
        var otherCount = 0
        for (r in 0 until rows) {
            val e = s.rowEntry[r]
            if (e >= 0 && t.name(e) == s.rowNames[r] && t.kind(e) == s.rowKinds[r] && t.rank(e) == s.rowRank[r] &&
                t.lon(e).toRawBits() == s.rowLon[r].toRawBits() && t.lat(e).toRawBits() == s.rowLat[r].toRawBits()
            ) continue
            otherCount++
            others.int(r)
            others.int(s.rowRank[r])
            others.long(s.rowLon[r].toRawBits())
            others.long(s.rowLat[r].toRawBits())
            val name = s.rowNames[r].toByteArray(Charsets.UTF_8)
            val kind = s.rowKinds[r].toByteArray(Charsets.UTF_8)
            others.int(name.size)
            others.int(kind.size)
            others.bytes(name)
            others.bytes(kind)
            others.align(4)
        }
        section(BinaryFormat.ROW_OTHERS) {
            int(otherCount)
            int(0)
            bytes(others.a, 0, others.size)
        }
        // No TAGS section: the file had none before its items (an empty one is not the same to the app).
        s.tags?.let { all ->
            val tags = all.keys.toList()
            section(BinaryFormat.TAGS) { strings(tags) }
            section(BinaryFormat.TAG_POSITIONS) {
                int(tags.size)
                var at = 0
                int(0)
                for (tag in tags) {
                    at += all.getValue(tag).size
                    int(at)
                }
                for (tag in tags) for (p in all.getValue(tag)) int(p)
            }
        }
        section(BinaryFormat.LOC) { strings(s.loc) }
        // details by place key, rows of one key in file order (the reader takes the last one that holds something)
        val withDetails = (0 until rows).filter { s.rowDetails[it] != null }
        val keys = LongArray(rows)
        for (r in withDetails) keys[r] = PlaceKey.of(s.rowNames[r], s.rowKinds[r], s.rowLon[r], s.rowLat[r])
        val order = withDetails.sortedWith(compareBy<Int> { keys[it] }.thenBy { it })
        val dict = Values.dictionary(order.map { s.rowDetails[it] })
        section(BinaryFormat.DETAIL_STRINGS) { strings(dict.keys.toList()) }
        section(BinaryFormat.DETAILS) { byteList(order.map { r -> Bytes(64).also { Values.write(s.rowDetails[r], it, dict) }.toArray() }) }
        section(BinaryFormat.DETAIL_KEYS) { for (r in order) long(keys[r]) }
        val detailOf = IntArray(rows)
        for ((i, r) in order.withIndex()) detailOf[r] = i + 1
        packed(BinaryFormat.ROW_DETAILS, detailOf)
        section(BinaryFormat.SOURCE) {
            long(s.sourceBytes)
            bytes(s.sourceSha256 ?: ByteArray(32))
        }
    }

    private fun layout(out: OutputStream) {
        val count = sections.size
        val tableEnd = BinaryFormat.HEADER + count * BinaryFormat.SECTION_ENTRY
        var at = align8(tableEnd.toLong())
        val offsets = LongArray(count)
        for ((i, s) in sections.withIndex()) {
            offsets[i] = at
            at = align8(at + s.second.size)
        }
        val total = at
        check(total < Int.MAX_VALUE) { "index too large: $total bytes" }
        val head = Bytes(tableEnd)
        head.bytes(BinaryFormat.MAGIC)
        head.int(BinaryFormat.VERSION)
        var flags = 0
        if (side != null) {
            flags = flags or BinaryFormat.FLAG_PACK
            if (side.addresses) flags = flags or BinaryFormat.FLAG_ADDRESSES
        }
        head.int(flags)
        head.long(total)
        head.long(BinaryFormat.fingerprint(translit))
        head.long(BinaryFormat.charProperties(chars))
        head.int(count)
        head.int(d.size)
        head.int(d.places)
        head.int(side?.version ?: 0)
        head.int(0) // CRC32 of the header and section table, set below
        head.int(0)
        check(head.size == BinaryFormat.HEADER)
        for ((i, s) in sections.withIndex()) {
            head.int(s.first)
            head.int(0)
            head.long(offsets[i])
            head.long(s.second.size.toLong())
        }
        head.setInt(BinaryFormat.CRC_AT, headerCrc(head.a, tableEnd))
        out.write(head.a, 0, head.size)
        var written = head.size.toLong()
        val zeros = ByteArray(8)
        for ((i, s) in sections.withIndex()) {
            out.write(zeros, 0, (offsets[i] - written).toInt())
            out.write(s.second.a, 0, s.second.size)
            written = offsets[i] + s.second.size
        }
        out.write(zeros, 0, (total - written).toInt())
    }

    companion object {
        fun align8(x: Long): Long = (x + 7) and 7L.inv()

        /** ASCII upper case to lower case; any other byte as it is. */
        fun lowerAscii(c: Byte): Byte = if (c in 0x41..0x5A) (c + 32).toByte() else c

        /** CRC32 of [a] up to [end] with the CRC field itself as zeros. */
        fun headerCrc(a: ByteArray, end: Int): Int {
            val c = CRC32()
            c.update(a, 0, BinaryFormat.CRC_AT)
            c.update(ByteArray(4))
            c.update(a, BinaryFormat.CRC_AT + 4, end - BinaryFormat.CRC_AT - 4)
            return c.value.toInt()
        }
    }
}
