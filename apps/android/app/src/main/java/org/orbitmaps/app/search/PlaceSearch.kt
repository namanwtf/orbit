package org.orbitmaps.app.search

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.geo.LngLat
import java.io.File

/**
 * The place indexes of the regions in use and the thread that queries them.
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
 * result is kept until it is pushed out (see below), an updated file of the
 * same region is asked for, or [forget] is called. A load that fails is not
 * kept, so the next request tries again.
 *
 * By default one region is kept: asking for another replaces it. Searching
 * across all downloaded regions (search/AllPacksSearch) keeps several, the
 * most recently used first, up to [maxSlots] regions and [maxBytes] of search
 * files in all (a parsed index takes a few times its file's size in memory);
 * the region just asked for is always kept, whatever the budget.
 *
 * @param scope where loads run; the owner's scope (the view model's), so loads stop with it.
 * @param io the dispatcher that parses the file.
 * @param reader builds the index from the file (tests substitute a slow fake).
 * @param maxSlots how many regions' indexes stay in memory.
 * @param maxBytes the most search-file bytes kept in memory at once (the newest region excepted).
 */
class PlaceSearch(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob()),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val reader: (File) -> PlaceIndex = PlaceIndex::read,
    private val maxSlots: Int = 1,
    private val maxBytes: Long = Long.MAX_VALUE,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val worker = Dispatchers.Default.limitedParallelism(1)

    private class Load(val regionId: String, val key: String, val bytes: Long, val result: CompletableDeferred<PlaceIndex>) {
        var job: Job? = null

        /** Stops the load; whoever still waits for it is cancelled instead of waiting forever. */
        fun cancel() {
            job?.cancel()
            result.cancel()
        }
    }

    private val lock = Any()

    /** Least recently used first. */
    private val held = LinkedHashMap<String, Load>(8, 0.75f, true)

    /** Number of times a file was parsed (tests, and to tell a warm request from a cold one). */
    @Volatile
    var loads = 0
        private set

    private val _loading = MutableStateFlow<Set<String>>(emptySet())

    /**
     * The regions whose index is being read right now (asked for by a search or the search box's
     * focus; nothing else starts a read). Empty again once each read has finished, failed or stopped.
     */
    val loading: StateFlow<Set<String>> = _loading.asStateFlow()

    /** Caller holds [lock]. */
    private fun publishLoading() {
        _loading.value = held.values.filter { !it.result.isCompleted }.mapTo(HashSet()) { it.regionId }
    }

    /** The index of [regionId] if it is already built. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun cached(regionId: String): PlaceIndex? {
        val r = synchronized(lock) { held[regionId] }?.result ?: return null
        return if (r.isCompleted && r.getCompletionExceptionOrNull() == null) r.getCompleted() else null
    }

    /**
     * The index of [regionId], built from [file] on first use (null when the
     * region has no search file). Cancelling the caller does not cancel the load.
     */
    suspend fun index(regionId: String, file: () -> File?): PlaceIndex? {
        // File checks off the caller's (main) thread: this runs on every keystroke.
        val (f, key, bytes) = kotlinx.coroutines.withContext(io) {
            val f = file() ?: return@withContext null
            // A pack update replaces the file: size and time tell a new file from the one loaded.
            val size = f.length()
            // The memory budget counts the index's own size, also when it is kept compressed.
            val content = if (size > 0) org.orbitmaps.app.packs.PackFiles.contentLength(f) else size
            Triple(f, "${f.absolutePath}:$size:${f.lastModified()}", content)
        } ?: return null
        val l = synchronized(lock) {
            held[regionId]?.takeIf { it.key == key } ?: start(regionId, key, bytes, f)
        }
        return l.result.await()
    }

    /** Caller holds [lock]. Starts a load of [regionId] (a new region or a new file), pushing out the least recently used ones over the budget. */
    private fun start(regionId: String, key: String, bytes: Long, file: File): Load {
        held.remove(regionId)?.cancel()
        val l = Load(regionId, key, bytes, CompletableDeferred())
        held[regionId] = l
        loads++
        var total = held.values.sumOf { it.bytes }
        val lru = held.values.iterator()
        while (lru.hasNext() && held.size > 1 && (held.size > maxSlots || total > maxBytes)) {
            val eldest = lru.next()
            if (eldest === l) break
            total -= eldest.bytes
            lru.remove()
            eldest.cancel()
        }
        l.job = scope.launch(io) {
            try {
                l.result.complete(reader(file))
            } catch (e: Throwable) {
                synchronized(lock) { if (held[regionId] === l) held.remove(regionId) }
                l.result.completeExceptionally(e)
            }
        }.also { job ->
            // Cancelled before it ran (owner scope gone): release the waiters too.
            job.invokeOnCompletion {
                if (!l.result.isCompleted) l.result.cancel()
                synchronized(lock) { publishLoading() }
            }
        }
        publishLoading()
        return l
    }

    fun forget(regionId: String) {
        synchronized(lock) { held.remove(regionId) }?.cancel()
        synchronized(lock) { publishLoading() }
    }

    /** The regions whose index is built or being built. */
    fun resident(): Set<String> = synchronized(lock) { held.keys.toSet() }

    suspend fun search(index: PlaceIndex, query: String, near: LngLat?, limit: Int = 8): List<PlaceHit> =
        withContext(worker) { index.search(query, near, limit) }
}
