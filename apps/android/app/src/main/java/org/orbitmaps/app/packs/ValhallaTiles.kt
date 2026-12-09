package org.orbitmaps.app.packs

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.GZIPOutputStream

/**
 * Splits a Valhalla tile tar, as its bytes stream in, into a folder of tiles each
 * compressed with gzip on its own ("2/000/820/099.gph" becomes
 * "<dir>/2/000/820/099.gph.gz"): the layout Valhalla's `tile_dir` reads, inflating a
 * tile the first time a route needs it. The tile bytes are the tar's, unchanged, so
 * routes are the same; the folder takes about a third of the tar.
 *
 * Write the tar to it like to any stream (the pack store tees the inflated download
 * into it while it checks the tar's SHA-256), then [finish]. It never throws on bad
 * input: anything it does not understand (not a tar, a tile name that is not one,
 * a tile twice, no tile at all) makes [finish] report [Result.ok] false, and the store
 * keeps the tar itself instead. Entries that are not tiles (Valhalla's `index.bin`,
 * which only serves the tar) are left out.
 *
 * Reads ustar and pax headers (Python's tarfile, which valhalla_build_extract uses,
 * writes pax), and GNU long names. Plain JVM code, unit-tested.
 */
class ValhallaTiles(private val dir: File, private val level: Int = LEVEL) : OutputStream() {
    data class Result(val ok: Boolean, val tiles: Int, val tileBytes: Long, val largestTile: Long, val problem: String? = null)

    private enum class State { HEADER, DATA, PADDING, END, FAILED }

    private var state = State.HEADER
    private val header = ByteArray(BLOCK)
    private var headerFill = 0
    private var remaining = 0L
    private var padding = 0
    private var problem: String? = null

    /** Where the current entry's data goes: a tile file, a header buffer, or nowhere (skipped). */
    private var tile: OutputStream? = null
    private var collect: java.io.ByteArrayOutputStream? = null
    private var collectKind = 0.toByte()
    private var paxPath: String? = null
    private var longName: String? = null

    private val names = HashSet<String>()
    private var tiles = 0
    private var tileBytes = 0L
    private var largest = 0L

    override fun write(b: Int) {
        write(byteArrayOf(b.toByte()), 0, 1)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        try {
            split(b, off, len)
        } catch (e: RuntimeException) {
            // The contract is "never throws on bad input": an exception here would escape the download
            // before its checksum, and every retry would stop at the same byte.
            fail("not a tar this split understands (${e.javaClass.simpleName})")
        }
    }

    private fun split(b: ByteArray, off: Int, len: Int) {
        var i = off
        val end = off + len
        while (i < end) {
            when (state) {
                State.END, State.FAILED -> return
                State.HEADER -> {
                    val n = minOf(BLOCK - headerFill, end - i)
                    System.arraycopy(b, i, header, headerFill, n)
                    headerFill += n
                    i += n
                    if (headerFill == BLOCK) {
                        headerFill = 0
                        onHeader()
                    }
                }
                State.DATA -> {
                    val n = minOf(remaining, (end - i).toLong()).toInt()
                    try {
                        tile?.write(b, i, n)
                    } catch (e: Exception) {
                        fail("could not write a tile (${e.message})")
                        return
                    }
                    collect?.let { c -> if (c.size() + n <= MAX_HEADER_DATA) c.write(b, i, n) else fail("header entry too large") }
                    remaining -= n
                    i += n
                    if (remaining == 0L) endOfData()
                }
                State.PADDING -> {
                    val n = minOf(padding, end - i)
                    padding -= n
                    i += n
                    if (padding == 0) state = State.HEADER
                }
            }
        }
    }

    /** Ends the split: closes the last tile and says whether the folder holds the whole tar's tiles. */
    fun finish(): Result {
        closeTile()
        val incomplete = when (state) {
            State.END -> null
            State.HEADER -> if (headerFill == 0) null else "the tar ends inside a header"
            State.FAILED -> problem
            State.DATA, State.PADDING -> "the tar ends inside an entry"
        }
        val why = incomplete ?: if (tiles == 0) "no tiles in the tar" else null
        return Result(why == null, tiles, tileBytes, largest, why)
    }

    override fun close() {
        closeTile()
    }

    private fun onHeader() {
        if (header.all { it == 0.toByte() }) {
            state = State.END
            return
        }
        if (!checksumOk()) return fail("not a tar (bad header checksum)")
        val size = octal(124, 12) ?: return fail("not a tar (bad size)")
        val type = header[156]
        val name = (paxPath ?: longName ?: ustarName()).removePrefix("./")
        when (type) {
            PAX, PAX_GLOBAL, GNU_LONG_NAME -> {
                // Header data: read it, then apply it to the next entry (a global header is ignored).
                collect = java.io.ByteArrayOutputStream()
                collectKind = type
            }
            REGULAR, REGULAR_OLD -> {
                paxPath = null
                longName = null
                if (TILE.matches(name)) {
                    if (!names.add(name)) return fail("$name is in the tar twice")
                    try {
                        val out = File(dir, "$name.gz")
                        out.parentFile?.mkdirs()
                        tile = LevelGzip(BufferedOutputStream(FileOutputStream(out), BUFFER), level)
                    } catch (e: Exception) {
                        return fail("could not write $name (${e.message})")
                    }
                    tiles++
                    tileBytes += size
                    largest = maxOf(largest, size)
                }
            }
            else -> {
                // Folders, links and anything else: no tile, nothing to keep.
                paxPath = null
                longName = null
            }
        }
        remaining = size
        padding = ((BLOCK - size % BLOCK) % BLOCK).toInt()
        if (remaining == 0L) endOfData() else state = State.DATA
    }

