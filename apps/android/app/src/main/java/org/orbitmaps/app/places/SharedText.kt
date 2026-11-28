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
 */
object SharedText {
    private val SPACES = Regex("[ \\t\\u00a0]+")
    private val URL = Regex("(?i)(?:geo:|google\\.navigation:|om://|https?://)[^\\s<>\"]+")

    /** Longest text that is searched as a place name when nothing else is found. */
    private const val MAX_QUERY = 100

    fun resolve(text: String?, subject: String? = null, reference: LngLat? = null): LinkTarget? {
        val t = text?.trim().orEmpty()
        val subj = subject?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_QUERY }
        if (t.isEmpty()) return subj?.let { LinkTarget.Search(it) }
        val links = URL.findAll(t).map { it to cleanUrl(it.value) }.toList()
        var search: LinkTarget.Search? = null
        var unresolved: LinkTarget.Unresolved? = null
        // What is left once the links are taken out: a name, an address, coordinates.
        val rest = links.fold(t) { acc, (m, _) -> acc.replace(m.value, " ") }
        val nameLine = labelLine(rest) ?: subj
        for ((_, url) in links) {
            when (val r = MapLinks.parse(url, reference)) {
                is LinkTarget.Point -> return if (r.label == null && nameLine != null) r.copy(label = nameLine) else r
                is LinkTarget.Search -> if (search == null) search = r
                is LinkTarget.Unresolved -> if (unresolved == null) unresolved = r
                null -> Unit
            }
        }
        CoordinateText.findWithRange(rest)?.let { (p, range) ->
            val label = labelLine(rest.removeRange(range)) ?: subj
            return LinkTarget.Point(p.lat, p.lon, label)
        }
        PlusCode.TOKEN.find(rest)?.let { m ->
            val code = m.groupValues[1]
            val label = labelLine(rest.removeRange(m.range)) ?: subj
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
