package org.orbitmaps.app.search

/**
 * Tells an address typed in the search box ("H-34 Sector 29", "34 sector 29
 * gurgaon", "221B Baker Street") from a place name that happens to hold a
 * number ("Sector 29", "Terminal 3"), and keeps address entries (kind
 * [KIND], from index v3) from crowding place names out of the list.
 *
 * Address entries rank below every named place, but one area has thousands of
 * them ("H-1, Sector 29", "H-2, Sector 29"…), and a query like "sector 29"
 * matches them all about as well as it matches the area itself. So unless the
 * query reads as an address, at most [MAX_WITHOUT_ADDRESS_QUERY] of them are
 * listed, after the places.
 */
object AddressQuery {
    const val KIND = "address"
    const val MAX_WITHOUT_ADDRESS_QUERY = 2

    /** A house number: digits with an optional letter prefix and suffix ("34", "H-34", "221B", "12/3", "34-36"). */
    private val NUMBER = Regex("""^[A-Za-z]{0,2}[-/.]?\d+[A-Za-z]?(?:[-/]\d+[A-Za-z]?)?$""")
    private val DIGIT_GROUP = Regex("""\d+""")

    /**
     * True when [query] starts with a house number followed by more words, or
     * holds two separate numbers ("sector 29 h-34"). A single number after a
     * word ("sector 29") is a place name.
     */
    fun looksLikeAddress(query: String): Boolean {
        val words = query.trim().split(Regex("""[\s,]+""")).filter { it.isNotEmpty() }
        if (words.size < 2) return false
        // "H 34" typed with a space: a one or two letter word and a number read as one house number.
        if (words[0].length <= 2 && words[0].all { it.isLetter() } && words[1].all { it.isDigit() } && words.size >= 3) return true
        if (NUMBER.matches(words[0]) && words[0].any { it.isDigit() }) return true
        return DIGIT_GROUP.findAll(query).count() >= 2
    }

    /**
     * [hits] (best first) for [query], with the address entries limited
     * unless it is an address query, cut to [limit].
     */
    fun arrange(hits: List<PlaceHit>, query: String, limit: Int): List<PlaceHit> {
        if (hits.none { it.kind == KIND }) return hits.take(limit)
        if (looksLikeAddress(query)) return hits.take(limit)
        var addresses = 0
        val out = ArrayList<PlaceHit>(limit)
        for (h in hits) {
            if (h.kind == KIND && ++addresses > MAX_WITHOUT_ADDRESS_QUERY) continue
            out.add(h)
            if (out.size == limit) break
        }
        return out
    }
}
