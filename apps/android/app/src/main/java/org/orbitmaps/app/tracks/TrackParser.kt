package org.orbitmaps.app.tracks

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Reads GPX and basic KML into [Track]s, on the phone and from the file's own
 * bytes only: nothing is fetched. Pure (unit-tested on the JVM), tolerant and
 * safe — malformed input, an empty file or a file in neither format returns an
 * empty list rather than throwing, and a file with a DOCTYPE is refused before
 * parsing ([XmlGuard]) so a shared file cannot pull in anything or blow up the
 * parser. The bytes are read in the encoding the file declares (UTF-8,
 * UTF-16, ISO-8859-1…).
 *
 * GPX: every `<trk>` (its `<trkseg>`/`<trkpt>`) and `<rte>` (`<rtept>`) becomes
 * a track (several `<trkseg>`s stay separate segments, [TrackPoint.segStart]);
 * a file with only `<wpt>`s becomes one track through them. Each point
 * reads `lat`/`lon` and, when present, `<ele>` and `<time>`.
 *
 * KML: every `<LineString>`'s `<coordinates>` becomes a track; a file with only
 * `<Point>`s becomes one track through them. Coordinates are `lon,lat[,ele]`.
 *
 * A file nested deeper than [MAX_DEPTH] elements is refused (real GPX and KML
 * are a few levels deep), and the tree is walked without recursion, so a
 * crafted file cannot exhaust the stack.
 */
object TrackParser {
    /** Longest input read (bytes); a shared file past this is ignored rather than parsed. */
    const val MAX_BYTES = 32 * 1024 * 1024

    /** Deepest element nesting read; a deeper file is refused (KML folders rarely pass 20). */
    const val MAX_DEPTH = 256

    fun parse(text: String, now: Long = System.currentTimeMillis(), newId: () -> String = { "" }): List<Track> =
        parse(text.toByteArray(Charsets.UTF_8), now, newId)

    fun parse(bytes: ByteArray, now: Long, newId: () -> String): List<Track> {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return emptyList()
        // Checked on the bytes first: on Android the parser switches below are not applied (see XmlGuard).
        if (!XmlGuard.safe(bytes)) return emptyList()
        val root = runCatching {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = false
            // Untrusted shared file: no DOCTYPE, no external entities (XXE, billion laughs).
            for (feature in listOf(
                "http://apache.org/xml/features/disallow-doctype-decl" to true,
                "http://xml.org/sax/features/external-general-entities" to false,
                "http://xml.org/sax/features/external-parameter-entities" to false,
            )) runCatching { factory.setFeature(feature.first, feature.second) }
            runCatching { factory.isExpandEntityReferences = false }
            runCatching { factory.isXIncludeAware = false }
            factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement
        }.getOrNull() ?: return emptyList()
        if (depthExceeds(root, MAX_DEPTH)) return emptyList()

        var n = 0
        fun id(): String = newId().ifEmpty { "import-${now}-${n++}" }
        val rootName = local(root.nodeName).lowercase()
        return when {
            rootName == "gpx" -> gpx(root, now, ::id)
            rootName == "kml" -> kml(root, now, ::id)
            // A fragment pasted without the wrapper: try both.
            else -> (gpx(root, now, ::id) + kml(root, now, ::id))
        }
    }

    // ---- GPX --------------------------------------------------------------------

    private fun gpx(root: Element, now: Long, id: () -> String): List<Track> {
        val tracks = ArrayList<Track>()
        for (trk in find(root, "trk")) {
            val segs = find(trk, "trkseg")
            val points = if (segs.size < 2) {
                find(trk, "trkpt").mapNotNull(::gpxPoint)
            } else {
                // Each segment's first point starts a new segment, except the track's very first.
                val out = ArrayList<TrackPoint>()
                for (seg in segs) {
                    find(seg, "trkpt").mapNotNull(::gpxPoint).forEachIndexed { i, p ->
                        out += if (i == 0 && out.isNotEmpty()) p.copy(segStart = true) else p
                    }
                }
                out
            }
            if (points.isNotEmpty()) tracks += Track(id(), name(trk) ?: "Imported track", now, points)
        }
        for (rte in find(root, "rte")) {
            val points = find(rte, "rtept").mapNotNull(::gpxPoint)
            if (points.isNotEmpty()) tracks += Track(id(), name(rte) ?: "Imported route", now, points)
        }
        if (tracks.isEmpty()) {
            val wpts = find(root, "wpt").mapNotNull(::gpxPoint)
            if (wpts.isNotEmpty()) tracks += Track(id(), name(root) ?: "Imported points", now, wpts)
        }
        return tracks
    }

