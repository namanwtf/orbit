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
/** The open place card. [dropped]: a dropped pin whose title became "Near …" (it is still a spot on the map, not a named place). */
data class PlaceCard(val place: Place, val fly: Boolean, val serial: Long, val zoom: Double? = null, val dropped: Boolean = false)

/** "Parked here" on a place card: for a dropped pin (also once it is titled "Near …") or "My location", not for a named place. */
object ParkedHere {
    const val MY_LOCATION = "My location"

    fun offered(place: Place, dropped: Boolean): Boolean =
        place.kind == null && (dropped || place.name == org.orbitmaps.app.search.PinDescription.DEFAULT_TITLE || place.name == MY_LOCATION)
}

/**
 * Saved places, recents and the open place card, for the view model.
 *
 * The file is read once on the IO dispatcher; edits made before it is read
 * wait for it, so an early tap can never overwrite the file with an empty
 * list. Every change is written by one collector in order (a StateFlow
 * conflates: when edits come faster than the disk, only the latest is
 * written); a write that fails is retried, see [SaveLoop]. No network, no
 * cloud: see [PlacesStore].
 */
class PlacesBook(
    private val scope: CoroutineScope,
    dir: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val retryMs: Long = SaveLoop.RETRY_MS,
    /** Private mode is on: no destination is remembered (like the trip diary and the parked car). */
    private val privateMode: () -> Boolean = { false },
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

    private val _saveFailing = MutableStateFlow(false)
    /** True while the latest change could not be written to the phone's storage (it is retried). */
    val saveFailing: StateFlow<Boolean> = _saveFailing.asStateFlow()

    init {
        scope.launch {
            val loaded = withContext(io) { store.load() }
            state.value = loaded.data
            _recovery.value = loaded.recovery
            ready.complete(Unit)
            // A failed write is retried and reported (saveFailing), never taken as written.
            SaveLoop.run(state, loaded.data, io, _saveFailing, retryMs) { store.write(it) }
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
            if (c != null && c.serial == serial && c.place.name == PinDescription.DEFAULT_TITLE) c.copy(place = c.place.copy(name = title), dropped = true) else c
        }
    }

    /**
     * Gives the open card [serial] the [details] found for it afterwards (a place tapped on the map,
     * looked up in the offline index), unless it was closed or replaced meanwhile. The camera stays.
     */
    fun addDetails(serial: Long, details: PlaceDetails) {
        _card.update { c ->
            if (c != null && c.serial == serial && c.place.details == null) c.copy(place = c.place.copy(details = details)) else c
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

    /** Remembers a destination the user routed to (unless recents are off or Private mode is on). */
    fun remember(place: Place) {
        if (privateMode()) return
        edit { Places.addRecent(it, place.name, place.kind, place.position, clock()) }
    }

    fun forget(recent: RecentPlace) = edit { Places.removeRecent(it, recent) }

    fun clearRecents() = edit { Places.clearRecents(it) }

    fun setKeepRecents(keep: Boolean) = edit { Places.setKeepRecents(it, keep) }

    // ---- Lists and notes -------------------------------------------------------

    /** Creates a list (nothing happens for a blank name or one already in use). */
    fun createList(name: String, color: String? = null) = edit { Places.createList(it, name, color) { UUID.randomUUID().toString() } }

    fun renameList(id: String, name: String) = edit { Places.renameList(it, id, name) }

    fun setListColor(id: String, color: String) = edit { Places.setListColor(it, id, color) }

    fun setListOnMap(id: String, onMap: Boolean) = edit { Places.setListOnMap(it, id, onMap) }

    fun deleteList(id: String) = edit { Places.deleteList(it, id) }

    fun addToList(placeId: String, listId: String) = edit { Places.addToList(it, placeId, listId) }

    fun removeFromList(placeId: String, listId: String) = edit { Places.removeFromList(it, placeId, listId) }

    /** Saves [place] into the list (a new saved place, or one more list for the place already saved there). */
    fun saveToList(place: Place, listId: String) = edit {
        Places.saveToList(it, place.name, place.kind, place.position, listId, clock()) { UUID.randomUUID().toString() }
    }

    /** Creates a list and saves [place] into it in one step. */
    fun saveToNewList(place: Place, listName: String, color: String? = null) = edit { d ->
        val withList = d.listNamed(listName)?.let { d } ?: Places.createList(d, listName, color) { UUID.randomUUID().toString() }
        val list = withList.listNamed(listName) ?: return@edit d
        Places.saveToList(withList, place.name, place.kind, place.position, list.id, clock()) { UUID.randomUUID().toString() }
    }

    fun setNote(id: String, note: String) = edit { Places.setNote(it, id, note) }

    /** An edit that also returns something about what it did (an import's counts): applied once the file is read, written once. */
    suspend fun <T> transact(change: (PlacesData) -> Pair<PlacesData, T>): T {
        ready.await()
        var out: Any? = null
        state.update { val (d, t) = change(it); out = t; d }
        @Suppress("UNCHECKED_CAST")
        return out as T
    }

    /** Any other edit as one change: written once. */
    fun update(change: (PlacesData) -> PlacesData) = edit(change)

    fun savedAt(p: LngLat, name: String? = null): SavedPlace? = state.value.savedAt(p, name)
}

fun SavedPlace.toPlace() = Place(name, kind, position)

fun RecentPlace.toPlace() = Place(name, kind, position)
