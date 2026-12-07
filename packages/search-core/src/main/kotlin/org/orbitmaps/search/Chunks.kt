package org.orbitmaps.search

/*
 * Growable columns for the index builders, kept in fixed-size chunks. A
 * column that grows by copying into a larger array allocates about three
 * times its final size before it is trimmed (and holds old and new at once
 * while it copies); for the 800k entries of a city that was most of what
 * reading an index allocated. Chunks are never copied: toArray makes the
 * one exact-size array the index keeps and lets the chunks go. A value never
 * set reads as 0, as in a new array.
 */

private const val SHIFT = 13
private const val CHUNK = 1 shl SHIFT
private const val MASK = CHUNK - 1

internal class IntChunks {
    private var chunks = arrayOfNulls<IntArray>(16)

    /** Number of values added with [add]. */
    var size = 0
        private set

    operator fun get(i: Int): Int {
        val c = i ushr SHIFT
        val a = if (c < chunks.size) chunks[c] else null
        return if (a == null) 0 else a[i and MASK]
    }

    operator fun set(i: Int, v: Int) {
        val c = i ushr SHIFT
        if (c >= chunks.size) chunks = chunks.copyOf(maxOf(c + 1, chunks.size * 2))
        (chunks[c] ?: IntArray(CHUNK).also { chunks[c] = it })[i and MASK] = v
    }

    fun add(v: Int) {
        set(size, v)
        size++
    }

    /** The first [n] values in one array; the column is empty afterwards. */
    fun toArray(n: Int): IntArray {
        val out = IntArray(n)
        var from = 0
        while (from < n) {
            val c = from ushr SHIFT
            val len = minOf(CHUNK, n - from)
            if (c < chunks.size) chunks[c]?.let { System.arraycopy(it, 0, out, from, len) }
            if (c < chunks.size) chunks[c] = null
            from += len
        }
        clear()
        return out
    }

    fun clear() {
        chunks = arrayOfNulls(16)
        size = 0
    }
}

internal class ShortChunks {
    private var chunks = arrayOfNulls<ShortArray>(16)

    operator fun get(i: Int): Short {
        val c = i ushr SHIFT
        val a = if (c < chunks.size) chunks[c] else null
        return if (a == null) 0 else a[i and MASK]
    }

    operator fun set(i: Int, v: Short) {
        val c = i ushr SHIFT
        if (c >= chunks.size) chunks = chunks.copyOf(maxOf(c + 1, chunks.size * 2))
        (chunks[c] ?: ShortArray(CHUNK).also { chunks[c] = it })[i and MASK] = v
    }

    /** The first [n] values in one array; the column is empty afterwards. */
    fun toArray(n: Int): ShortArray {
        val out = ShortArray(n)
        var from = 0
        while (from < n) {
            val c = from ushr SHIFT
            val len = minOf(CHUNK, n - from)
            if (c < chunks.size) chunks[c]?.let { System.arraycopy(it, 0, out, from, len) }
            if (c < chunks.size) chunks[c] = null
            from += len
        }
        chunks = arrayOfNulls(16)
        return out
    }
}

internal class ByteChunks {
    private var chunks = arrayOfNulls<ByteArray>(16)

    operator fun get(i: Int): Byte {
        val c = i ushr SHIFT
        val a = if (c < chunks.size) chunks[c] else null
        return if (a == null) 0 else a[i and MASK]
    }

    operator fun set(i: Int, v: Byte) {
        val c = i ushr SHIFT
        if (c >= chunks.size) chunks = chunks.copyOf(maxOf(c + 1, chunks.size * 2))
        (chunks[c] ?: ByteArray(CHUNK).also { chunks[c] = it })[i and MASK] = v
    }

    /** The first [n] values in one array; the column is empty afterwards. */
    fun toArray(n: Int): ByteArray {
        val out = ByteArray(n)
        var from = 0
        while (from < n) {
            val c = from ushr SHIFT
            val len = minOf(CHUNK, n - from)
            if (c < chunks.size) chunks[c]?.let { System.arraycopy(it, 0, out, from, len) }
            if (c < chunks.size) chunks[c] = null
            from += len
        }
        chunks = arrayOfNulls(16)
        return out
    }
}