    private fun gpxPoint(e: Element): TrackPoint? {
        val lat = e.getAttribute("lat").trim().toDoubleOrNull() ?: return null
        val lon = e.getAttribute("lon").trim().toDoubleOrNull() ?: return null
        if (!TrackEdits.valid(lat, lon)) return null
        val ele = childText(e, "ele")?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }
        val time = childText(e, "time")?.let(::parseTime)
        return TrackPoint(lat, lon, ele, time)
    }

    // ---- KML --------------------------------------------------------------------

    private fun kml(root: Element, now: Long, id: () -> String): List<Track> {
        val tracks = ArrayList<Track>()
        for (placemark in find(root, "Placemark")) {
            val label = name(placemark)
            for (line in find(placemark, "LineString")) {
                val points = childText(line, "coordinates")?.let(::kmlCoords).orEmpty()
                if (points.isNotEmpty()) tracks += Track(id(), label ?: "Imported track", now, points)
            }
        }
        // A file with only Points (no line): one track through them.
        if (tracks.isEmpty()) {
            val pts = ArrayList<TrackPoint>()
            for (point in find(root, "Point")) childText(point, "coordinates")?.let(::kmlCoords)?.let(pts::addAll)
            if (pts.isNotEmpty()) tracks += Track(id(), name(root) ?: "Imported points", now, pts)
        }
        return tracks
    }

    /** `lon,lat[,ele]` tuples separated by whitespace (KML order is lon first). */
    private fun kmlCoords(text: String): List<TrackPoint> {
        val out = ArrayList<TrackPoint>()
        for (token in text.trim().split(WHITESPACE)) {
            if (token.isBlank()) continue
            val parts = token.split(',')
            if (parts.size < 2) continue
            val lon = parts[0].trim().toDoubleOrNull() ?: continue
            val lat = parts[1].trim().toDoubleOrNull() ?: continue
            if (!TrackEdits.valid(lat, lon)) continue
            val ele = parts.getOrNull(2)?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }
            out += TrackPoint(lat, lon, ele, null)
        }
        return out
    }

    // ---- XML helpers (namespace-agnostic: matches by local name) ----------------

    private val WHITESPACE = Regex("\\s+")

    private fun local(name: String): String = name.substringAfterLast(':')

    /** Descendant elements whose local name equals [tag] (any prefix/namespace), in document order. */
    private fun find(root: Element, tag: String): List<Element> {
        val out = ArrayList<Element>()
        // An explicit stack instead of recursion: the depth is bounded by MAX_DEPTH, but a walk
        // must never depend on the thread's stack size.
        val stack = ArrayDeque<Node>()
        pushChildren(stack, root)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (node.nodeType != Node.ELEMENT_NODE) continue
            val e = node as Element
            if (local(e.nodeName) == tag) out += e
            pushChildren(stack, e)
        }
        return out
    }

    /** [parent]'s children onto [stack], last first, so they are taken in document order. */
    private fun pushChildren(stack: ArrayDeque<Node>, parent: Node) {
        val children = parent.childNodes
        for (i in children.length - 1 downTo 0) stack.addLast(children.item(i))
    }

    /** Whether any element under [root] is nested more than [max] levels deep (walked without recursion). */
    private fun depthExceeds(root: Element, max: Int): Boolean {
        val stack = ArrayDeque<Pair<Node, Int>>()
        stack.addLast(root to 1)
        while (stack.isNotEmpty()) {
            val (node, depth) = stack.removeLast()
            if (depth > max) return true
            val children = node.childNodes
            for (i in 0 until children.length) {
                val c = children.item(i)
                if (c.nodeType == Node.ELEMENT_NODE) stack.addLast(c to depth + 1)
            }
        }
        return false
    }

    /** Text of the first direct-or-nested child with local name [tag]. */
    private fun childText(root: Element, tag: String): String? =
        find(root, tag).firstOrNull()?.textContent

    /** A `<name>` directly under [e] (not one nested deeper in a child element). */
    private fun name(e: Element): String? {
        val children = e.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE && local(node.nodeName) == "name") {
                return node.textContent?.trim()?.takeIf { it.isNotEmpty() }?.take(TrackEdits.MAX_NAME)
            }
        }
        return null
    }

    /**
     * xsd:dateTime as GPX writers emit it: `2024-05-01T10:00:00Z`, with fractional seconds, with
     * an offset (`+05:30`, `-0700`, `+02`), or with no zone at all, which GPX defines as UTC.
     * Built by hand rather than with `Instant.parse`, whose accepted forms differ between the
     * java.time versions of the Android releases Orbit runs on.
     */
    private val TIME: DateTimeFormatter = DateTimeFormatterBuilder()
        .parseCaseInsensitive()
        .append(DateTimeFormatter.ISO_LOCAL_DATE)
        .appendLiteral('T')
        .appendValue(ChronoField.HOUR_OF_DAY, 2)
        .appendLiteral(':')
        .appendValue(ChronoField.MINUTE_OF_HOUR, 2)
        .optionalStart()
        .appendLiteral(':')
        .appendValue(ChronoField.SECOND_OF_MINUTE, 2)
        .optionalStart()
        .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
        .optionalEnd()
        .optionalEnd()
        .optionalStart().appendOffset("+HH:MM", "Z").optionalEnd()
        .optionalStart().appendOffset("+HHMM", "Z").optionalEnd()
        .optionalStart().appendOffset("+HH", "Z").optionalEnd()
        .toFormatter(Locale.ROOT)

    internal fun parseTime(raw: String): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        return runCatching {
            when (val t = TIME.parseBest(s, OffsetDateTime::from, LocalDateTime::from)) {
                is OffsetDateTime -> t.toInstant().toEpochMilli()
                is LocalDateTime -> t.toInstant(ZoneOffset.UTC).toEpochMilli()
                else -> null
            }
        }.getOrNull()
    }
}