    private fun endOfData() {
        closeTile()
        collect?.let { c ->
            val text = c.toByteArray()
            when (collectKind) {
                PAX -> paxPath = (paxRecords(text) ?: return fail("not a tar (bad pax header)"))["path"]
                GNU_LONG_NAME -> longName = text.decodeToString().trimEnd('\u0000')
            }
        }
        collect = null
        if (state == State.FAILED) return
        state = if (padding > 0) State.PADDING else State.HEADER
    }

    private fun closeTile() {
        val t = tile ?: return
        tile = null
        try {
            t.close()
        } catch (e: Exception) {
            fail("could not write a tile (${e.message})")
        }
    }

    private fun fail(why: String) {
        if (problem == null) problem = why
        state = State.FAILED
        val t = tile
        tile = null
        runCatching { t?.close() }
        collect = null
    }

    private fun checksumOk(): Boolean {
        val stored = octal(148, 8) ?: return false
        var sum = 0L
        for (i in 0 until BLOCK) sum += if (i in 148 until 156) 0x20 else (header[i].toInt() and 0xff)
        return sum == stored
    }

    /** A NUL- or space-terminated octal field; null when it is not one. */
    private fun octal(at: Int, len: Int): Long? {
        var v = 0L
        var digits = 0
        for (i in at until at + len) {
            val c = header[i].toInt()
            if (c == 0 || c == ' '.code) {
                if (digits > 0) break else continue
            }
            if (c < '0'.code || c > '7'.code) return null
            v = v * 8 + (c - '0'.code)
            digits++
            if (v > MAX_ENTRY) return null
        }
        return v
    }

    private fun field(at: Int, len: Int): String {
        var end = at
        while (end < at + len && header[end] != 0.toByte()) end++
        return String(header, at, end - at, Charsets.UTF_8)
    }

    private fun ustarName(): String {
        val name = field(0, 100)
        val ustar = field(257, 5) == "ustar"
        val prefix = if (ustar) field(345, 155) else ""
        return if (prefix.isEmpty()) name else "$prefix/$name"
    }

    companion object {
        /**
         * Deflate level of the tiles. Level 4 stores Amsterdam's tiles in 16.1 MB and Delhi
         * NCR's in 46.2 MB (level 6: 15.5 and 44.6) in less than half the time of level 6,
         * which matters on a phone compressing while the download runs.
         */
        const val LEVEL = 4

        private const val BLOCK = 512
        private const val BUFFER = 64 * 1024
        private const val MAX_HEADER_DATA = 64 * 1024
        private const val MAX_ENTRY = 1L shl 40
        private const val REGULAR = '0'.code.toByte()
        private const val REGULAR_OLD = 0.toByte()
        private const val PAX = 'x'.code.toByte()
        private const val PAX_GLOBAL = 'g'.code.toByte()
        private const val GNU_LONG_NAME = 'L'.code.toByte()

        /** A Valhalla tile path: the level, then groups of three digits ("2/000/820/099.gph"). */
        val TILE = Regex("[0-3](/[0-9]{3}){1,4}\\.gph")

        /**
         * Pax extended header records ("<length> <key>=<value>\n"); null when they are not well
         * formed (a length that is not a number, or that ends before its own record or past the
         * data). Never throws.
         */
        internal fun paxRecords(data: ByteArray): Map<String, String>? {
            val out = HashMap<String, String>()
            var i = 0
            while (i < data.size) {
                var j = i
                while (j < data.size && data[j] != ' '.code.toByte()) j++
                if (j >= data.size || j - i > 9) return null
                val len = String(data, i, j - i, Charsets.US_ASCII).toIntOrNull() ?: return null
                // The record holds its length, the space and at least one byte after it.
                if (len <= j - i + 1 || len > data.size - i) return null
                val record = String(data, j + 1, i + len - j - 1, Charsets.UTF_8).removeSuffix("\n")
                val eq = record.indexOf('=')
                if (eq > 0) out[record.substring(0, eq)] = record.substring(eq + 1)
                i += len
            }
            return out
        }

        /** The uncompressed size of the largest tile in a tile folder (gzip trailers; for the router's cache). Disk I/O. */
        fun largestTile(dir: File): Long =
            dir.walkTopDown().filter { it.isFile && it.name.endsWith(".gph.gz") }.maxOfOrNull { PackFiles.contentLength(it) } ?: 0L
    }

    private class LevelGzip(out: OutputStream, level: Int) : GZIPOutputStream(out, BUFFER) {
        init {
            def.setLevel(level)
        }
    }
}
