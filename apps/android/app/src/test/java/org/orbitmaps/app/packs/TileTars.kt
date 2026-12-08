package org.orbitmaps.app.packs

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream

/** Tar files laid out like Valhalla's tile extracts (written by Python's tarfile: pax headers, ustar entries). */
object TileTars {
    /** A tar of [entries] (path → bytes), each after a pax header when [pax], ending with two zero blocks. */
    fun tar(entries: List<Pair<String, ByteArray>>, pax: Boolean = true, end: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        for ((name, data) in entries) {
            if (pax) {
                val record = paxRecord("mtime", "1764947760.5") + paxRecord("uid", "1001")
                out.write(header("./PaxHeaders/x", record.size.toLong(), 'x'))
                out.write(record)
                pad(out, record.size.toLong())
            }
            out.write(header(name, data.size.toLong(), '0'))
            out.write(data)
            pad(out, data.size.toLong())
        }
        if (end) out.write(ByteArray(1024))
        return out.toByteArray()
    }

    /** Tiles of all three levels and the index Valhalla puts first, with [size] bytes of content each. */
    fun valhallaLike(size: Int = 3_000, seed: Int = 7): List<Pair<String, ByteArray>> {
        val r = kotlin.random.Random(seed)
        fun content(n: Int) = ByteArray(n) { i -> if (i % 32 < 24) (i % 32).toByte() else r.nextInt(8).toByte() }
        return listOf(
            "index.bin" to ByteArray(96) { it.toByte() },
            "0/003/196.gph" to content(size),
            "1/051/304.gph" to content(size * 2),
            "2/000/820/099.gph" to content(size * 5),
            "2/000/820/100.gph" to content(size),
        )
    }

    fun paxRecord(key: String, value: String): ByteArray {
        val body = " $key=$value\n"
        var len = body.length + 1
        while ((len.toString() + body).length != len) len = (len.toString() + body).length
        return (len.toString() + body).toByteArray()
    }

    fun header(name: String, size: Long, type: Char): ByteArray {
        val h = ByteArray(512)
        fun put(at: Int, s: String) = s.toByteArray().copyInto(h, at)
        put(0, name)
        put(100, "0000644\u0000")
        put(108, "0001751\u0000")
        put(116, "0001751\u0000")
        put(124, "%011o".format(size) + "\u0000")
        put(136, "15117130660\u0000")
        h[156] = type.code.toByte()
        put(257, "ustar\u0000")
        put(263, "00")
        for (i in 148 until 156) h[i] = ' '.code.toByte()
        val sum = h.sumOf { it.toInt() and 0xff }
        put(148, "%06o".format(sum) + "\u0000 ")
        return h
    }

    private fun pad(out: ByteArrayOutputStream, size: Long) {
        val p = ((512 - size % 512) % 512).toInt()
        out.write(ByteArray(p))
    }

    fun gunzip(b: ByteArray): ByteArray = GZIPInputStream(b.inputStream()).use { it.readBytes() }
}
