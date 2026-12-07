package org.orbitmaps.app.tracks

/**
 * A check made on an XML file's own bytes before any parser sees it (pure,
 * unit-tested): a file with a DOCTYPE (and with it any `<!ENTITY>`) is refused.
 *
 * The parser's own switches cannot be relied on for this: Android's built-in
 * DocumentBuilderFactory rejects every feature but namespaces and validation,
 * so the "disallow DOCTYPE" and "no external entities" settings are silently
 * not applied there, and internal entities would still be expanded (a few
 * hundred bytes of nested entities can expand to gigabytes). GPX and KML never
 * need a DOCTYPE, so refusing one costs nothing.
 *
 * The prolog (what comes before the root element) is read in the file's own
 * encoding: UTF-8 or any 8-bit encoding, or UTF-16 with or without a byte order
 * mark. Whitespace, the XML declaration, processing instructions and comments
 * are skipped; the file is accepted only when the next thing is the root
 * element. A `<!` that is not a comment (a DOCTYPE, an ENTITY, in any letter
 * case), anything else before the root, or a prolog longer than [MAX_PROLOG]
 * characters is refused.
 */
object XmlGuard {
    /** Longest prolog read; real GPX and KML files have a line or two before the root. */
    const val MAX_PROLOG = 64 * 1024

    /** True when [bytes] may be handed to an XML parser. */
    fun safe(bytes: ByteArray): Boolean {
        val text = prolog(bytes)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '﻿' -> i++
                text.startsWith("<!--", i) -> i = after(text, "-->", i + 4) ?: return false
                text.startsWith("<?", i) -> i = after(text, "?>", i + 2) ?: return false
                c == '<' -> {
                    // The root element: a name start, never "<!" (DOCTYPE, ENTITY, CDATA).
                    val next = text.getOrNull(i + 1) ?: return false
                    return next.isLetter() || next == '_' || next == ':'
                }
                else -> return false
            }
        }
        // No root element in reach: an empty file, or a prolog too long to be real.
        return false
    }

    private fun after(text: String, end: String, from: Int): Int? {
        val at = text.indexOf(end, from)
        return if (at < 0) null else at + end.length
    }

    /** The first [MAX_PROLOG] characters of [bytes], decoded in the encoding its first bytes show. */
    private fun prolog(bytes: ByteArray): String {
        fun b(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xff else -1
        val (charset, skip) = when {
            b(0) == 0xFE && b(1) == 0xFF -> Charsets.UTF_16BE to 2
            b(0) == 0xFF && b(1) == 0xFE -> Charsets.UTF_16LE to 2
            b(0) == 0xEF && b(1) == 0xBB && b(2) == 0xBF -> Charsets.ISO_8859_1 to 3
            // UTF-16 without a byte order mark: the first character is ASCII, so one of its bytes is 0.
            b(0) == 0 && b(1) > 0 -> Charsets.UTF_16BE to 0
            b(0) > 0 && b(1) == 0 -> Charsets.UTF_16LE to 0
            // UTF-8 and 8-bit encodings: markup is ASCII, so byte-for-character reading finds it.
            else -> Charsets.ISO_8859_1 to 0
        }
        val bytesPerChar = if (charset == Charsets.ISO_8859_1) 1 else 2
        val len = minOf(bytes.size - skip, MAX_PROLOG * bytesPerChar).coerceAtLeast(0)
        return String(bytes, skip, len, charset)
    }
}
