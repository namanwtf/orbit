package org.orbitmaps.search

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.io.Reader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.BitSet
import java.util.zip.GZIPInputStream
import kotlin.system.exitProcess

/**
 * A region pack's binary search index (`<region>-search-v2.bin`, FORMAT.md): the [SearchIndex] of the
 * pack's search file, written once when the pack is built ([write]) and opened in place on the
 * phone ([open], a read-only memory map) instead of parsing the file and building the index there.
 *
 * Besides the index it keeps what the app's place index takes from the same file: the rows it
 * keeps something of (every row but plain address rows: name, kind, position, rank, details),
 * the `"tags"` and `"loc"` sections, and the details objects by place ([detailsOf]).
 */
class PackIndex private constructor(
    /** The search index, answering exactly as one built from the pack's search file. */
    val index: SearchIndex,
    private val b: ByteBuffer,
    private val file: BinaryFile,
) {
    /** The `"v"` of the search file. */
    val version: Int get() = file.packVersion

    /** The search file had address rows. */
    val hasAddresses: Boolean get() = file.flags and BinaryFormat.FLAG_ADDRESSES != 0

    private val rowEntries = PackedInts(b, file.require(BinaryFormat.ROW_ENTRIES))
    private val rowItems = PackedInts(b, file.require(BinaryFormat.ROW_ITEMS))
    private val rowDetailIds = PackedInts(b, file.require(BinaryFormat.ROW_DETAILS))
    private val details = ByteList(b, file.require(BinaryFormat.DETAILS))
    private val detailStrings = ByteList(b, file.require(BinaryFormat.DETAIL_STRINGS))
    private val keys = file.require(BinaryFormat.DETAIL_KEYS)
    private val keyCount = (keys.length / 8).toInt()

    /** Number of rows kept ([rowIndex]…). */
    val rows: Int = rowEntries.size

    init {
        if (rowItems.size != rows || rowDetailIds.size != rows || keys.length % 8 != 0L || keyCount != details.count) {
            throw IndexFormatException("bad rows")
        }
    }

    /** A row its entry does not give back (no name, a name cut short…), kept whole: by row number. */
    private class Other(val name: String, val kind: String, val lon: Double, val lat: Double, val rank: Int)

    private val others: Map<Int, Other> by lazy {
        val s = file.require(BinaryFormat.ROW_OTHERS)
        val n = s.int(b, 0)
        if (n < 0 || n > rows) throw IndexFormatException("bad rows")
        val out = HashMap<Int, Other>(n * 2)
        var p = 8
        repeat(n) {
            val r = s.int(b, p)
            val rank = s.int(b, p + 4)
            if (p + 32L > s.length) throw IndexFormatException("bad rows")
            val lon = b.getDouble(s.at + p + 8)
            val lat = b.getDouble(s.at + p + 16)
            val nameLen = s.int(b, p + 24)
            val kindLen = s.int(b, p + 28)
            if (r !in 0 until rows || nameLen < 0 || kindLen < 0 || p + 32L + nameLen + kindLen > s.length) throw IndexFormatException("bad rows")
            val name = Read.utf8(b, s.at + p + 32, nameLen)
            val kind = Read.utf8(b, s.at + p + 32 + nameLen, kindLen)
            out[r] = Other(name, kind, lon, lat, rank)
            p = (p + 32 + nameLen + kindLen + 3) and 3.inv()
        }
        out
    }

    private fun entry(r: Int): Int {
        if (r < 0 || r >= rows) throw IndexOutOfBoundsException("row $r of $rows")
        return rowEntries[r]
    }

    /** The row's entry, or -1 when it is kept whole ([others]). */
    private fun rowEntry(r: Int): Int {
        val e = entry(r)
        return if (e < 0 || (others.isNotEmpty() && r in others)) -1 else e
    }

    private fun other(r: Int): Other = others[r] ?: throw IndexFormatException("row $r without its entry")

    private val data: IndexData get() = index.data

    /** Position of row [r] in the file's `"items"`. */
    fun rowIndex(r: Int): Int = rowItems[r] + maxOf(entry(r), 0)

    fun rowName(r: Int): String = rowEntry(r).let { e -> if (e < 0) other(r).name else data.name(e) }
    fun rowKind(r: Int): String = rowEntry(r).let { e -> if (e < 0) other(r).kind else data.kind(e) }
    fun rowRank(r: Int): Int = rowEntry(r).let { e -> if (e < 0) other(r).rank else data.rank(e) }
    fun rowLon(r: Int): Double = rowEntry(r).let { e -> if (e < 0) other(r).lon else data.lon(e) }
    fun rowLat(r: Int): Double = rowEntry(r).let { e -> if (e < 0) other(r).lat else data.lat(e) }

    /** The details object of row [r] as [JsonReader.nextValue] read it, or null. */
    fun rowDetails(r: Int): Map<*, *>? {
        val d = rowDetailIds[r]
        return if (d == 0) null else detailsValue(d - 1)
    }

    private fun detailsValue(d: Int): Map<*, *> =
        Values.read(b, details.start(d), details.end(d), detailStrings) as? Map<*, *> ?: throw IndexFormatException("bad details")

    /** The `"tags"` section: tag → positions in `"items"`; null when the file has none before its items. */
    fun tags(): Map<String, IntArray>? {
        if (!file.has(BinaryFormat.TAGS)) return null
        val names = ByteList(b, file.require(BinaryFormat.TAGS))
        val pos = file.require(BinaryFormat.TAG_POSITIONS)
        val n = pos.int(b, 0)
        if (n != names.count) throw IndexFormatException("bad tags")
        val out = LinkedHashMap<String, IntArray>()
        val values = 4 + 4 * (n + 1)
        for (t in 0 until n) {
            val from = pos.int(b, 4 + 4 * t)
            val to = pos.int(b, 8 + 4 * t)
            if (from < 0 || to < from) throw IndexFormatException("bad tags")
            out[names.string(t)] = IntArray(to - from) { pos.int(b, values + 4 * (from + it)) }
        }
        return out
    }

    /** The `"loc"` section. */
    fun loc(): List<String> = ByteList(b, file.require(BinaryFormat.LOC)).let { l -> List(l.count) { l.string(it) } }

    /**
     * The details of the place with [PlaceKey] [key] as the app keeps them: of the rows with that key
     * that have a details object, the last one that [parse] makes something of.
     */
    fun <T : Any> detailsOf(key: Long, parse: (Map<*, *>) -> T?): T? {
        var lo = 0
        var hi = keyCount
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (b.getLong(keys.at + mid * 8) < key) lo = mid + 1 else hi = mid
        }
        var end = lo
        while (end < keyCount && b.getLong(keys.at + end * 8) == key) end++
        for (i in end - 1 downTo lo) parse(detailsValue(i))?.let { return it }
        return null
    }

    /** Whether any row has details. */
    val hasDetails: Boolean get() = keyCount > 0

    /**
     * Length of the search file this index was written from (uncompressed), -1 when not recorded. The
     * app does not need the search file to check a binary index (the header holds its own checks); this
     * says which file it stands for.
     */
    val sourceBytes: Long = if (file.has(BinaryFormat.SOURCE)) file.require(BinaryFormat.SOURCE).let { s ->
        if (s.length < 40) throw IndexFormatException("bad source section")
        b.getLong(s.at)
    } else -1L

    companion object {
        /** A pack's binary index file ("amsterdam-search-v2.bin"; version 1 files were "-search.bin"). */
        const val SUFFIX = "-search-v2.bin"

        /**
         * Opens a pack's binary index in place. Throws [IndexFormatException] when it is not one this code
         * reads: [IndexMismatchException] for an intact file of another version, word lists or Unicode tables
         * (the pack's search file is what this code can read then), a plain [IndexFormatException] for a
         * damaged one (truncated, corrupt, without the pack sections).
         */
        fun open(buffer: ByteBuffer, translit: Transliterator = Transliterator.default): PackIndex {
            val (data, file) = BinaryData.open(buffer, translit)
            if (file.flags and BinaryFormat.FLAG_PACK == 0) throw IndexFormatException("no pack sections")
            return PackIndex(SearchIndex(data, translit), buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN), file)
        }

        /** Maps [file] read-only and opens it ([open]); the mapping stays valid after the file is closed or replaced. */
        fun open(file: File, translit: Transliterator = Transliterator.default): PackIndex = open(map(file), translit)

        fun map(file: File): ByteBuffer = RandomAccessFile(file, "r").use { f ->
            f.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length())
        }

        /**
         * Reads a pack's search file and writes its binary index to [out], building the index with the same
         * code the app uses for the file. Throws when the file cannot be written faithfully (two `"tags"`
         * sections, or a `"loc"` section after the items): no binary index is better than one that answers otherwise.
         */
        fun write(
            reader: Reader, out: OutputStream, translit: Transliterator = Transliterator.default,
            sourceBytes: () -> Long = { -1L }, sourceSha256: () -> ByteArray? = { null },
        ) {
            val builder = SearchIndex.Builder(translit)
            val sink = WriterSink(builder)
            PackJson.read(reader, sink)
            val side = sink.side().apply {
                this.sourceBytes = sourceBytes()
                this.sourceSha256 = sourceSha256()
            }
            val index = builder.build()
            BinaryIndexWriter(index.data as HeapData, translit, sink.chars(), side).write(out)
        }

        /** `PackIndex <search.json[.gz]> <out.bin>`: the pack pipeline's step (infra/scripts/build-search-binary.sh). */
        @JvmStatic
        fun main(args: Array<String>) {
            if (args.size != 2) {
                System.err.println("usage: PackIndex <search.json[.gz]> <out-search-v2.bin>")
                exitProcess(2)
            }
            val src = File(args[0])
            val dst = File(args[1])
            val tmp = File(dst.path + ".part")
            val t0 = System.nanoTime()
            val digest = MessageDigest.getInstance("SHA-256")
            var length = 0L
            val counted = object : FilterInputStream(DigestInputStream(input(src), digest)) {
                override fun read(): Int = super.read().also { if (it >= 0) length++ }
                override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) length += it }
            }
            counted.bufferedReader(Charsets.UTF_8).use { r ->
                BufferedOutputStream(FileOutputStream(tmp), 1 shl 16).use { write(r, it, sourceBytes = { length }, sourceSha256 = { digest.digest() }) }
            }
            // check what was written opens and holds the same entries before it replaces anything
            val check = open(tmp)
            if (!tmp.renameTo(dst)) error("cannot rename $tmp to $dst")
            println("${dst.name}: ${dst.length()} bytes, ${check.index.size} entries, ${check.rows} rows, ${(System.nanoTime() - t0) / 1_000_000} ms")
        }

        private fun input(f: File): InputStream {
            val raw = FileInputStream(f).buffered(1 shl 16)
            raw.mark(2)
            val gz = raw.read() == 0x1F && raw.read() == 0x8B
            raw.reset()
            return if (gz) GZIPInputStream(raw, 1 shl 16) else raw
        }
    }

    /** Collects, while the index is built, what the app keeps besides it. */
    private class WriterSink(private val builder: SearchIndex.Builder) : PackJson.Sink {
        private var version = 0
        private var sawRow = false
        private var tags: Map<String, IntArray>? = null
        private var tagPositions = IntArray(0)
        private var loc: List<String> = emptyList()
        private var locSeen = false
        private var addresses = 0
        private val chars = BitSet()
        private val rowIndex = IntList()
        private val rowNames = ArrayList<String>()
        private val rowEntry = IntList()
        private val rowKinds = ArrayList<String>()
        private var rowLon = DoubleArray(1024)
        private var rowLat = DoubleArray(1024)
        private val rowRank = IntList()
        private val rowDetails = ArrayList<Map<*, *>?>()

        override fun version(v: Int) {
            version = v
        }

        override val wantsTags: Boolean get() = !sawRow

        override fun tags(section: Map<String, IntArray>) {
            check(tags == null) { "two \"tags\" sections" }
            tags = section
            tagPositions = section.values.flatMap { it.asIterable() }.distinct().sorted().toIntArray()
        }

        override fun loc(list: List<String>) {
            check(!locSeen && !sawRow) { "a \"loc\" section after the items or twice" }
            locSeen = true
            loc = list
        }

        override fun row(index: Int, name: TextBuffer, kind: String, lon: Double, lat: Double, rank: Int, latin: String?, details: Map<*, *>?) {
            sawRow = true
            BinaryFormat.addNonAscii(name, chars)
            if (latin != null) BinaryFormat.addNonAscii(latin, chars)
            val before = builder.size
            builder.add(name, kind, lon, lat, rank, latin)
            val entry = if (builder.size > before) before else -1
            if (kind == ADDRESS) addresses++
            if (kind == ADDRESS && details == null && tagPositions.binarySearch(index) < 0) return
            val r = rowIndex.size
            if (r == rowLon.size) {
                rowLon = rowLon.copyOf(r * 2)
                rowLat = rowLat.copyOf(r * 2)
            }
            val text = name.toString()
            rowIndex.add(index)
            rowEntry.add(entry)
            rowNames.add(text)
            rowKinds.add(kind)
            rowLon[r] = lon
            rowLat[r] = lat
            rowRank.add(rank)
            rowDetails.add(details)
        }

        fun chars(): IntArray {
            val out = IntArray(chars.cardinality())
            var i = 0
            var cp = chars.nextSetBit(0)
            while (cp >= 0) {
                out[i++] = cp
                cp = chars.nextSetBit(cp + 1)
            }
            return out
        }

        fun side(): PackSide {
            val n = rowIndex.size
            return PackSide(
                version, addresses > 0, tags, loc, rowIndex.toArray(), rowEntry.toArray(), rowNames, rowKinds,
                rowLon.copyOf(n), rowLat.copyOf(n), rowRank.toArray(), rowDetails,
            )
        }

        companion object {
            const val ADDRESS = "address"
        }
    }
}
