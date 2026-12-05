package org.orbitmaps.app.places

import org.orbitmaps.app.geo.LngLat

/**
 * Text another app shared with Orbit (`ACTION_SEND`, `text/plain`): a chat
 * message with a map link, a note with coordinates, a place name with a short
 * link. Read in this order, offline:
 *
 * 1. a map link Orbit can read ([MapLinks]) with a position;
 * 2. coordinates in the text ([CoordinateText]) or a plus code;
 * 3. a link that names a place to search for (`?q=Dam+Square`);
 * 4. a link Orbit cannot read (a short link) next to a place name: the name is
 *    searched offline, and the user is told why;
 * 5. a short text on its own (a place name or an address line): searched offline.
 *
 * Bare decimal pairs are read as coordinates only in a coordinate-like
 * context, so times and prices in a message ("Meet at 12.30, 5.45 pm",
 * "Total: 10.50, 20.75 EUR") are not: degrees or hemisphere letters, a
 * "lat"/"lon" label, a map link in the same text, or at least
 * [MIN_BARE_DECIMALS] decimals on both numbers; always within latitude and
 * longitude ranges, and never 0,0.
 *
 * A search from a Google Maps directions link (`/maps/dir/…/<name>/@lat,lon,z`)
 * is ranked near the link's map view.
 *
 * Shared text and links are read up to [MAX_TEXT] characters (a forwarded
 * article is not a place). [open] is the entry point; the app calls it off the
 * main thread.
 */
object SharedText {
    private val SPACES = Regex("[ \\t\\u00a0]+")
    private val URL = Regex("(?i)(?:geo:|google\\.navigation:|om://|https?://)[^\\s<>\"]+")

    /** Longest text that is searched as a place name when nothing else is found. */
    private const val MAX_QUERY = 100

    /** Shared text and links are read up to this many characters (8 KB of ASCII); the rest is ignored. */
    const val MAX_TEXT = 8 * 1024

    /** Bare decimals ("52.3731, 4.8922") without other context need this many decimals on both numbers. */
    const val MIN_BARE_DECIMALS = 4

    /** Words that make a bare decimal pair in the same text read as a position. */
    private val COORDINATE_WORDS = Regex("(?i)(?<![A-Za-z])(?:lat|lon|lng|latitude|longitude|coords?|coordinates|gps)(?![A-Za-z])")

    /** Only digits, signs and separators: a bare decimal pair (no degree sign, hemisphere or label). */
    private val BARE_PAIR = Regex("^[\\s\\d.,;+\\-]+$")
    /** A number's decimals, after a decimal point or (in `52,3731 4,8922`) a decimal comma. */
    private val DECIMALS = Regex("\\d+[.,](\\d+)")
    private const val MAX_CANDIDATES = 8

    /** At most [MAX_TEXT] characters of [s], without cutting a surrogate pair in two. */
    fun cap(s: CharSequence?): String? {
        if (s == null) return null
        if (s.length <= MAX_TEXT) return s.toString()
        val end = if (Character.isHighSurrogate(s[MAX_TEXT - 1])) MAX_TEXT - 1 else MAX_TEXT
        return s.subSequence(0, end).toString()
    }

    /**
     * What a link ([uri], `ACTION_VIEW`) or shared text ([text], [subject],
     * `ACTION_SEND`) points at, read offline: string work over at most
     * [MAX_TEXT] characters per input, no I/O.
     */
    fun open(uri: String?, text: String?, subject: String?, reference: LngLat?): LinkTarget? {
        val u = cap(uri)
        if (u != null) return withDirectionsView(MapLinks.parse(u, reference), u)
        return resolve(text, subject, reference)
    }

