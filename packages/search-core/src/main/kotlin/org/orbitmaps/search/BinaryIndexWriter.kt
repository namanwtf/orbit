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
    /** The rows the app keeps something of (all but plain address rows), in file order. */
    val rowIndex: IntArray,
    val rowNames: List<String>,
    val rowKinds: IntArray,
    val kindNames: List<String>,
    val rowLon: DoubleArray,
    val rowLat: DoubleArray,
    val rowRank: IntArray,
    val rowDetails: IntArray,
    /** The details objects ([Values]), one per row that has one, in file order. */
    val details: List<ByteArray>,
    /** [PlaceKey] of the row of each details object. */
    val detailKeys: LongArray,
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

    fun write(out: OutputStream) {
        val t = d.entries
        val n = t.size
        section(BinaryFormat.ENTRIES) {
            for (e in 0 until n) {
                int(t.lonE6[e])
                int(t.latE6[e])
                int(t.textStart[e])
                int(t.tails[e])
            }
        }
        // read for every entry a query word touches: a column of its own
        section(BinaryFormat.ENTRY_KINDS) { bytes(t.kindCodes) }
        section(BinaryFormat.ENTRY_META) {
            for (e in 0 until n) {
                byte(t.ranks[e].toInt())
                byte(d.coreWords[e].toInt())
                byte(d.descriptive[e].toInt())
                var f = 0
                if (d.isCrossScript(e)) f = f or BinaryFormat.E_CROSS_SCRIPT
                if (t.hasCore(e)) f = f or BinaryFormat.E_CORE
                if (d.placeOf[e] != e) f = f or BinaryFormat.E_VARIANT
                byte(f)
                byte(t.normFirstByte(e).toInt())
                byte(0)
                short(t.nameLen[e].toInt())
            }
        }
        check(t.textStart[n] == t.text.size) { "text ends past its entries" }
        section(BinaryFormat.TEXT) { bytes(t.text) }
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
        section(BinaryFormat.VARIANTS) {
            for (e in 0 until n) if (d.placeOf[e] != e) {
                int(e)
                int(d.placeOf[e])
            }
        }
        section(BinaryFormat.KIND_PLACES) {
            val lists = Array(t.kindCount) { IntList() }
            for (e in 0 until n) if (d.placeOf[e] == e) lists[t.kindCode(e)].add(e)
            ascendingLists(lists.size) { i, sink -> for (j in 0 until lists[i].size) sink(lists[i][j]) }
        }
        section(BinaryFormat.VOCAB) { byteList(d.vocab.map { BinaryFormat.cesu(it) }) }
        section(BinaryFormat.WORD_COUNTS) { for (c in d.wordCounts) int(c) }
        section(BinaryFormat.POSTINGS) { postings() }
        section(BinaryFormat.TAIL_ENTRIES) {
            // plain ints: a street's addresses are expanded for every query word its tail has, the hottest list
            val count = d.tailStart.size - 1
            int(count)
            for (s in d.tailStart) int(4 * s)
            for (i in 0 until count) {
                var last = -1
                for (j in d.tailStart[i] until d.tailStart[i + 1]) {
                    val x = d.tailEntryIds[j]
                    check(x > last) { "tail $i is not ascending" }
                    int(x)
                    last = x
                }
            }
            long(0)
        }
        section(BinaryFormat.SKELS) { byteList(d.skels.map { BinaryFormat.cesu(it) }) }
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
        list(starts, data)
    }

    /**
     * Lists of ascending ints as runs of consecutive ones: varint(gap from the end of the previous run, or
     * the first value), varint(run length - 1). A street's addresses are consecutive entries, so most of a
     * shared tail's list is one run.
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
        list(starts, data)
    }

    /** The list layout: count, count + 1 byte offsets into the data, the data, 8 zero bytes (read 8 at a time). */
    private fun Bytes.list(starts: IntArray, data: Bytes) {
        int(starts.size - 1)
        for (s in starts) int(s)
        bytes(data.a, 0, data.size)
        long(0)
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
        val rows = s.rowIndex.size
        val text = Bytes()
        section(BinaryFormat.ROWS) {
            for (r in 0 until rows) {
                val b = s.rowNames[r].toByteArray(Charsets.UTF_8)
                int(s.rowIndex[r])
                int(text.size)
                int(b.size)
                text.bytes(b)
                int(s.rowKinds[r])
                int(s.rowRank[r])
                int(s.rowDetails[r])
                long(java.lang.Double.doubleToRawLongBits(s.rowLon[r]))
                long(java.lang.Double.doubleToRawLongBits(s.rowLat[r]))
            }
        }
        section(BinaryFormat.ROW_TEXT) { bytes(text.a, 0, text.size) }
        section(BinaryFormat.ROW_KINDS) { strings(s.kindNames) }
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
        section(BinaryFormat.DETAILS) { byteList(s.details) }
        section(BinaryFormat.SOURCE) {
            long(s.sourceBytes)
            bytes(s.sourceSha256 ?: ByteArray(32))
        }
        section(BinaryFormat.DETAILS_KEYS) {
            // by key, rows of one key in file order (the reader takes the last one that holds something)
            val order = s.detailKeys.indices.sortedWith(compareBy<Int> { s.detailKeys[it] }.thenBy { it })
            for (i in order) {
                long(s.detailKeys[i])
                int(i)
                int(0)
            }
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
