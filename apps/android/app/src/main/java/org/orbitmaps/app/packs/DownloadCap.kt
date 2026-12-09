package org.orbitmaps.app.packs

import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/**
 * Byte limits on what a pack server sends, so a wrong or hostile server (or a
 * custom one the user typed in) cannot fill the disk or the memory: a region
 * file never takes more than the size its manifest entry gives, and packs.json
 * is read only up to [MAX_MANIFEST_BYTES].
 */
object DownloadCap {
    /** packs.json lists every region of the catalog (a few hundred kB); anything far larger is not one. */
    const val MAX_MANIFEST_BYTES = 16 * 1024 * 1024

    /** packs.json as text, failing once it passes [max] bytes (never holding more than that in memory). */
    fun readManifest(input: InputStream, max: Int = MAX_MANIFEST_BYTES): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), max.toLong() - out.size() + 1).toInt())
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw PackIntegrityException("packs.json is larger than ${max / (1024 * 1024)} MB")
        }
        return out.toString(Charsets.UTF_8.name())
    }

    /**
     * Fails before reading when the server announces a body larger than [expected] bytes
     * ([declared] is its Content-Length, -1 when not given).
     */
    fun checkDeclared(name: String, declared: Long, expected: Long) {
        if (declared > expected) throw PackIntegrityException("$name: the server sends $declared B, the manifest says $expected B")
    }
}

/**
 * Reads at most [limit] bytes of [input] and fails with a [PackIntegrityException] as soon as
 * the server sends more: each read asks for no more than what is still allowed plus one byte
 * (to notice the extra data), so nothing past the limit is ever handed on.
 */
class CappedInputStream(input: InputStream, private val limit: Long, private val name: String) : FilterInputStream(input) {
    private var total = 0L

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) count(1)
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        val want = minOf(len.toLong(), (limit - total + 1).coerceAtLeast(1L)).toInt()
        val n = super.read(b, off, want)
        if (n > 0) count(n)
        return n
    }

    private fun count(n: Int) {
        total += n
        if (total > limit) throw PackIntegrityException("$name: more than the expected $limit B")
    }

    override fun skip(n: Long): Long = throw IOException("skip is not supported")

    override fun markSupported(): Boolean = false
}
