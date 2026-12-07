package org.orbitmaps.app.tracks

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.places.SaveLoop
import java.io.File
import java.util.UUID

/**
 * Tracks, the track shown on the map and the recording in progress, for the
 * view model. Modelled on the saved-places book (places/PlacesBook).
 *
 * The file is read once on the IO dispatcher; edits made before it is read
 * wait for it, so an early action can never overwrite the file with an empty
 * list. Every change is written by one collector in order (a StateFlow
 * conflates). The recording in progress is kept in memory and written to its
 * own file ([RecordingStore]) only at boundaries: after enough new points and
 * time (RecordingStore.shouldWrite), when Orbit leaves the screen ([persistRecording]), on Stop; it is
 * deleted on Save or Discard. A recording found there at start comes back
 * stopped, for the user to continue or save ([restored]). No network, no
 * cloud: see [TracksStore].
 */
class TracksBook(
    private val scope: CoroutineScope,
    dir: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val retryMs: Long = SaveLoop.RETRY_MS,
    private val persistEvery: Int = RecordingStore.EVERY_POINTS,
    private val persistGapMs: Long = RecordingStore.MIN_GAP_MS,
) {
    private val store = TracksStore(dir)
    private val recordingStore = RecordingStore(dir)
    private val ready = CompletableDeferred<Unit>()

    /** The recording as last asked to be on disk (null: no file); written in order by its own save loop. */
    private val persisted = MutableStateFlow<Recording?>(null)
    private val persistFailing = MutableStateFlow(false)
    /** When [persistRecording] last ran ([clock]). */
    private var persistedAt = 0L

    /** The tracks as last written to the file. */
    private val written = MutableStateFlow(TracksData())

    private val _restored = MutableStateFlow(false)
    /** True once a recording Orbit could not finish was read back at start (for a one-time notice). */
    val restored: StateFlow<Boolean> = _restored.asStateFlow()
    private val state = MutableStateFlow(TracksData())
    val data: StateFlow<TracksData> = state.asStateFlow()

    private val _recovery = MutableStateFlow(TracksRecovery.NONE)
    /** Set when the file was found damaged at start (for a one-time notice). */
    val recovery: StateFlow<TracksRecovery> = _recovery.asStateFlow()

    private val _recording = MutableStateFlow<Recording?>(null)
    /** The recording in progress or just stopped; null when none is active. */
    val recording: StateFlow<Recording?> = _recording.asStateFlow()

    private val _shownId = MutableStateFlow<String?>(null)
    /** The id of the track drawn on the map, if any. */
    val shownId: StateFlow<String?> = _shownId.asStateFlow()

    private val _page = MutableStateFlow(false)
    /** The Tracks page is open. */
    val page: StateFlow<Boolean> = _page.asStateFlow()

    private val _saveFailing = MutableStateFlow(false)
    /** True while the latest change could not be written to the phone's storage (it is retried). */
    val saveFailing: StateFlow<Boolean> = _saveFailing.asStateFlow()

    init {
        scope.launch {
            val loaded = withContext(io) { store.load() }
            val pending = withContext(io) { recordingStore.load() }
            state.value = loaded.data
            written.value = loaded.data
            _recovery.value = loaded.recovery
            // Saved just before Orbit closed (the file was not deleted yet): nothing to offer again.
            val offer = pending?.takeUnless { RecordingStore.alreadySaved(it, loaded.data) }
            if (offer != null && _recording.value == null) {
                _recording.value = offer
                _restored.value = true
            }
            // The file follows what is in memory now (a recording started meanwhile replaces a stale one).
            persisted.value = _recording.value
            ready.complete(Unit)
            scope.launch {
                SaveLoop.run(persisted, pending, io, persistFailing, retryMs) { r ->
                    if (r == null) recordingStore.clear() else recordingStore.write(r)
                }
            }
            // A failed write is retried and reported (saveFailing), never taken as written.
            SaveLoop.run(state, loaded.data, io, _saveFailing, retryMs) {
                store.write(it)
                written.value = it
            }
        }
    }

    /** Suspends until the file has been read (for tests and callers that need the stored state). */
    suspend fun awaitLoaded() = ready.await()

    private fun edit(change: (TracksData) -> TracksData) {
        if (ready.isCompleted) {
            state.update(change)
        } else {
            scope.launch {
                ready.await()
                state.update(change)
            }
        }
    }

    // ---- Page & map ------------------------------------------------------------

    fun openPage() { _page.value = true }

    fun closePage() { _page.value = false }

    /** Draw [id] on the map (or clear with null). */
    fun show(id: String?) { _shownId.value = id }

    /** The track currently drawn on the map, resolved against the stored list. */
    fun shownTrack(): Track? = _shownId.value?.let { id -> state.value.tracks.firstOrNull { it.id == id } }

    // ---- Recording -------------------------------------------------------------

    /** Begin a recording (no-op if one is already in progress or stopped). */
    fun startRecording() {
        if (_recording.value?.state == RecordState.RECORDING) return
        _recording.value = Recording(RecordState.RECORDING, clock())
        persistRecording()
    }

    /**
     * A new position for the recording, already thinned by [TrackFilter]. A
     * no-op unless a recording is actively capturing, so the collector that
     * forwards every fix costs nothing when not recording. After enough new
     * points and time (RecordingStore.shouldWrite), the recording is written to disk.
     */
    fun onFix(lat: Double, lon: Double, ele: Double?, timeMs: Long?) {
        val r = _recording.value ?: return
        if (r.state != RecordState.RECORDING) return
        if (!TrackEdits.valid(lat, lon)) return
        val next = _recording.updateAndGet { it?.offer(TrackPoint(lat, lon, ele, timeMs)) } ?: return
        val fresh = next.pointCount - (persisted.value?.pointCount ?: 0)
        if (RecordingStore.shouldWrite(fresh, next.pointCount, clock() - persistedAt, persistEvery, persistGapMs)) persistRecording()
    }

    /** Stop capturing; the points stay, ready to save, continue or discard (and are written to disk). */
    fun stopRecording() {
        _recording.update { it?.stopped() }
        persistRecording()
    }

    /** Capture again into a stopped or restored recording; the first new point starts a new segment. */
    fun resumeRecording() {
        _recording.update { it?.resumed() }
        persistRecording()
    }

    /**
     * Write the recording as it is now (or delete the file when there is none): a boundary such as
     * Orbit leaving the screen. Cheap to call when nothing changed (the save loop skips it).
     */
    fun persistRecording() {
        persistedAt = clock()
        persisted.value = _recording.value
    }

    /** Throw the recording away without saving. */
    fun discardRecording() {
        _recording.value = null
        persistRecording()
    }

    /**
     * Save the recording as a track (needs at least two points to be a line),
     * returns its id, and clears the recording. Returns null when there is
     * nothing worth saving.
     */
    fun saveRecording(name: String): String? {
        val r = _recording.value ?: return null
        if (r.points.size < 2) {
            _recording.value = null
            persistRecording()
            return null
        }
        val id = newId()
        val track = Track(id, TrackEdits.cleanName(name), r.startedAt.takeIf { it > 0 } ?: clock(), r.points)
        edit { TrackEdits.add(it, track) }
        _recording.value = null
        // The recording's file goes only once the tracks file holds the track: Orbit closing in
        // between offers the recording again instead of losing it (and one found saved at the next
        // start is dropped, RecordingStore.alreadySaved).
        scope.launch {
            written.first { d -> d.tracks.any { it.id == id } }
            if (_recording.value == null) persistRecording()
        }
        _shownId.value = id
        return id
    }

    // ---- Edits -----------------------------------------------------------------

    /**
     * Adds imported tracks and shows the first; returns how many were added. A track already
     * saved with the same name and points is not added twice ([TrackEdits.addImported]).
     */
    suspend fun addImported(tracks: List<Track>): Int {
        if (tracks.isEmpty()) return 0
        ready.await()
        var result: TrackEdits.Imported? = null
        state.update { data -> TrackEdits.addImported(data, tracks).also { result = it }.data }
        _shownId.value = result?.shownId ?: tracks.first().id
        _page.value = false
        return result?.added ?: 0
    }

    fun remove(id: String) {
        if (_shownId.value == id) _shownId.value = null
        edit { TrackEdits.remove(it, id) }
    }

    fun rename(id: String, name: String) = edit { TrackEdits.rename(it, id, name) }
}
