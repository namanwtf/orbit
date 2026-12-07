package org.orbitmaps.app.tracks

import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Serialises a [Track] to valid GPX 1.1 (an open, widely-read format), as a
 * single `<trk>` with one `<trkseg>` of `<trkpt lat lon>` per segment (a
 * recording continued after a gap has several, [TrackSegments]), each point with
 * an optional `<ele>` and `<time>`. Pure string work (unit-tested): no I/O, no
 * Android. The app writes the result to a cache file and shares it
 * (tracks/TrackSharing).
 *
 * Everything that can carry text (the track name, the creator) is
 * XML-escaped, so an odd name can never break the document.
 */
object GpxWriter {
    private const val CREATOR = "Orbit"

    fun toGpx(track: Track): String {
        val sb = StringBuilder(track.points.size * 64 + 256)
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append(
            """<gpx version="1.1" creator="""" + escape(CREATOR) + """" """ +
                """xmlns="http://www.topografix.com/GPX/1/1" """ +
                """xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" """ +
                """xsi:schemaLocation="http://www.topografix.com/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd">""",
        ).append('\n')
        sb.append("  <metadata>\n")
        sb.append("    <name>").append(escape(track.name)).append("</name>\n")
        time(track.createdAt)?.let { sb.append("    <time>").append(it).append("</time>\n") }
        sb.append("  </metadata>\n")
        sb.append("  <trk>\n")
        sb.append("    <name>").append(escape(track.name)).append("</name>\n")
        for (segment in TrackSegments.split(track.points).ifEmpty { listOf(emptyList()) }) {
            sb.append("    <trkseg>\n")
            for (p in segment) {
                sb.append("      <trkpt lat=\"").append(num(p.lat)).append("\" lon=\"").append(num(p.lon)).append("\">")
                if (p.ele != null && p.ele.isFinite()) sb.append("<ele>").append(num(p.ele)).append("</ele>")
                p.timeMs?.let { time(it)?.let { t -> sb.append("<time>").append(t).append("</time>") } }
                sb.append("</trkpt>\n")
            }
            sb.append("    </trkseg>\n")
        }
        sb.append("  </trk>\n")
        sb.append("</gpx>\n")
        return sb.toString()
    }

    /** A dot decimal separator in every locale, up to the needed precision, no exponent. */
    private fun num(v: Double): String = when {
        v == v.toLong().toDouble() -> v.toLong().toString()
        else -> String.format(Locale.ROOT, "%.7f", v).trimEnd('0').trimEnd('.')
    }

    private fun time(ms: Long): String? = if (ms <= 0L) null else DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(ms))

    /** A suggested file name for a track: its name, safe characters only, with a `.gpx` suffix. */
    fun fileName(track: Track): String {
        val base = track.name.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }
            .joinToString("").trim('_').ifEmpty { "track" }
        return base.take(60) + ".gpx"
    }

    /**
     * [s] escaped for XML text and attributes. Characters XML 1.0 does not allow at all (control
     * characters other than tab and line breaks, U+FFFE/U+FFFF, half of a broken surrogate pair)
     * are left out: one of them in a name or note would make the whole file unreadable.
     */
    internal fun escape(s: String): String {
        val sb = StringBuilder(s.length + 8)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '&' -> sb.append("&amp;")
                c == '<' -> sb.append("&lt;")
                c == '>' -> sb.append("&gt;")
                c == '"' -> sb.append("&quot;")
                c == '\'' -> sb.append("&apos;")
                Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> {
                    sb.append(c).append(s[i + 1])
                    i++
                }
                Character.isSurrogate(c) -> Unit
                c < ' ' && c != '\t' && c != '\n' && c != '\r' -> Unit
                c == '\uFFFE' || c == '\uFFFF' -> Unit
                else -> sb.append(c)
            }
            i++
        }
        return sb.toString()
    }
}
