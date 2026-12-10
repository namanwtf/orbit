package org.orbitmaps.app.search.categories

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.geo.LngLat

/** Where a nearby search is measured from: the GPS fix ([located]) or the map centre. */
data class SearchOrigin(val position: LngLat, val located: Boolean)

/**
 * The route the along-route search looks ahead on: its line with cumulative
 * metres, how far the car has come ([travelled], in the line's metres; 0 for a
 * route preview), the corridor for the travel mode and whether a trip is on.
 */
class RouteAhead(
    val line: List<LngLat>,
    val cum: DoubleArray,
    val travelled: Double,
    val corridorM: Double,
    val navigating: Boolean,
)

/** Which category list is open. */
enum class CategoryPanel { NONE, NEARBY, ALONG_ROUTE }

data class CategoryUi(
    val panel: CategoryPanel = CategoryPanel.NONE,
    /** The chip picked; null while the along-route panel waits for one. */
    val category: SearchCategory? = null,
    val loading: Boolean = false,
    val nearby: List<NearbyPlace> = emptyList(),
    val along: List<AlongRoutePlace> = emptyList(),
    /** Whether [nearby] was measured from the GPS fix (else from the map centre). */
    val located: Boolean = false,
    /** Whether [along] was measured from the car on a trip (else from the start of a route preview). */
    val alongFromCar: Boolean = false,
    /** The corridor the along-route search used (m), for the empty-list text. */
    val corridorM: Double = CategoryPlaces.DEFAULT_CORRIDOR_M,
    /** This region's pack has no data for [category] (built before the search index carried tags). */
    val unavailable: Boolean = false,
    /** No downloaded region, or no position and no map centre yet. */
    val noData: Boolean = false,
) {
    val open: Boolean get() = panel != CategoryPanel.NONE
}

/**
 * Category search (search/categories), offline: "Fuel nearby" when the
 * search box asks for it ("fuel", "petrol near me"; the chips show their
 * places on the map instead, [CategoryPins]), "Fuel along the route" from the
 * route preview or the navigation screen.
 *
 * Nothing runs until the user opens a list: the region's [CategoryPlaces] are
 * built on the first open (from the place index and the road features the app
 * already reads, no file is read twice) and each query is one pass on
 * [worker]. The along-route list is computed once per tap for the car's
 * position at that moment, never on every fix; tapping the chip again
 * refreshes it.
 *
 * @param places the active region's places, built on first use (null without a region).
 * @param origin where "nearby" is measured from (null when there is no fix and no map yet).
 * @param route the route being navigated or previewed (null when there is none).
 */
class CategorySearch(
    private val scope: CoroutineScope,
    private val places: suspend () -> CategoryPlaces?,
    private val origin: () -> SearchOrigin?,
    private val route: () -> RouteAhead?,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) {
    private val _ui = MutableStateFlow(CategoryUi())
    val ui: StateFlow<CategoryUi> = _ui.asStateFlow()
    private var job: Job? = null

    /** The nearest places of [category] (typed in the search box, see [nearbyFor]). The same category again closes the list. */
    fun nearby(category: SearchCategory) {
        val now = _ui.value
        if (now.panel == CategoryPanel.NEARBY && now.category == category) {
            close()
            return
        }
        job?.cancel()
        _ui.value = CategoryUi(panel = CategoryPanel.NEARBY, category = category, loading = true)
        job = scope.launch {
            val all = places()
            val from = origin()
            if (all == null || from == null) {
                _ui.update { it.copy(loading = false, noData = true) }
                return@launch
            }
            if (!all.available(category)) {
                _ui.update { it.copy(loading = false, unavailable = true, located = from.located) }
                return@launch
            }
            val found = withContext(worker) { all.nearest(category, from.position, NEARBY_LIMIT) }
            _ui.update { if (it.category == category && it.panel == CategoryPanel.NEARBY) it.copy(loading = false, nearby = found, located = from.located) else it }
        }
    }

    /**
     * The search box's text asks for [category] near the user ([CategoryQuery]):
     * its nearby list, kept as it is while the text still asks for the same
     * one (no new query per keystroke); null closes a nearby list.
     */
    fun nearbyFor(category: SearchCategory?) {
        val now = _ui.value
        when {
            category == null -> closeNearby()
            now.panel == CategoryPanel.NEARBY && now.category == category -> Unit
            now.panel == CategoryPanel.ALONG_ROUTE -> Unit
            else -> nearby(category)
        }
    }

    /** "Search along route": the chips, no list yet. */
    fun openAlongRoute() {
        job?.cancel()
        _ui.value = CategoryUi(panel = CategoryPanel.ALONG_ROUTE, corridorM = route()?.corridorM ?: CategoryPlaces.DEFAULT_CORRIDOR_M)
    }

    /** Places of [category] along the route ahead, from where the car is now. */
    fun alongRoute(category: SearchCategory) {
        job?.cancel()
        val ahead = route()
        _ui.value = CategoryUi(
            panel = CategoryPanel.ALONG_ROUTE,
            category = category,
            loading = true,
            alongFromCar = ahead?.navigating == true,
            corridorM = ahead?.corridorM ?: CategoryPlaces.DEFAULT_CORRIDOR_M,
        )
        job = scope.launch {
            val all = places()
            if (all == null || ahead == null) {
                _ui.update { it.copy(loading = false, noData = true) }
                return@launch
            }
            if (!all.available(category)) {
                _ui.update { it.copy(loading = false, unavailable = true) }
                return@launch
            }
            val found = withContext(worker) {
                all.alongRoute(
                    category, ahead.line, ahead.cum, ahead.travelled, ahead.corridorM, ALONG_LIMIT,
                    // While driving, a place the car is passing right now is too late to turn into.
                    minAheadM = if (ahead.navigating) MIN_AHEAD_NAVIGATING_M else 0.0,
                )
            }
            _ui.update { if (it.category == category && it.panel == CategoryPanel.ALONG_ROUTE) it.copy(loading = false, along = found) else it }
        }
    }

    fun close() {
        job?.cancel()
        job = null
        if (_ui.value.open) _ui.value = CategoryUi()
    }

    /** Closes the nearby list (the user typed a query), not an along-route one. */
    fun closeNearby() {
        if (_ui.value.panel == CategoryPanel.NEARBY) close()
    }

    /** Closes the along-route list (the route or the trip ended), not a nearby one. */
    fun closeAlongRoute() {
        if (_ui.value.panel == CategoryPanel.ALONG_ROUTE) close()
    }

    companion object {
        const val NEARBY_LIMIT = 30
        const val ALONG_LIMIT = 20
        const val MIN_AHEAD_NAVIGATING_M = 100.0
    }
}
