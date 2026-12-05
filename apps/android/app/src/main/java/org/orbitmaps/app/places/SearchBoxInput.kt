package org.orbitmaps.app.places

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.search.PlaceHit

/**
 * What is typed or pasted into the search box, read the same way as a shared
 * link or text ([SharedText], [MapLinks], [CoordinateText], [PlusCode]):
 * coordinates (`52.3731, 4.8922`, `52°22'23"N 4°53'32"E`, `52,3731 4,8922`),
 * a plus code (`9F469VFR+6V`, `7J7J+XX Amsterdam` near [read]'s reference),
 * a `geo:` URI or a map link. Offline string work only; a plain name is left
 * to the place search.
 */
object SearchBoxInput {
    /** Result kinds for the list and the place card (search/PlaceIndex.KIND_LABEL). */
    const val KIND_COORDINATES = "coordinates"
    const val KIND_PLUS_CODE = "plus_code"
    const val KIND_MAP_LINK = "map_link"

    /** Longest text read here; a longer paste is searched as it is. */
    private const val MAX_LENGTH = 2_000

    private val LINK_START = Regex("(?i)^(?:geo:|google\\.navigation:|om://|https?://)")
    private val LINK_ANYWHERE = Regex("(?i)(?:geo:|google\\.navigation:|om://|https?://)\\S")

    /**
     * The place [text] names directly, or what to search for instead:
     * a [LinkTarget.Point] (shown as one result), a [LinkTarget.Search] (a link
     * that only names a place: its name is searched), a [LinkTarget.Unresolved]
     * (a link Orbit cannot read; [note] says why), or null for an ordinary query.
     */
    fun read(text: String, reference: LngLat?): LinkTarget? {
        val q = text.trim()
        if (q.length < 3 || q.length > MAX_LENGTH) return null
        if (LINK_START.containsMatchIn(q)) {
            // One link on its own: exactly as when another app opens it.
            if (q.none { it.isWhitespace() }) return SharedText.open(q, null, null, reference)
        }
        if (LINK_ANYWHERE.containsMatchIn(q)) {
            return when (val r = SharedText.resolve(q, null, reference)) {
                // A link next to words: the words are the query unless the link says more.
                is LinkTarget.Search -> if (r.query == q) null else r
                else -> r
            }
        }
        CoordinateText.parseTyped(q)?.let { return LinkTarget.Point(it.lat, it.lon) }
        if (PlusCode.TOKEN.containsMatchIn(q)) {
            val r = SharedText.resolve(q, null, reference)
            if (r is LinkTarget.Point || r is LinkTarget.Unresolved) return r
        }
        return null
    }

    /** The plain-words reason a typed link cannot be shown, or null (for the empty result list). */
    fun note(text: String, reference: LngLat? = null): String? = (read(text, reference) as? LinkTarget.Unresolved)?.reason

    /** The one result row for a [point] read from [text], named by the link's label or by what was typed. */
    fun hit(point: LinkTarget.Point, text: String, from: LngLat?): PlaceHit {
        val q = text.trim()
        val code = PlusCode.TOKEN.find(q)?.groupValues?.get(1)?.uppercase()
        val link = LINK_ANYWHERE.containsMatchIn(q)
        val kind = when {
            link -> KIND_MAP_LINK
            code != null -> KIND_PLUS_CODE
            else -> KIND_COORDINATES
        }
        val name = when {
            link -> point.label ?: coordinates(point)
            code != null -> code
            else -> coordinates(point)
        }
        val distance = from?.let { haversine(it, point.position) } ?: Double.NaN
        return PlaceHit(name = name, kind = kind, lon = point.lon, lat = point.lat, rank = 0, distanceM = distance)
    }

    /** "52.37310, 4.89220": five decimals, about a metre. */
    fun coordinates(p: LinkTarget.Point): String = String.format(java.util.Locale.ROOT, "%.5f, %.5f", p.lat, p.lon)
}
