package org.orbitmaps.app.search

import kotlinx.coroutines.withTimeoutOrNull

/**
 * A search that arrives before the app can answer it: a `geo:0,0?q=Vondelpark`
 * link that starts Orbit. The query waits until [run]'s `ready` step (the
 * active region known, its place indexes read) has finished, so it is not
 * answered from indexes still loading ("No matches offline" for a place that
 * is there), and runs then, unless the user typed something else meanwhile.
 */
object SearchWhenReady {
    /**
     * Waits for [ready] (at most [timeoutMs]; after that the search runs anyway with what there is),
     * then calls [search] with [query] if [current] still holds it. Returns whether it ran.
     */
    suspend fun run(query: String, timeoutMs: Long, current: () -> String, ready: suspend () -> Unit, search: (String) -> Unit): Boolean {
        withTimeoutOrNull(timeoutMs) { ready() }
        if (current() != query) return false
        search(query)
        return true
    }

    /** Re-ask an unanswered query when the downloaded regions change (one finished reading or downloading). */
    fun rerun(query: String, answered: Boolean): Boolean = query.isNotBlank() && !answered
}
