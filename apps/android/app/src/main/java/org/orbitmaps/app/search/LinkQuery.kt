package org.orbitmaps.app.search

/**
 * Remembers a search that another app started: a `geo:0,0?q=…` link or a
 * line of shared text (pure, unit-tested). Text another app hands over never
 * goes online by itself: its query is answered on the phone, and online
 * search is only offered ("Search online", one tap) even where a typed query
 * would go online as the user types ([OnlineSearchPolicy]).
 *
 * The mark lasts while that same query is on screen (asked again when a
 * region finishes reading, or after Private mode changes). The first other
 * query, typed or cleared, ends it, and typed queries behave as before.
 */
class LinkQuery {
    private var query: String? = null

    /** A link or shared text is about to search for [q]. */
    fun opened(q: String) {
        query = q
    }

    /** Whether [q], about to be searched, came from a link; any other query ends the mark. */
    fun fromLink(q: String): Boolean {
        if (q != query) query = null
        return query != null
    }
}
