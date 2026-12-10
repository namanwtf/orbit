package org.orbitmaps.search

import java.nio.ByteBuffer

/**
 * A JSON value as [JsonReader.nextValue] gives it (Map, List, String, Double, Boolean, null) in a few
 * bytes, read back as the same value: how the binary index keeps a row's details object.
 *
 * Strings that recur across the details (keys, a chain's website, a call centre's number) are kept once
 * in a dictionary and referred to by number; whole numbers (locality indexes) are varints, not 8 bytes.
 */
internal object Values {
    private const val NULL = 0
    private const val FALSE = 1
    private const val TRUE = 2
    private const val NUMBER = 3
    private const val STRING = 4
    private const val LIST = 5
    private const val MAP = 6
    private const val INT = 7

    /** Whole numbers up to this are kept exactly by a long (and so as a varint). */
    private const val MAX_INT = 1L shl 53

    /**
     * The dictionary for [values]: the strings (keys and values) found in more than one place, most
     * frequent first (they get the shortest numbers), each with its number.
     */
    fun dictionary(values: List<Any?>): LinkedHashMap<String, Int> {
        val count = HashMap<String, Int>()
        fun walk(v: Any?) {
            when (v) {
                is String -> count.merge(v, 1, Int::plus)
                is List<*> -> v.forEach(::walk)
                is Map<*, *> -> for ((k, x) in v) {
                    count.merge(k as String, 1, Int::plus)
                    walk(x)
                }
            }
        }
        values.forEach(::walk)
        val out = LinkedHashMap<String, Int>()
        // the first seen first among equals: the same file gives the same dictionary
        val order = count.entries.filter { it.value > 1 }.withIndex().sortedWith(compareByDescending<IndexedValue<Map.Entry<String, Int>>> { it.value.value }.thenBy { it.index })
        for ((_, e) in order) out[e.key] = out.size
        return out
    }

    fun write(v: Any?, out: Bytes, dict: Map<String, Int>) {
        when (v) {
            null -> out.byte(NULL)
            false -> out.byte(FALSE)
            true -> out.byte(TRUE)
            is Double -> {
                val l = v.toLong()
                if (l.toDouble() == v && l in -MAX_INT..MAX_INT && !(v == 0.0 && 1.0 / v < 0)) {
                    out.byte(INT)
                    out.varlong((l shl 1) xor (l shr 63))
                } else {
                    out.byte(NUMBER)
                    out.long(java.lang.Double.doubleToRawLongBits(v))
                }
            }
            is String -> {
                out.byte(STRING)
                str(v, out, dict)
            }
            is List<*> -> {
                out.byte(LIST)
                out.varint(v.size)
                for (x in v) write(x, out, dict)
            }
            is Map<*, *> -> {
                out.byte(MAP)
                out.varint(v.size)
                for ((k, x) in v) {
                    str(k as String, out, dict)
                    write(x, out, dict)
                }
            }
            else -> throw IllegalArgumentException("not a JSON value: ${v::class.java.name}")
        }
    }

    /** varint(id << 1 | 1) for a string of the dictionary, else varint(length << 1) and its UTF-8 bytes. */
    private fun str(s: String, out: Bytes, dict: Map<String, Int>) {
        val id = dict[s]
        if (id != null) {
            out.varint((id shl 1) or 1)
            return
        }
        val b = s.toByteArray(Charsets.UTF_8)
        out.varint(b.size shl 1)
        out.bytes(b)
    }

    /** Reads the value at [at] (bounded by [end]); [dict] is the dictionary it was written with. */
    fun read(b: ByteBuffer, at: Int, end: Int, dict: ByteList): Any? = Reader(b, at, end, dict).value(0)

    private class Reader(val b: ByteBuffer, var p: Int, val end: Int, val dict: ByteList) {
        fun u8(): Int {
            if (p >= end) throw IndexFormatException("details past their section")
            return b.get(p++).toInt() and 0xFF
        }

        fun varlong(): Long {
            var v = 0L
            var shift = 0
            while (true) {
                val x = u8()
                v = v or ((x and 0x7F).toLong() shl shift)
                if (x and 0x80 == 0) return v
                shift += 7
                if (shift > 63) throw IndexFormatException("bad varint")
            }
        }

        fun varint(): Int {
            val v = varlong()
            if (v < 0 || v > Int.MAX_VALUE) throw IndexFormatException("bad varint")
            return v.toInt()
        }

        fun str(): String {
            val x = varint()
            if (x and 1 != 0) return dict.string(x ushr 1)
            val n = x ushr 1
            if (p.toLong() + n > end) throw IndexFormatException("details past their section")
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
                INT -> {
                    val z = varlong()
                    ((z ushr 1) xor -(z and 1)).toDouble()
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
