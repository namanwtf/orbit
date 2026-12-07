package org.orbitmaps.app.search

/**
 * What the search list says while a region's place index is still being read
 * (the first search in a big region can take a few seconds on a slow phone),
 * and when a query is asked again once a read has finished. Pure.
 *
 * Nothing here starts a read: indexes are read only for a search or when the
 * search box gets focus (search/AllPacksSearch). This only names the read in
 * progress and re-asks the query on screen when one ends.
 */
object SearchReading {
    /**
     * The name of the region a search waits for: the first of [regions] (id to name, in the order
     * searches ask them, the active region first) whose index is [loading], or null when none is.
     */
    fun region(loading: Set<String>, regions: List<Pair<String, String>>): String? =
        if (loading.isEmpty()) null else regions.firstOrNull { it.first in loading }?.second?.takeIf { it.isNotBlank() }

    /** The plain line in place of an empty list. */
    fun line(region: String): String = "Reading places in $region…"

    /**
     * Whether the list shows [line] for [region]: a query is on screen ([query] long enough to be
     * searched), the phone has not answered it yet ([searching]) and nothing is listed meanwhile.
     */
    fun shown(query: String, searching: Boolean, hasResults: Boolean, region: String?): Boolean =
        region != null && searching && !hasResults && PlaceIndex.normalize(query).length >= PlaceIndex.MIN_QUERY

    /**
     * Whether the query on screen is asked again because a region's index finished reading: it was
     * answered ([searching] is over) while a region in [readingWhenAnswered] was still being read
     * (a region other than the nearest is waited for only briefly), and that read is over now
     * (not in [readingNow]). Not while online hits are, or are about to be, in the list
     * ([onlineInList]): those are not fetched again without a tap.
     */
    fun askAgain(
        query: String,
        searching: Boolean,
        onlineInList: Boolean,
        readingWhenAnswered: Set<String>,
        readingNow: Set<String>,
    ): Boolean =
        !searching && !onlineInList && PlaceIndex.normalize(query).length >= PlaceIndex.MIN_QUERY &&
            readingWhenAnswered.any { it !in readingNow }
}
