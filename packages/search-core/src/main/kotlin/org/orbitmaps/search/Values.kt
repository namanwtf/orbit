package org.orbitmaps.search

import java.nio.ByteBuffer

/**
 * A JSON value as [JsonReader.nextValue] gives it (Map, List, String, Double, Boolean, null) in a few
 * bytes, read back as the same value: how the binary index keeps a row's details object.
 */
internal object Values {
    private const val NULL = 0
    private const val FALSE = 1
    private const val TRUE = 2
    private const val NUMBER = 3
    private const val STRING = 4
    private const val LIST = 5
    private const val MAP = 6

    fun write(v: Any?, out: Bytes) {
        when (v) {
            null -> out.byte(NULL)
            false -> out.byte(FALSE)
            true -> out.byte(TRUE)
            is Double -> {
                out.byte(NUMBER)
                out.long(java.lang.Double.doubleToRawLongBits(v))
            }
            is String -> {
                out.byte(STRING)
                str(v, out)
            }
            is List<*> -> {
                out.byte(LIST)
                out.varint(v.size)
                for (x in v) write(x, out)
            }
            is Map<*, *> -> {
                out.byte(MAP)
                out.varint(v.size)
                for ((k, x) in v) {
                    str(k as String, out)
                    write(x, out)
                }
            }
            else -> throw IllegalArgumentException("not a JSON value: ${v::class.java.name}")
        }
    }

    private fun str(s: String, out: Bytes) {
        val b = s.toByteArray(Charsets.UTF_8)
        out.varint(b.size)
        out.bytes(b)
    }

    /** Reads the value at [at] (bounded by [end]). */
    fun read(b: ByteBuffer, at: Int, end: Int): Any? = Reader(b, at, end).value(0)

    private class Reader(val b: ByteBuffer, var p: Int, val end: Int) {
        fun u8(): Int {
            if (p >= end) throw IndexFormatException("details past their section")
            return b.get(p++).toInt() and 0xFF
        }

        fun varint(): Int {
            var v = 0
            var shift = 0
            while (true) {
                val x = u8()
                v = v or ((x and 0x7F) shl shift)
                if (x and 0x80 == 0) return v
                shift += 7
                if (shift > 28) throw IndexFormatException("bad varint")
            }
        }

        fun str(): String {
            val n = varint()
            if (n < 0 || p.toLong() + n > end) throw IndexFormatException("details past their section")
            val s = Read.utf8(b, p, n)
            p += n
            return s
        }

        fun value(depth: Int): Any? {
            if (depth > 32) throw IndexFormatException("details nested too deep")
            return when (u8()) {
                NULL -> null
                FALSE -> false
                TRUE -> true
                NUMBER -> {
                    if (p + 8 > end) throw IndexFormatException("details past their section")
                    val d = java.lang.Double.longBitsToDouble(b.getLong(p))
                    p += 8
                    d
                }
                STRING -> str()
                LIST -> {
                    val n = varint()
                    val l = ArrayList<Any?>(minOf(n, 64))
                    repeat(n) { l.add(value(depth + 1)) }
                    l
                }
                MAP -> {
                    val n = varint()
                    val m = LinkedHashMap<String, Any?>()
                    repeat(n) {
                        val k = str()
                        m[k] = value(depth + 1)
                    }
                    m
                }
                else -> throw IndexFormatException("bad details value")
            }
        }
    }
}
