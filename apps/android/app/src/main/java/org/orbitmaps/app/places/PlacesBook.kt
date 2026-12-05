package org.orbitmaps.app.places

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.Place
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.search.PinDescription
import java.io.File
import java.util.UUID

/**
 * The place card shown over the map. With [fly] the camera moves to the place
 * (at [zoom] when the link suggested one); [serial] changes each time a card
 * opens, so the camera reacts to the same place opened twice.
 */
data class PlaceCard(val place: Place, val fly: Boolean, val serial: Long, val zoom: Double? = null)

/**
 * Saved places, recents and the open place card, for the view model.
 *
 * The file is read once on the IO dispatcher; edits made before it is read
 * wait for it, so an early tap can never overwrite the file with an empty
 * list. Every change is written by one collector in order (a StateFlow
 * conflates: when edits come faster than the disk, only the latest is
 * written). No network, no cloud: see [PlacesStore].
 */
class PlacesBook(
    private val scope: CoroutineScope,
    dir: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val store = PlacesStore(dir)
    private val ready = CompletableDeferred<Unit>()
    private val state = MutableStateFlow(PlacesData())
    val data: StateFlow<PlacesData> = state.asStateFlow()

    private val _recovery = MutableStateFlow(PlacesRecovery.NONE)
    /** Set when the file was found damaged at start (for a one-time notice). */
    val recovery: StateFlow<PlacesRecovery> = _recovery.asStateFlow()

    private val _card = MutableStateFlow<PlaceCard?>(null)
    val card: StateFlow<PlaceCard?> = _card.asStateFlow()

    private val _page = MutableStateFlow(false)
    /** The Saved places page is open. */
    val page: StateFlow<Boolean> = _page.asStateFlow()

    private var serial = 0L

    init {
        scope.launch {
            val loaded = withContext(io) { store.load() }
            state.value = loaded.data
            _recovery.value = loaded.recovery
            ready.complete(Unit)
            var written = loaded.data
            state.collect { d ->
                if (d != written) {
                    withContext(io) { runCatching { store.write(d) } }
                    written = d
                }
            }
        }
    }

    /** Suspends until the file has been read (for tests and callers that need the stored state). */
    suspend fun awaitLoaded() = ready.await()

    private fun edit(change: (PlacesData) -> PlacesData) {
        if (ready.isCompleted) {
            state.update(change)
        } else {
            scope.launch {
                ready.await()
                state.update(change)
            }
        }
    }

    // ---- Card and page ---------------------------------------------------------

    fun show(place: Place, fly: Boolean, zoom: Double? = null) {
        _card.value = PlaceCard(place, fly, ++serial, zoom)
    }

    fun close() {
        _card.value = null
    }

    /**
     * Gives the open dropped-pin card [serial] a description for its title
     * ("Near Max Hospital, Sector 29, Gurgaon"), unless it was closed, replaced
     * or renamed meanwhile. The camera does not move: [PlaceCard.serial] stays.
     */
    fun retitleDroppedPin(serial: Long, title: String) {
        _card.update { c ->
            if (c != null && c.serial == serial && c.place.name == PinDescription.DEFAULT_TITLE) c.copy(place = c.place.copy(name = title)) else c
        }
    }

    fun openPage() {
        _page.value = true
    }

    fun closePage() {
        _page.value = false
    }

    // ---- Edits ----------------------------------------------------------------

    fun save(place: Place, role: PlaceRole) = edit {
        Places.save(it, place.name, place.kind, place.position, role, clock()) { UUID.randomUUID().toString() }
    }

    fun remove(id: String) = edit { Places.remove(it, id) }

    fun rename(id: String, name: String) = edit { Places.rename(it, id, name) }

    fun setRole(id: String, role: PlaceRole) = edit { Places.setRole(it, id, role) }

    /** Remembers a destination the user routed to (unless recents are off). */
    fun remember(place: Place) = edit { Places.addRecent(it, place.name, place.kind, place.position, clock()) }

    fun forget(recent: RecentPlace) = edit { Places.removeRecent(it, recent) }

    fun clearRecents() = edit { Places.clearRecents(it) }

    fun setKeepRecents(keep: Boolean) = edit { Places.setKeepRecents(it, keep) }

    fun savedAt(p: LngLat): SavedPlace? = state.value.savedAt(p)
}

fun SavedPlace.toPlace() = Place(name, kind, position)

fun RecentPlace.toPlace() = Place(name, kind, position)
