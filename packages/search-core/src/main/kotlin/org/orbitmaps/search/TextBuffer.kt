package org.orbitmaps.search

/**
 * The characters of a string read by [JsonReader.nextString], in a buffer
 * reused from row to row: a pack's names are read without a String each, and
 * only those that are kept become one ([toString]).
 */
class TextBuffer : CharSequence {
    /** The characters, valid until [length]. */
    var chars = CharArray(64)
        private set
    private var len = 0

    override val length: Int get() = len

    override fun get(index: Int): Char {
        if (index >= len) throw IndexOutOfBoundsException("$index of $len")
        return chars[index]
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = toString().substring(startIndex, endIndex)

    override fun toString(): String = String(chars, 0, len)

    /** The text equals [s]. */
    fun contentEquals(s: String): Boolean {
        if (s.length != len) return false
        for (i in 0 until len) if (chars[i] != s[i]) return false
        return true
    }

    internal fun clear() {
        len = 0
    }

    internal fun append(src: CharArray, from: Int, to: Int) {
        val n = to - from
        if (len + n > chars.size) chars = chars.copyOf(maxOf(len + n, chars.size * 2))
        System.arraycopy(src, from, chars, len, n)
        len += n
    }

    internal fun append(c: Char) {
        if (len == chars.size) chars = chars.copyOf(chars.size * 2)
        chars[len++] = c
    }
}
