package org.orbitmaps.search

import java.io.Reader

/**
 * A small pull parser for the pack JSON files (no dependency, streams the
 * input so a large index is never held as a tree). Supports the full JSON
 * grammar; numbers are read as Double.
 */
class JsonReader(private val input: Reader) {
    private val buf = CharArray(16 * 1024)
    private var pos = 0
    private var len = 0
    private val sb = StringBuilder()
    private val text = TextBuffer()

    // per open container (object or array): whether its first member is still to come
    private var first = BooleanArray(16)
    private var depth = 0
    private var expectValueAfterName = false

    private fun fill(): Boolean {
        len = input.read(buf, 0, buf.size)
        pos = 0
        return len > 0
    }

    private fun peekChar(): Int {
        while (true) {
            if (pos >= len && !fill()) return -1
            val c = buf[pos]
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') pos++ else return c.code
        }
    }

    private fun nextChar(): Char {
        if (pos >= len && !fill()) throw error("unexpected end of input")
        return buf[pos++]
    }

    private fun error(msg: String) = IllegalArgumentException("JSON: $msg")

    private fun expect(c: Char) {
        val p = peekChar()
        if (p != c.code) throw error("expected '$c' but found ${if (p < 0) "end" else "'${p.toChar()}'"}")
        pos++
    }

    /** Consumes the separator before a value inside the current container. */
    private fun beforeValue() {
        if (expectValueAfterName) {
            expectValueAfterName = false
            return
        }
        if (depth == 0) return
        val i = depth - 1
        if (first[i]) first[i] = false else expect(',')
    }

    fun beginObject() {
        beforeValue(); expect('{'); open()
    }

    fun endObject() {
        expect('}'); close()
    }

    fun beginArray() {
        beforeValue(); expect('['); open()
    }

    fun endArray() {
        expect(']'); close()
    }

    private fun open() {
        if (depth == first.size) first = first.copyOf(depth * 2)
        first[depth++] = true
    }

    private fun close() {
        if (depth == 0) throw error("nothing to close")
        depth--
    }

    /** True while the current object or array has more members. */
    fun hasNext(): Boolean {
        val p = peekChar()
        return p != '}'.code && p != ']'.code && p != -1
    }

    fun nextName(): String {
        val i = depth - 1
        if (first[i]) first[i] = false else expect(',')
        val name = readString()
        expect(':')
        expectValueAfterName = true
        return name
    }

    fun peekKind(): Kind {
        val p = peekCharAfterSeparator()
        return when (p) {
            '{'.code -> Kind.OBJECT
            '['.code -> Kind.ARRAY
            '"'.code -> Kind.STRING
            't'.code, 'f'.code -> Kind.BOOLEAN
            'n'.code -> Kind.NULL
            else -> Kind.NUMBER
        }
    }

    private fun peekCharAfterSeparator(): Int {
        if (!expectValueAfterName && depth > 0 && !first[depth - 1]) {
            // a comma may precede the next value; look past it without consuming the state change
            val p = peekChar()
            if (p == ','.code) {
                pos++
                first[depth - 1] = true // the comma is consumed now
            }
        }
        return peekChar()
    }

    fun nextString(): String {
        beforeValue()
        return readString()
    }

    /**
     * Reads the next string into [out] (cleared first) instead of making a String: for a value
     * that is looked at and then mostly not kept (a pack row's name).
     */
    fun nextString(out: TextBuffer) {
        beforeValue()
        expect('"')
        out.clear()
        readRest(out)
    }

    /** The next string; [same] itself when they are equal, so a value repeated row after row ("address") is not copied each time. */
    fun nextString(same: String): String {
        beforeValue()
        expect('"')
        text.clear()
        readRest(text)
        return if (text.contentEquals(same)) same else text.toString()
    }

    fun nextDouble(): Double {
        beforeValue()
        peekChar() // skip whitespace
        val fast = plainDecimal()
        if (!fast.isNaN()) return fast
        sb.setLength(0)
        while (true) {
            val p = peekRaw()
            if (p < 0) break
            val c = p.toChar()
            if (c in '0'..'9' || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') {
                sb.append(c); pos++
            } else break
        }
        if (sb.isEmpty()) throw error("expected a number")
        return sb.toString().toDouble()
    }

    fun nextBoolean(): Boolean {
        beforeValue()
        return when (val c = nextNonSpace()) {
            't' -> { literal("rue"); true }
            'f' -> { literal("alse"); false }
            else -> throw error("expected a boolean, found '$c'")
        }
    }

    fun nextNull() {
        beforeValue()
        if (nextNonSpace() != 'n') throw error("expected null")
        literal("ull")
    }

