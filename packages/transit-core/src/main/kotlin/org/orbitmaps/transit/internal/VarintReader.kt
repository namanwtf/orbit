package org.orbitmaps.transit.internal

import org.orbitmaps.transit.PackFormatException

/** LEB128 varint stream over a byte array (see the pack format in README.md). */
internal class VarintReader(private val data: ByteArray, start: Int = 0, private val end: Int = data.size) {
    var pos: Int = start
        private set

    fun u(): Int {
        val v = uLong()
        if (v > Int.MAX_VALUE) throw PackFormatException("varint $v does not fit in 31 bits")
        return v.toInt()
    }

    fun uLong(): Long {
        var shift = 0
        var result = 0L
        while (true) {
            if (pos >= end) throw PackFormatException("truncated varint")
            val b = data[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b < 0x80) return result
            shift += 7
            if (shift > 63) throw PackFormatException("varint too long")
        }
    }

    fun z(): Int {
        val v = uLong()
        val decoded = (v ushr 1) xor -(v and 1)
        if (decoded > Int.MAX_VALUE || decoded < Int.MIN_VALUE) throw PackFormatException("zigzag value out of range")
        return decoded.toInt()
    }

    fun byte(): Int {
        if (pos >= end) throw PackFormatException("truncated section")
        return data[pos++].toInt() and 0xFF
    }

    /**
     * A count of items that each take at least [minBytesEach] bytes of what is left of the
     * section: a count the section cannot hold is refused before anything is sized from it.
     */
    fun count(minBytesEach: Int = 1): Int {
        val n = u()
        if (n.toLong() * minBytesEach > (end - pos).toLong()) throw PackFormatException("count $n does not fit in the section")
        return n
    }

    /** Skips [n] bytes and returns the offset where they start. */
    fun skip(n: Int): Int {
        // Written as a difference: `pos + n` overflows for a large n and would pass.
        if (n < 0 || n > end - pos) throw PackFormatException("truncated section")
        val at = pos
        pos += n
        return at
    }
}