    fun resolve(text: String?, subject: String? = null, reference: LngLat? = null): LinkTarget? {
        val t = cap(text)?.trim().orEmpty()
        val subj = cap(subject)?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_QUERY }
        if (t.isEmpty()) return subj?.let { LinkTarget.Search(it) }
        val links = URL.findAll(t).map { it to cleanUrl(it.value) }.toList()
        var search: LinkTarget.Search? = null
        var unresolved: LinkTarget.Unresolved? = null
        var mapLink = false
        // What is left once the links are taken out: a name, an address, coordinates.
        val rest = links.fold(t) { acc, (m, _) -> acc.replace(m.value, " ") }
        val nameLine = labelLine(rest) ?: subj
        for ((_, url) in links) {
            val parsed = MapLinks.parse(url, reference)
            if (parsed != null) mapLink = true
            when (val r = withDirectionsView(parsed, url)) {
                is LinkTarget.Point -> return if (r.label == null && nameLine != null) r.copy(label = nameLine) else r
                is LinkTarget.Search -> if (search == null) search = r
                is LinkTarget.Unresolved -> if (unresolved == null) unresolved = r
                null -> Unit
            }
        }
        findCoordinates(rest, mapLink)?.let { (p, range) ->
            val label = labelAround(rest, range) ?: subj
            return LinkTarget.Point(p.lat, p.lon, label)
        }
        PlusCode.TOKEN.find(rest)?.let { m ->
            val code = m.groupValues[1]
            val label = labelAround(rest, m.range) ?: subj
            if (PlusCode.isFull(code)) PlusCode.decode(code)?.let { return LinkTarget.Point(it.lat, it.lon, label ?: code.uppercase()) }
            if (PlusCode.isShort(code)) {
                if (reference == null) return LinkTarget.Unresolved(MapLinks.NEEDS_REFERENCE)
                PlusCode.recover(code, reference.lat, reference.lon)?.let { return LinkTarget.Point(it.lat, it.lon, label ?: code.uppercase()) }
            }
        }
        search?.let { return it }
        unresolved?.let { u ->
            if (nameLine != null) {
                return LinkTarget.Search(nameLine, note = "The link cannot be read offline, so Orbit searched its offline index for “$nameLine”.")
            }
            return u
        }
        if (links.isEmpty() && nameLine != null) return LinkTarget.Search(nameLine)
        return null
    }

    /**
     * The first position in [text] that is in a coordinate-like context (see
     * the class comment), and where it is. [mapLink]: the text also carries a
     * map link, which makes a bare decimal pair next to it read as a position.
     */
    fun findCoordinates(text: String, mapLink: Boolean = false): Pair<CoordinateText.LatLon, IntRange>? {
        val context = mapLink || COORDINATE_WORDS.containsMatchIn(text)
        var t = text
        // The earliest candidate first; one that fails is blanked out (same length, same indices) and the next one tried.
        repeat(MAX_CANDIDATES) {
            val (p, range) = CoordinateText.findWithRange(t) ?: return null
            val matched = t.substring(range)
            if (plausible(p) && (context || !BARE_PAIR.matches(matched) || precise(matched))) return p to range
            t = t.replaceRange(range, " ".repeat(range.last - range.first + 1))
        }
        return null
    }

    /** Both numbers of a bare pair carry at least [MIN_BARE_DECIMALS] decimals. */
    private fun precise(pair: String): Boolean {
        val d = DECIMALS.findAll(pair).map { it.groupValues[1].length }.toList()
        return d.size >= 2 && d.all { it >= MIN_BARE_DECIMALS }
    }

    private fun plausible(p: CoordinateText.LatLon): Boolean =
        p.lat in -90.0..90.0 && p.lon in -180.0..180.0 && !(p.lat == 0.0 && p.lon == 0.0)

    private val GOOGLE_DIR = Regex("(?i)^https?://(?:www\\.|maps\\.)?google\\.[a-z]{2,3}(?:\\.[a-z]{2,3})?/maps/dir/")
    private val AT_VIEW = Regex("/@(-?\\d{1,2}(?:\\.\\d+)?),(-?\\d{1,3}(?:\\.\\d+)?)")

    /**
     * The map view of a Google Maps directions link (`/maps/dir/<from>/<to>/@lat,lon,15z`):
     * where the user was looking, so a destination given by name is searched near it.
     */
    fun directionsView(url: String): LngLat? {
        if (!GOOGLE_DIR.containsMatchIn(url)) return null
        val path = url.substringBefore('?').substringBefore('#').replace("%2C", ",", ignoreCase = true)
        val m = AT_VIEW.find(path) ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].toDoubleOrNull() ?: return null
        return if (plausible(CoordinateText.LatLon(lat, lon))) LngLat(lon, lat) else null
    }

    /** A search from a directions link without a position of its own: ranked near the link's map view. */
    private fun withDirectionsView(target: LinkTarget?, url: String): LinkTarget? {
        if (target !is LinkTarget.Search || target.near != null) return target
        return directionsView(url)?.let { target.copy(near = it) } ?: target
    }

    /**
     * Trailing punctuation from the sentence around a link is not part of it;
     * a closing parenthesis is, when the link opened one (a geo: label).
     */
    private fun cleanUrl(u: String): String {
        var s = u
        while (s.isNotEmpty()) {
            val last = s.last()
            val drop = when (last) {
                '.', ',', ';', '!', '?', ':', '\'', '”', '’' -> true
                ')' -> s.count { it == '(' } < s.count { it == ')' }
                else -> false
            }
            if (!drop) break
            s = s.dropLast(1)
        }
        return s
    }

    /**
     * The label for a position found at [range] in [text]: the first line that reads like a place
     * name once the position is taken out. A position in the middle of a sentence ("Meet me at
     * 52.3731, 4.8922 tonight") takes its whole line with it, since what is left around it is not a
     * name ("Meet me at tonight"); a line that names it before a colon ("Office: … New Delhi") stays.
     */
    private fun labelAround(text: String, range: IntRange): String? {
        val lineStart = if (range.first == 0) 0 else text.lastIndexOf('\n', range.first - 1) + 1
        val lineEnd = text.indexOf('\n', range.last + 1).let { if (it < 0) text.length else it }
        val before = text.substring(lineStart, range.first)
        val after = text.substring(range.last + 1, lineEnd)
        val inSentence = before.any { it.isLetterOrDigit() } && after.any { it.isLetterOrDigit() } && !before.trimEnd().endsWith(':')
        return labelLine(if (inSentence) text.removeRange(lineStart, lineEnd) else text.removeRange(range))
    }

    /** The first line that reads like a place name (not empty, not only punctuation, short). */
    private fun labelLine(text: String): String? {
        for (line in text.lines()) {
            val l = line.replace(SPACES, " ").trim().trim(':', '-', '–', '—', '|', '·', ',', '(', ')').trim()
            if (l.isEmpty() || l.none { it.isLetterOrDigit() }) continue
            return l.takeIf { it.length <= MAX_QUERY }
        }
        return null
    }
}
