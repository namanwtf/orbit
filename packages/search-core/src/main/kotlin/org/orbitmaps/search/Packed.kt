package org.orbitmaps.search

import java.nio.ByteBuffer

/**
 * Ints bit-packed in blocks of 64 with a frame of reference (FORMAT.md, "packed ints"): each block
 * stores its least value and every value as the difference from it, in as many bits as the block's
 * largest difference needs. Neighbouring values are alike (coordinates of one street, offsets that
 * grow), so a block needs a few bits per value, and any value is read in place with one 8-byte read,
 * without decoding the block.
 */
internal object Packed {
    const val BLOCK = 64
    const val SHIFT = 6

    /**
     * Writes the first [n] of [values]: u32 count, u32 blocks, per block 8 bytes (i32 least value, u32 data
     * offset << 6 | width), the blocks' bits, 8 zero bytes.
     */
    fun write(values: IntArray, n: Int = values.size, out: Bytes) {
        val blocks = (n + BLOCK - 1) ushr SHIFT
        out.int(n)
        out.int(blocks)
        val dir = out.size
        for (b in 0 until blocks) out.long(0)
        val dataStart = out.size
        for (b in 0 until blocks) {
            val from = b shl SHIFT
            val to = minOf(n, from + BLOCK)
            var lo = Int.MAX_VALUE
            var hi = Int.MIN_VALUE
            for (i in from until to) {
                lo = minOf(lo, values[i])
                hi = maxOf(hi, values[i])
            }
            val range = hi.toLong() - lo
            val width = if (range == 0L) 0 else 64 - java.lang.Long.numberOfLeadingZeros(range)
            val offset = out.size - dataStart
            check(offset.toLong() shl 6 < (1L shl 32)) { "packed ints too large" }
            out.setInt(dir + 8 * b, lo)
            out.setInt(dir + 8 * b + 4, (offset shl 6) or width)
            if (width == 0) continue
            // 64 values of `width` (≤ 32) bits, low bits first: 8 * width bytes
            var acc = 0L
            var accBits = 0
            for (i in 0 until BLOCK) {
                val v = if (from + i < to) (values[from + i].toLong() - lo) else 0L
                acc = acc or (v shl accBits) // accBits < 8, so the value fits
                accBits += width
                while (accBits >= 8) {
                    out.byte(acc.toInt())
                    acc = acc ushr 8
                    accBits -= 8
                }
            }
            check(accBits == 0)
        }
        out.long(0) // read 8 bytes at a time
    }
}

/**
 * Pairs of ints (an entry's longitude and latitude) packed as [Packed] does, side by side: a block
 * stores both least values and widths, and each pair as its two differences next to each other, so
 * one read of the block's header and (mostly) one 8-byte read give both. Coordinates are read
 * together for every entry a query scores near a point.
 */
internal object PackedPairs {
    /**
     * u32 count, u32 blocks, per block 16 bytes (i32 least first, i32 least second, u32 data offset, u8 width
     * of the first, u8 width of the second, 2 zero bytes), the blocks' bits, 8 zero bytes.
     */
    fun write(a: IntArray, b: IntArray, out: Bytes) {
        require(a.size == b.size)
        val n = a.size
        val blocks = (n + Packed.BLOCK - 1) ushr Packed.SHIFT
        out.int(n)
        out.int(blocks)
        val dir = out.size
        for (i in 0 until blocks) {
            out.long(0)
            out.long(0)
        }
        val dataStart = out.size
        fun width(v: IntArray, from: Int, to: Int): Pair<Int, Int> {
            var lo = Int.MAX_VALUE
            var hi = Int.MIN_VALUE
            for (i in from until to) {
                lo = minOf(lo, v[i])
                hi = maxOf(hi, v[i])
            }
            val range = hi.toLong() - lo
            return lo to if (range == 0L) 0 else 64 - java.lang.Long.numberOfLeadingZeros(range)
        }
        for (blk in 0 until blocks) {
            val from = blk shl Packed.SHIFT
            val to = minOf(n, from + Packed.BLOCK)
            val (loA, wA) = width(a, from, to)
            val (loB, wB) = width(b, from, to)
            out.setInt(dir + 16 * blk, loA)
            out.setInt(dir + 16 * blk + 4, loB)
            out.setInt(dir + 16 * blk + 8, out.size - dataStart)
            out.setInt(dir + 16 * blk + 12, wA or (wB shl 8))
            var acc = 0L
            var accBits = 0
            fun put(v: Long, w: Int) {
                if (w == 0) return
                acc = acc or (v shl accBits) // accBits < 8, so the value fits
                accBits += w
                while (accBits >= 8) {
                    out.byte(acc.toInt())
                    acc = acc ushr 8
                    accBits -= 8
                }
            }
            for (i in 0 until Packed.BLOCK) {
                val inside = from + i < to
                put(if (inside) a[from + i].toLong() - loA else 0L, wA)
                put(if (inside) b[from + i].toLong() - loB else 0L, wB)
            }
            check(accBits == 0) // 64 pairs: a whole number of bytes
        }
        out.long(0)
    }
}

