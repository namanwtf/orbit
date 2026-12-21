package org.orbitmaps.app.packs

import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.DigestOutputStream
import java.security.MessageDigest

/**
 * Applies a `.pmd` content delta (the format written by
 * infra/scripts/pmtiles_delta.py `diff`) to rebuild a region's new PMTiles map
 * from the old one the phone already holds — byte for byte, lossless.
 *
 * Pure JVM (no Android types): unit-tested on the JVM and used by [PackStore]'s
 * map-update fast path. The file layout, in order (see docs/pack-download-size.md §4
 * and the shared delta contract):
 *
 *  1. MAGIC = ASCII `OPMD` + 0x01 (5 bytes).
 *  2. old_sha: 32 raw bytes, the SHA-256 of the OLD map this delta applies to.
 *  3. new_sha: 32 raw bytes, the SHA-256 of the NEW map it rebuilds.
 *  4. four blobs, each a varint length then that many bytes: header, root, meta, leaves.
 *  5. a varint `n`: the number of ops.
 *  6. `n` ops, each a varint tag then its arguments:
 *       - COPY   (tag 0): varint off, varint len — take `len` bytes from OLD at absolute offset `off`.
 *       - LITERAL(tag 1): varint len, then `len` literal bytes carried in the delta.
 *
 * Rebuilt NEW = header ++ root ++ meta ++ leaves ++ (each op's bytes in order).
 * varint is unsigned LEB128 (little-endian 7-bit groups, high bit = "more").
 *
 * [apply] MUST and does:
 *  - verify SHA-256(OLD) == old_sha before writing anything (refuse otherwise);
 *  - stream everything in 64 KiB buffers (COPY seeks OLD via [RandomAccessFile];
 *    OLD and NEW are never loaded whole into memory);
 *  - never write more than [max] bytes (an expected cap, the map's declared size),
 *    so a malicious delta cannot fill the disk;
 *  - verify there are no trailing bytes after the last op;
 *  - verify SHA-256(rebuilt) == new_sha;
 *  - write to `<out>.part` and rename to [out] only after every check passes;
 *  - throw [PackIntegrityException] and leave NO output file on ANY problem
 *    (bad magic, base mismatch, truncation, unknown op, trailing bytes, COPY past
 *    the end of OLD, an over-cap or short rebuild, SHA mismatch).
 */
object PmTilesDelta {
    /** `OPMD` + version 0x01. */
    private val MAGIC = byteArrayOf(0x4F, 0x50, 0x4D, 0x44, 0x01)
    private const val COPY = 0L
    private const val LITERAL = 1L
    private const val BUFFER = 64 * 1024

    /**
     * Rebuild NEW at [out] from [old] and [delta]; return NEW's hex SHA-256. Writes
     * at most [max] bytes (the map's declared size). See the class doc for the
     * guarantees; throws [PackIntegrityException] (leaving no output) on any problem.
     */
    fun apply(old: File, delta: File, out: File, max: Long): String {
        val part = File(out.parentFile, out.name + ".part")
        part.delete()
        val digest = MessageDigest.getInstance("SHA-256")
        var ok = false
        try {
            // OLD must be exactly the base the delta was built from, before touching anything.
            val oldSha = sha256(old)
            RandomAccessFile(old, "r").use { oldRaf ->
                val oldLen = oldRaf.length()
                BufferedInputStream(delta.inputStream(), BUFFER).use { input ->
                    if (!readExact(input, MAGIC.size).contentEquals(MAGIC)) throw bad("not a PMTiles delta")
                    val baseSha = readExact(input, 32)
                    val newSha = readExact(input, 32)
                    if (!baseSha.toHex().equals(oldSha, ignoreCase = true)) throw bad("delta base does not match this map")
                    var written = 0L
                    FileOutputStream(part).use { fout ->
                        val out2: OutputStream = DigestOutputStream(fout, digest)
                        // The four leading sections travel verbatim: header, root, metadata, leaves.
                        repeat(4) { written = copyLiteral(input, out2, readVarint(input), written, max) }
                        val n = readVarint(input)
                        var i = 0L
                        while (i < n) {
                            when (val tag = readVarint(input)) {
                                COPY -> {
                                    val off = readVarint(input)
                                    val len = readVarint(input)
                                    written = copyFromOld(oldRaf, oldLen, off, len, out2, written, max)
                                }
                                LITERAL -> written = copyLiteral(input, out2, readVarint(input), written, max)
                                else -> throw bad("unknown delta op $tag")
                            }
                            i++
                        }
                        out2.flush()
                    }
                    // Nothing may follow the last op.
                    if (input.read() != -1) throw bad("trailing bytes after delta")
                    val sha = digest.digest().toHex()
                    if (!sha.equals(newSha.toHex(), ignoreCase = true)) throw bad("rebuilt map does not match the expected SHA-256")
                    if (out.exists() && !out.delete()) throw bad("could not replace $out")
                    if (!part.renameTo(out)) throw bad("could not move the rebuilt map into place")
                    ok = true
                    return sha
                }
            }
        } finally {
            if (!ok) part.delete()
        }
    }

    /** Copy [len] bytes from [input] to [out] in 64 KiB buffers; grow and cap the running [written] total. */
    private fun copyLiteral(input: InputStream, out: OutputStream, len: Long, written: Long, max: Long): Long {
        if (len < 0) throw bad("negative length")
        if (len > max - written) throw bad("delta output exceeds $max B")
        val buf = ByteArray(BUFFER)
        var remaining = len
        while (remaining > 0) {
            val got = input.read(buf, 0, minOf(remaining, BUFFER.toLong()).toInt())
            if (got < 0) throw bad("truncated delta")
            out.write(buf, 0, got)
            remaining -= got
        }
        return written + len
    }

    /** Copy [len] bytes from [old] at absolute [off] to [out] in 64 KiB buffers; grow and cap [written]. */
    private fun copyFromOld(old: RandomAccessFile, oldLen: Long, off: Long, len: Long, out: OutputStream, written: Long, max: Long): Long {
        if (off < 0 || len < 0) throw bad("negative COPY")
        if (off > oldLen || len > oldLen - off) throw bad("COPY runs past the old map")
        if (len > max - written) throw bad("delta output exceeds $max B")
        old.seek(off)
        val buf = ByteArray(BUFFER)
        var remaining = len
        while (remaining > 0) {
            val got = old.read(buf, 0, minOf(remaining, BUFFER.toLong()).toInt())
            if (got < 0) throw bad("COPY runs past the old map")
            out.write(buf, 0, got)
            remaining -= got
        }
        return written + len
    }

    /** Unsigned LEB128; a read past the end is a clean [PackIntegrityException], never an unexpected crash. */
    private fun readVarint(input: InputStream): Long {
        var result = 0L
        var shift = 0
        while (true) {
            if (shift >= 64) throw bad("delta varint too long")
            val b = input.read()
            if (b < 0) throw bad("truncated delta")
            result = result or ((b.toLong() and 0x7F) shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
    }

    /** Exactly [n] bytes from [input], or a clean [PackIntegrityException] when the delta ends early. */
    private fun readExact(input: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val got = input.read(buf, off, n - off)
            if (got < 0) throw bad("truncated delta")
            off += got
        }
        return buf
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(BUFFER)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().toHex()
    }

    private fun bad(message: String) = PackIntegrityException(message)

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
