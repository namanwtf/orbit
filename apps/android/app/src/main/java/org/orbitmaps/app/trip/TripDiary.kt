package org.orbitmaps.app.trip

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.nav.TravelMode
import java.io.File
import java.util.UUID

/**
 * The trip diary: one JSON record per line in a file in the app's private
 * storage (`files/trips/trips.jsonl`). A finished trip is appended (one small
 * write); deleting rewrites the file through a temporary file. Nothing is
 * synced, backed up or sent; the diary leaves the phone only when the user
 * exports it. Damaged lines are skipped on reading.
 *
 * The list shown is what is on disk: a write that fails leaves both as they
 * were (a deleted trip that could not be removed from the file stays listed,
 * rather than coming back at the next start).
 */
class TripDiary(
    private val scope: CoroutineScope,
    private val file: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val state = MutableStateFlow<List<TripRecord>>(emptyList())

    /** Trips, newest first. */
    val trips: StateFlow<List<TripRecord>> = state.asStateFlow()

    private val lock = Mutex()
    private val loaded: Job = scope.launch(io) {
        lock.withLock {
            val text = runCatching { if (file.exists()) file.readText(Charsets.UTF_8) else "" }.getOrDefault("")
            val all = TripLog.parse(text)
            val rotated = TripLog.rotate(all)
            // The file not rewritten: it still holds them all.
            state.value = (if (rotated == all || rewrite(rotated)) rotated else all).reversed()
        }
    }

    /** Adds a finished trip; the diary is rotated when it grows past its caps. */
    fun add(record: TripRecord) {
        scope.launch(io) {
            loaded.join()
            lock.withLock {
                val all = state.value.reversed() + record
                val rotated = TripLog.rotate(all)
                // Rotation not written: the trip is still appended (the next start rotates).
                val kept = when {
                    rotated != all && rewrite(rotated) -> rotated
                    append(record) -> all
                    else -> null
                }
                if (kept != null) state.value = kept.reversed()
            }
        }
    }

    fun delete(id: String) {
        scope.launch(io) {
            loaded.join()
            lock.withLock {
                val left = state.value.filter { it.id != id }.reversed()
                if (rewrite(left)) state.value = left.reversed()
            }
        }
    }

    fun clear() {
        scope.launch(io) {
            loaded.join()
            lock.withLock {
                if (!file.exists() || file.delete()) state.value = emptyList()
            }
        }
    }

    /** A new record id. */
    fun nextId(): String = newId()

    /**
     * One record at the end of the file. A last line left without its line end (the app stopped
     * mid-write) is ended first, so the new record is a line of its own and is read back.
     */
    private fun append(record: TripRecord): Boolean = runCatching {
        file.parentFile?.mkdirs()
        val torn = file.length() > 0 && java.io.RandomAccessFile(file, "r").use { f -> f.seek(f.length() - 1); f.read() } != '\n'.code
        file.appendText((if (torn) "\n" else "") + TripLog.encode(record) + "\n", Charsets.UTF_8)
    }.isSuccess

    /**
     * The whole diary written to a temporary file, then moved over the old one in one step; false when
     * that failed (the old file is never deleted first, and the temporary one is cleaned up).
     */
    private fun rewrite(oldestFirst: List<TripRecord>): Boolean {
        val tmp = File(file.parentFile, file.name + ".tmp")
        return runCatching {
            file.parentFile?.mkdirs()
            tmp.writeText(oldestFirst.joinToString("") { TripLog.encode(it) + "\n" }, Charsets.UTF_8)
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }.onFailure { runCatching { if (tmp.isFile) tmp.delete() } }.isSuccess
    }
}

/**
 * Watches one trip and writes it to the [TripDiary] when it ends. The view
 * model (or [TripKeeper], for a trip no screen follows) calls [begin], [onFix]
 * and [end] at the moments it already has;
 * there is no timer and no extra location request. The route line is only
 * collected when the user chose to keep trip routes.
 */
class TripLogger(
    private val diary: TripDiary,
    private val enabled: () -> Boolean,
    private val privateMode: () -> Boolean,
    private val keepRoutes: () -> Boolean,
    private val vehicle: () -> Vehicle,
    private val symbol: () -> String,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private var startMs = 0L
    private var from = ""
    private var to = ""
    private var written = false

    /** Private mode was on at some moment of this trip: it is never written. */
    private var privateSeen = false
    private val line = ArrayList<LngLat>()
    private var lastKept: LngLat? = null

    /** A new trip starts (not "Go there instead", which calls [changeDestination]). */
    fun begin(from: String, to: String) {
        startMs = clockMs()
        this.from = from
        this.to = to
        written = false
        privateSeen = privateMode()
        line.clear()
        lastKept = null
    }

    /** Private mode was turned on: the trip under way stays out of the diary, even if it is turned off before the end. */
    fun markPrivate() {
        if (startMs == 0L || written) return
        privateSeen = true
        line.clear()
        lastKept = null
    }

    fun changeDestination(to: String) {
        this.to = to
    }

    /** A position during the trip: kept for the route line only when asked for, at most every [MIN_STEP_M] metres. */
    fun onFix(p: LngLat, simulating: Boolean) {
        if (startMs == 0L || written) return
        if (privateMode()) markPrivate()
        if (simulating || privateSeen || !keepRoutes()) return
        val last = lastKept
        if (last != null && haversine(last, p) < MIN_STEP_M) return
        line.add(p)
        lastKept = p
        // A very long trip: halve the points instead of growing without bound.
        if (line.size > MAX_RAW_POINTS) {
            val thin = line.filterIndexed { i, _ -> i % 2 == 0 || i == line.size - 1 }
            line.clear()
            line.addAll(thin)
        }
    }

    /** The trip ended (called again for the same trip: written once). */
    fun end(mode: TravelMode, simulating: Boolean, drivenM: Double, durationS: Double) {
        if (written || startMs == 0L) return
        if (!DiaryPolicy.shouldRecord(enabled(), privateSeen || privateMode(), simulating, drivenM)) return
        written = true
        val v = vehicle()
        val cost = FuelCost.cost(drivenM, v, mode)
        val route = if (keepRoutes() && line.size >= 2) TripLog.simplify(line.toList()) else null
        val end = clockMs()
        diary.add(
            TripRecord(
                id = diary.nextId(),
                startMs = startMs,
                endMs = end,
                from = from,
                to = to,
                distanceM = drivenM,
                durationS = durationS,
                mode = mode.name,
                cost = cost,
                symbol = if (cost != null) symbol() else "",
                line = route,
            ),
        )
        line.clear()
    }

    private companion object {
        const val MIN_STEP_M = 25.0
        const val MAX_RAW_POINTS = 4000
    }
}
