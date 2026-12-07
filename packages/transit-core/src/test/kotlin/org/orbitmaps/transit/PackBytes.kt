package org.orbitmaps.transit

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Inflater

/** Takes the fixture pack apart and puts (altered) sections back into an ORTP container. */
object PackBytes {
    val fixture: ByteArray by lazy { Fixture::class.java.getResourceAsStream("/fixture-transit.bin")!!.use { it.readBytes() } }

    /** Tag -> raw section bytes, in directory order. */
    fun sections(bytes: ByteArray = fixture): LinkedHashMap<String, ByteArray> {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val out = LinkedHashMap<String, ByteArray>()
        for (i in 0 until bb.getInt(8)) {
            val e = 12 + i * 24
            val off = bb.getInt(e + 4)
            val stored = bytes.copyOfRange(off, off + bb.getInt(e + 8))
            val raw = bb.getInt(e + 12)
            out[String(bytes, e, 4, Charsets.US_ASCII)] = if (bytes[e + 20].toInt() == 0) {
                stored
            } else {
                Inflater().run {
                    setInput(stored)
                    ByteArray(raw).also { inflate(it); end() }
                }
            }
        }
        return out
    }

    /** An uncompressed container of [sections]; sections in [badCrc] get a wrong CRC. */
    fun container(sections: Map<String, ByteArray>, major: Int = 1, badCrc: Set<String> = emptySet()): ByteArray {
        val head = 12 + sections.size * 24
        val out = ByteBuffer.allocate(head + sections.values.sumOf { it.size }).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x5054524F).putShort(major.toShort()).putShort(1).putInt(sections.size)
        var off = head
        for ((tag, data) in sections) {
            val crc = CRC32().apply { update(data) }.value.toInt()
            out.put(tag.toByteArray(Charsets.US_ASCII)).putInt(off).putInt(data.size).putInt(data.size)
                .putInt(if (tag in badCrc) crc xor 1 else crc).put(ByteArray(4))
            off += data.size
        }
        for (data in sections.values) out.put(data)
        return out.array()
    }

    fun readMeta(raw: ByteArray): LinkedHashMap<String, String> {
        var pos = 0
        fun u(): Int {
            var shift = 0
            var v = 0
            while (true) {
                val b = raw[pos++].toInt() and 0xFF
                v = v or ((b and 0x7F) shl shift)
                if (b < 0x80) return v
                shift += 7
            }
        }
        fun s(): String {
            val n = u()
            return String(raw, pos, n, Charsets.UTF_8).also { pos += n }
        }
        val out = LinkedHashMap<String, String>()
        repeat(u()) { out[s()] = s() }
        return out
    }

    fun meta(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        fun u(value: Int) {
            var v = value
            while (v >= 0x80) {
                out.write((v and 0x7F) or 0x80)
                v = v ushr 7
            }
            out.write(v)
        }
        fun s(text: String) {
            val b = text.toByteArray(Charsets.UTF_8)
            u(b.size)
            out.write(b)
        }
        u(entries.size)
        for ((k, v) in entries) {
            s(k)
            s(v)
        }
        return out.toByteArray()
    }

    /** The fixture with its META changed by [edit]. */
    fun withMeta(edit: MutableMap<String, String>.() -> Unit): ByteArray {
        val s = sections()
        s["META"] = meta(readMeta(s.getValue("META")).apply(edit))
        return container(s)
    }
}
