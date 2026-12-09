package org.orbitmaps.app.ui.about

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** One GTFS feed inside a region's timetable file, as its builder recorded it. */
data class FeedCredit(
    /** What the feed asks to be credited as (falls back to the publisher, then the feed id). */
    val attribution: String,
    val publisher: String,
    /** SPDX id from the feed list (e.g. CC0-1.0, CC-BY-4.0); empty when the feed list states none. */
    val license: String,
    val url: String,
) {
    /** The feed's licence asks for a note that the pack changed it (see [AdaptedNotice]). */
    val adapted: Boolean get() = AdaptedNotice.appliesTo(license)
}

/** The credits of one installed region's timetables. */
data class TransitCredits(val regionName: String, val validFrom: String, val validUntil: String, val feeds: List<FeedCredit>)

/**
 * Reads only the META section of an Orbit transit pack ("ORTP" v1, written by
 * infra/packs/transit and documented in packages/transit-core/README.md): the
 * header, the section directory and one small section, not the timetables,
 * so the About page can credit each feed without loading the whole file.
 */
object TransitMeta {
    private const val MAGIC = 0x5054524F // "ORTP" little-endian
    private const val MAX_META_BYTES = 1 shl 20

    /** The key/value metadata of [file]. Throws IOException when it is not a readable ORTP v1 file. */
    fun read(file: File): Map<String, String> = RandomAccessFile(file, "r").use { f ->
        val head = ByteArray(12)
        f.readFully(head)
        val hb = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        if (hb.getInt(0) != MAGIC) throw IOException("not an Orbit transit pack")
        if (hb.getShort(4).toInt() and 0xFFFF != 1) throw IOException("unsupported transit pack version")
        val count = hb.getInt(8)
        if (count < 0 || count > 256) throw IOException("bad section count $count")
        val dir = ByteArray(count * 24)
        f.readFully(dir)
        val db = ByteBuffer.wrap(dir).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) {
            val at = i * 24
            val tag = String(dir, at, 4, Charsets.US_ASCII)
            if (tag != "META") continue
            val offset = db.getInt(at + 4).toLong() and 0xFFFFFFFFL
            val stored = db.getInt(at + 8).toLong() and 0xFFFFFFFFL
            val raw = db.getInt(at + 12).toLong() and 0xFFFFFFFFL
            val codec = dir[at + 20].toInt()
            if (stored > MAX_META_BYTES || raw > MAX_META_BYTES || offset + stored > f.length()) {
                throw IOException("bad META section")
            }
            val bytes = ByteArray(stored.toInt())
            f.seek(offset)
            f.readFully(bytes)
            val payload = when (codec) {
                0 -> bytes
                1 -> inflate(bytes, raw.toInt())
                else -> throw IOException("unknown codec $codec")
            }
            return decode(payload)
        }
        throw IOException("no META section")
    }

    /** The feeds listed in [meta] (keys feed.<i>.publisher/license/attribution/url/id). */
    fun feeds(meta: Map<String, String>): List<FeedCredit> {
        val n = meta["feeds"]?.toIntOrNull() ?: 0
        return (0 until n.coerceAtMost(1000)).map { i ->
            val publisher = meta["feed.$i.publisher"].orEmpty()
            val id = meta["feed.$i.id"].orEmpty()
            FeedCredit(
                attribution = meta["feed.$i.attribution"].orEmpty().ifBlank { publisher }.ifBlank { id },
                publisher = publisher,
                license = meta["feed.$i.license"].orEmpty(),
                url = meta["feed.$i.url"].orEmpty(),
            )
        }.distinct()
    }

    fun credits(regionName: String, meta: Map<String, String>): TransitCredits =
        TransitCredits(
            regionName = meta["name"].orEmpty().ifBlank { regionName },
            validFrom = meta["start_date"].orEmpty(),
            validUntil = meta["end_date"].orEmpty(),
            feeds = feeds(meta),
        )

    private fun inflate(data: ByteArray, raw: Int): ByteArray {
        val inf = Inflater()
        try {
            inf.setInput(data)
            val out = ByteArrayOutputStream(raw)
            val buf = ByteArray(8192)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) throw IOException("truncated META section")
                out.write(buf, 0, n)
                if (out.size() > MAX_META_BYTES) throw IOException("META section too large")
            }
            return out.toByteArray()
        } catch (e: DataFormatException) {
            throw IOException("corrupt META section", e)
        } finally {
            inf.end()
        }
    }

    private fun decode(b: ByteArray): Map<String, String> {
        var pos = 0
        fun u(): Int {
            var shift = 0
            var v = 0L
            while (true) {
                if (pos >= b.size) throw IOException("truncated META section")
                val x = b[pos++].toInt() and 0xFF
                v = v or ((x and 0x7F).toLong() shl shift)
                if (x and 0x80 == 0) break
                shift += 7
                if (shift > 35) throw IOException("bad varint")
            }
            if (v > Int.MAX_VALUE) throw IOException("bad length")
            return v.toInt()
        }
        fun str(): String {
            val len = u()
            if (len > b.size - pos) throw IOException("truncated META section")
            val s = String(b, pos, len, Charsets.UTF_8)
            pos += len
            return s
        }
        val n = u()
        val out = LinkedHashMap<String, String>()
        repeat(n) {
            val k = str()
            out[k] = str()
        }
        return out
    }
}