    /** Skips the next value, whatever it is. */
    fun skipValue() {
        when (peekKind()) {
            Kind.OBJECT -> { beginObject(); while (hasNext()) { skipName(); skipValue() }; endObject() }
            Kind.ARRAY -> { beginArray(); while (hasNext()) skipValue(); endArray() }
            Kind.STRING -> { beforeValue(); expect('"'); readRest(null) }
            Kind.BOOLEAN -> nextBoolean()
            Kind.NULL -> nextNull()
            Kind.NUMBER -> nextDouble()
        }
    }

    /** [nextName] without making the String, for a member that is skipped. */
    private fun skipName() {
        val i = depth - 1
        if (first[i]) first[i] = false else expect(',')
        expect('"')
        readRest(null)
        expect(':')
        expectValueAfterName = true
    }

    /** Reads the next value as String/Double/Boolean/null/List/Map. */
    fun nextValue(): Any? = when (peekKind()) {
        Kind.OBJECT -> {
            val m = LinkedHashMap<String, Any?>()
            beginObject(); while (hasNext()) { val k = nextName(); m[k] = nextValue() }; endObject(); m
        }
        Kind.ARRAY -> {
            val l = ArrayList<Any?>()
            beginArray(); while (hasNext()) l.add(nextValue()); endArray(); l
        }
        Kind.STRING -> nextString()
        Kind.BOOLEAN -> nextBoolean()
        Kind.NULL -> { nextNull(); null }
        Kind.NUMBER -> nextDouble()
    }

    private fun peekRaw(): Int {
        if (pos >= len && !fill()) return -1
        return buf[pos].code
    }

    private fun nextNonSpace(): Char {
        if (peekChar() < 0) throw error("unexpected end of input")
        return buf[pos++]
    }

    private fun literal(rest: String) {
        for (c in rest) if (nextChar() != c) throw error("bad literal")
    }

    /**
     * The number at [pos] when it is a plain decimal held whole in the buffer
     * ("52.35948", "-4", "10"): at most 15 digits, no exponent. Such a number
     * is an exact integer divided by an exact power of ten, so one division
     * gives the correctly rounded double, the same as [String.toDouble].
     * Consumes it; otherwise returns NaN and consumes nothing.
     */
    private fun plainDecimal(): Double {
        var i = pos
        val neg = i < len && buf[i] == '-'
        if (neg) i++
        var m = 0L
        var digits = 0
        var frac = -1
        while (i < len) {
            val c = buf[i]
            if (c in '0'..'9') {
                m = m * 10 + (c - '0')
                digits++
                if (frac >= 0) frac++
            } else if (c == '.' && frac < 0) {
                frac = 0
            } else {
                break
            }
            i++
        }
        // the number must end inside the buffer (else it may continue in the next fill), with a digit
        if (i >= len || digits == 0 || digits > 15 || frac == 0) return Double.NaN
        val c = buf[i]
        if (c == 'e' || c == 'E' || c == '+' || c == '-' || c == '.') return Double.NaN
        pos = i
        val v = if (frac > 0) m.toDouble() / POW10[frac] else m.toDouble()
        return if (neg) -v else v
    }

    private fun readString(): String {
        expect('"')
        // fast path: no escape before the closing quote, all in the buffer
        var i = pos
        while (i < len) {
            val c = buf[i]
            if (c == '"') {
                val s = String(buf, pos, i - pos)
                pos = i + 1
                return s
            }
            if (c == '\\') break
            i++
        }
        text.clear()
        readRest(text)
        return text.toString()
    }

    /**
     * The rest of a string whose opening quote is consumed, up to and including the closing quote,
     * appended to [out] (only skipped when it is null). Runs without escapes are copied at once.
     */
    private fun readRest(out: TextBuffer?) {
        while (true) {
            if (pos >= len && !fill()) throw error("unexpected end of input")
            var i = pos
            while (i < len) {
                val c = buf[i]
                if (c == '"' || c == '\\') break
                i++
            }
            out?.append(buf, pos, i)
            if (i == len) {
                pos = len
                continue
            }
            pos = i + 1
            if (buf[i] == '"') return
            val c = when (val e = nextChar()) {
                '"' -> '"'
                '\\' -> '\\'
                '/' -> '/'
                'b' -> '\b'
                'f' -> '\u000C'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> {
                    var v = 0
                    repeat(4) { v = v * 16 + Character.digit(nextChar(), 16).also { d -> if (d < 0) throw error("bad \\u escape") } }
                    v.toChar()
                }
                else -> throw error("bad escape \\$e")
            }
            out?.append(c)
        }
    }

    enum class Kind { OBJECT, ARRAY, STRING, NUMBER, BOOLEAN, NULL }

    private companion object {
        /** 10^0 … 10^15, all exact doubles. */
        val POW10 = DoubleArray(16).also { p -> var x = 1.0; for (i in p.indices) { p[i] = x; x *= 10.0 } }
    }
}
