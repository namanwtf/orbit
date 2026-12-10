package org.orbitmaps.app.search.categories

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.geo.LngLat

/** The map's view when the camera last came to rest: its bounds (west may exceed east across the antimeridian) and centre. */
data class ViewBox(val west: Double, val south: Double, val east: Double, val north: Double, val center: LngLat)

/** What the category pins show: one category at a time, its places in the view, and the honest empty states. */
data class PinsUi(
    /** The chip whose pins are on the map; null when none is. */
    val category: SearchCategory? = null,
    /** The first answer for this chip is not in yet (the region's places may still be read). */
    val loading: Boolean = false,
    /** The pins: up to [CategoryPlaces.VIEW_LIMIT], nearest to the view's centre first. */
    val places: List<CategoryPlace> = emptyList(),
    /** How many places of [category] the view holds in all (more than [places] when capped). */
    val total: Int = 0,
    /** This region's pack has no data for [category]. */
    val unavailable: Boolean = false,
    /** No downloaded region. */
    val noData: Boolean = false,
) {
    val active: Boolean get() = category != null
}

/**
 * The category chips on the browse map: a tap shows that category's places
 * as pins on the map for the area in view, without opening a list; the same
 * chip again clears them, another chip replaces them.
 *
 * Battery first: nothing is built until the first tap (the region's
 * [CategoryPlaces] are built then, shared with the nearby list), and a query
 * runs only when the chip is tapped and when the camera comes to rest
 * ([onView], from the map's camera-idle callback, debounced by [debounceMs]),
 * never per frame and never on a GPS fix. Each query visits only the grid
 * cells under the view and keeps at most [CategoryPlaces.VIEW_LIMIT] pins.
 *
 * On the first answer after a tap, when the view holds none but some lie
 * within [FIT_RADIUS_M] of its centre, [fits] asks the map once to show the
 * centre and the nearest [FIT_COUNT]; otherwise the camera is never moved.
 *
 * @param places the active region's places, built on first use (null without a region).
 */
class CategoryPins(
    private val scope: CoroutineScope,
    private val places: suspend () -> CategoryPlaces?,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    private val debounceMs: Long = DEBOUNCE_MS,
) {
    private val _ui = MutableStateFlow(PinsUi())
    val ui: StateFlow<PinsUi> = _ui.asStateFlow()

    private val _fits = MutableSharedFlow<List<LngLat>>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Points the map should show (the view's centre and the nearest pins), once after a tap that found none in view. */
    val fits: SharedFlow<List<LngLat>> = _fits.asSharedFlow()

    private var view: ViewBox? = null
    private var job: Job? = null
    /** The next answer is the first for the chip just tapped (it may fit the camera). */
    private var firstAnswer = false

    /** A chip: shows its pins, or clears them when it is the chip already shown. */
    fun tap(category: SearchCategory) {
        if (_ui.value.category == category) {
            clear()
            return
        }
        job?.cancel()
        firstAnswer = true
        _ui.value = PinsUi(category = category, loading = true)
        query(category, wait = false)
    }

    /** No pins (Back, a query typed in the search box, a route or a trip started). */
    fun clear() {
        job?.cancel()
        job = null
        firstAnswer = false
        if (_ui.value != PinsUi()) _ui.value = PinsUi()
    }

    /** The camera came to rest on [v]: the pins follow the view (debounced), when a chip is on. */
    fun onView(v: ViewBox) {
        view = v
        val cat = _ui.value.category ?: return
        job?.cancel()
        query(cat, wait = true)
    }

    /**
     * The place a tapped pin stands for: the pin's [index] in [PinsUi.places]
     * when it is still at [at] (the pins may have changed since they were
     * drawn), else the pin nearest to [at].
     */
    fun placeAt(index: Int, at: LngLat): CategoryPlace? {
        val list = _ui.value.places
        list.getOrNull(index)?.takeIf { same(it.position, at) }?.let { return it }
        return list.minByOrNull { (it.position.lon - at.lon) * (it.position.lon - at.lon) + (it.position.lat - at.lat) * (it.position.lat - at.lat) }
            ?.takeIf { near(it.position, at) }
    }

    private fun query(category: SearchCategory, wait: Boolean) {
        job = scope.launch {
            if (wait && debounceMs > 0) delay(debounceMs)
            val all = places()
            if (_ui.value.category != category) return@launch
            if (all == null) {
                _ui.value = PinsUi(category = category, noData = true)
                return@launch
            }
            if (!all.available(category)) {
                _ui.value = PinsUi(category = category, unavailable = true)
                return@launch
            }
            // No view yet (the map has not come to rest once): the answer waits for it.
            val v = view ?: return@launch
            val found = withContext(worker) { all.inView(category, v.west, v.south, v.east, v.north, v.center) }
            val first = firstAnswer
            firstAnswer = false
            if (_ui.value.category != category) return@launch
            if (first && found.total == 0) {
                val nearest = withContext(worker) { all.nearest(category, v.center, FIT_COUNT, FIT_RADIUS_M) }
                if (nearest.isNotEmpty() && _ui.value.category == category) {
                    // Still loading: the camera's next rest brings the pins.
                    _fits.tryEmit(listOf(v.center) + nearest.map { it.place.position })
                    return@launch
                }
            }
            _ui.value = PinsUi(category = category, places = found.places, total = found.total)
        }
    }

    companion object {
        /** The camera's rest is answered this long after it, so a quick series of drags makes one query. */
        const val DEBOUNCE_MS = 250L

        /** After a tap that finds none in view, the camera may show the nearest this many... */
        const val FIT_COUNT = 3

        /** ...when they are this close to the view's centre (m); otherwise the camera stays. */
        const val FIT_RADIUS_M = 20_000.0

        private fun same(a: LngLat, b: LngLat): Boolean = kotlin.math.abs(a.lon - b.lon) < 1e-6 && kotlin.math.abs(a.lat - b.lat) < 1e-6

        /** Within ~50 m (a pin's position comes back from the map as floats). */
        private fun near(a: LngLat, b: LngLat): Boolean = kotlin.math.abs(a.lon - b.lon) < 5e-4 && kotlin.math.abs(a.lat - b.lat) < 5e-4
    }
}

/** The light line under the chips while pins show (ui/CategoryPinsUi): what the map holds, or why it holds none. */
object CategoryPinsText {
    /** The line for [ui], or null when no chip is on. */
    fun note(ui: PinsUi): String? {
        val cat = ui.category ?: return null
        return when {
            ui.noData -> "Download a region to find ${cat.plural} offline."
            ui.unavailable -> "This region's download has no ${cat.plural} yet. An updated region in Offline regions adds them."
            ui.loading -> "Looking for ${cat.plural}…"
            ui.total == 0 -> "No ${cat.plural} in view — zoom out"
            ui.total == 1 -> "${cat.label}: 1 in view"
            ui.total > ui.places.size -> "${ui.total} ${cat.plural} in view — zoom in to see them all"
            else -> "${ui.total} ${cat.plural} in view"
        }
    }

    /** The chip's action for TalkBack. */
    fun chipAction(category: SearchCategory, shown: Boolean): String =
        if (shown) "Hide ${category.plural} from the map" else "Show ${category.plural} on the map"
}