/** Reads what [PackedPairs.write] wrote, at [s]: [get] decodes pair i into [first] and [second]. */
internal class PackedPairsReader(private val b: ByteBuffer, s: Section) {
    val size: Int = s.int(b, 0)
    private val blocks: Int = s.int(b, 4)
    private val dir: Int = s.at + 8
    private val data: Int

    @JvmField var first = 0

    @JvmField var second = 0

    init {
        if (size < 0 || blocks != (size + Packed.BLOCK - 1) ushr Packed.SHIFT || 8L + 16L * blocks + 8 > s.length) throw IndexFormatException("bad packed pairs")
        data = dir + 16 * blocks
        val dataLen = s.length - 16L * blocks - 16
        for (i in 0 until blocks) {
            val off = b.getInt(dir + 16 * i + 8).toLong() and 0xFFFFFFFFL
            val w = b.getInt(dir + 16 * i + 12)
            val wa = w and 0xFF
            val wb = (w ushr 8) and 0xFF
            if (wa > 32 || wb > 32 || w ushr 16 != 0 || off + 8L * (wa + wb) > dataLen) throw IndexFormatException("bad packed pairs")
        }
    }

    fun get(i: Int) {
        if (i.toUInt() >= size.toUInt()) throw IndexOutOfBoundsException("value $i of $size")
        val at = dir + ((i ushr Packed.SHIFT) shl 4)
        val w = b.getInt(at + 12)
        val wa = w and 0xFF
        val wb = (w ushr 8) and 0xFF
        val pair = wa + wb
        val bit = (i and (Packed.BLOCK - 1)) * pair
        val p = data + b.getInt(at + 8) + (bit ushr 3)
        val shift = bit and 7
        val word = b.getLong(p) ushr shift
        first = b.getInt(at) + (word and ((1L shl wa) - 1)).toInt()
        // both in the 8 bytes read, unless the pair is wider than 56 bits
        val rest = if (shift + pair <= 64) word ushr wa else b.getLong(p + ((shift + wa) ushr 3)) ushr ((shift + wa) and 7)
        second = b.getInt(at + 4) + (rest and ((1L shl wb) - 1)).toInt()
    }
}

/** Reads what [Packed.write] wrote, at [s]. */
internal class PackedInts(private val b: ByteBuffer, s: Section) {
    val size: Int = s.int(b, 0)
    private val blocks: Int = s.int(b, 4)
    private val dir: Int = s.at + 8
    private val data: Int

    init {
        if (size < 0 || blocks != (size + Packed.BLOCK - 1) ushr Packed.SHIFT || 8L + 8L * blocks + 8 > s.length) throw IndexFormatException("bad packed ints")
        data = dir + 8 * blocks
        val dataLen = s.length - 8L * blocks - 16
        // every block's data inside the section: checked once, so reads need no checks
        for (i in 0 until blocks) {
            val x = b.getInt(dir + 8 * i + 4)
            val width = x and 63
            val off = (x ushr 6).toLong()
            if (width > 32 || off + 8L * width > dataLen) throw IndexFormatException("bad packed ints")
        }
    }

    operator fun get(i: Int): Int {
        if (i.toUInt() >= size.toUInt()) throw IndexOutOfBoundsException("value $i of $size")
        val at = dir + ((i ushr Packed.SHIFT) shl 3)
        val base = b.getInt(at)
        val x = b.getInt(at + 4)
        val width = x and 63
        if (width == 0) return base
        val bit = (i and (Packed.BLOCK - 1)) * width
        val word = b.getLong(data + (x ushr 6) + (bit ushr 3))
        return base + ((word ushr (bit and 7)) and ((1L shl width) - 1)).toInt()
    }
}
