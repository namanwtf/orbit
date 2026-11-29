package org.orbitmaps.app.search

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.geo.LngLat
import java.io.File

/**
 * The place index of the active region and the thread that queries it.
 *
 * Keystrokes are answered on one background worker (search-core reuses its
 * buffers and is synchronized, so a single thread avoids lock contention when
 * the user types fast); the caller cancels the previous query on each
 * keystroke, so only the latest result is published and no debounce delay is
 * needed.
 *
 * The index is built once per region file, by one load that belongs to this
 * object, not to the keystroke that asked first: a keystroke that is
 * cancelled while the file is being parsed only stops waiting, and the next
 * keystroke waits for the same load instead of starting the parse again. The
 * result is kept until another region (or an updated file of the same region)
 * is asked for, or [forget] is called. A load that fails is not kept, so the
 * next request tries again.
 *
 * @param scope where loads run; the owner's scope (the view model's), so loads stop with it.
 * @param io the dispatcher that parses the file.
 * @param reader builds the index from the file (tests substitute a slow fake).
 */
class PlaceSearch(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob()),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val reader: (File) -> PlaceIndex = PlaceIndex::read,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val worker = Dispatchers.Default.limitedParallelism(1)

    private class Load(val regionId: String, val key: String, val result: CompletableDeferred<PlaceIndex>) {
        var job: Job? = null

        /** Stops the load; whoever still waits for it is cancelled instead of waiting forever. */
        fun cancel() {
            job?.cancel()
            result.cancel()
        }
    }

    private val lock = Any()
    private var load: Load? = null

    /** Number of times a file was parsed (tests, and to tell a warm request from a cold one). */
    @Volatile
    var loads = 0
        private set

    /** The index of [regionId] if it is already built. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun cached(regionId: String): PlaceIndex? {
        val r = synchronized(lock) { load }?.takeIf { it.regionId == regionId }?.result ?: return null
        return if (r.isCompleted && r.getCompletionExceptionOrNull() == null) r.getCompleted() else null
    }

    /**
     * The index of [regionId], built from [file] on first use (null when the
     * region has no search file). Cancelling the caller does not cancel the load.
     */
    suspend fun index(regionId: String, file: () -> File?): PlaceIndex? {
        // File checks off the caller's (main) thread: this runs on every keystroke.
        val (f, key) = kotlinx.coroutines.withContext(io) {
            val f = file() ?: return@withContext null
            // A pack update replaces the file: size and time tell a new file from the one loaded.
            f to "${f.absolutePath}:${f.length()}:${f.lastModified()}"
        } ?: return null
        val l = synchronized(lock) {
            load?.takeIf { it.regionId == regionId && it.key == key } ?: start(regionId, key, f)
        }
        return l.result.await()
    }

    /** Caller holds [lock]. Replaces the current load (another region or file) with a new one. */
    private fun start(regionId: String, key: String, file: File): Load {
        load?.cancel()
        val l = Load(regionId, key, CompletableDeferred())
        load = l
        loads++
        l.job = scope.launch(io) {
            try {
                l.result.complete(reader(file))
            } catch (e: Throwable) {
                synchronized(lock) { if (load === l) load = null }
                l.result.completeExceptionally(e)
            }
        }.also { job ->
            // Cancelled before it ran (owner scope gone): release the waiters too.
            job.invokeOnCompletion { if (!l.result.isCompleted) l.result.cancel() }
        }
        return l
    }

    fun forget(regionId: String) {
        synchronized(lock) {
            val l = load ?: return
            if (l.regionId != regionId) return
            l.cancel()
            load = null
        }
    }

    suspend fun search(index: PlaceIndex, query: String, near: LngLat?, limit: Int = 8): List<PlaceHit> =
        withContext(worker) { index.search(query, near, limit) }
}
