package org.orbitmaps.app.search

/**
 * The muted second line of a search result row, assembled Amap-style:
 * what the place is, then where/which name matched, then how far. Pure, so the
 * exact wording is unit-tested; the composable (ui/SearchResults) supplies the
 * already-resolved kind label and formatted distance.
 *
 * Online hits lead with "Online" (the honest mark that the hit came from the
 * search server) and give the distance before where the place is, so a long
 * "district, city, state, country" never cuts the distance off the line (a
 * match in another country says so at a glance); offline hits lead with the
 * kind and may add the alternative name that matched and the place's own
 * detail. Blank parts are dropped, so a
 * bare place with no kind or distance still gets a sensible (possibly empty)
 * line.
 */
fun searchResultSubtitle(
    online: Boolean,
    kindLabel: String?,
    matchedName: String?,
    detail: String?,
    distance: String?,
): String {
    fun clean(s: String?): String? = s?.trim()?.ifBlank { null }
    val parts = if (online) {
        listOfNotNull("Online", clean(kindLabel), clean(distance), clean(detail))
    } else {
        listOfNotNull(clean(kindLabel), clean(matchedName), clean(detail), clean(distance))
    }
    return parts.joinToString(" · ")
}
