package org.orbitmaps.app.search

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
 * needed. The index is built once per region and kept until the region changes.
 */
class PlaceSearch {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val worker = Dispatchers.Default.limitedParallelism(1)
    private val loadLock = Mutex()

    @Volatile
    private var loaded: Pair<String, PlaceIndex>? = null

    /** The index of [regionId] if it is already built. */
    fun cached(regionId: String): PlaceIndex? = loaded?.takeIf { it.first == regionId }?.second

    /** The index of [regionId], built from [file] on first use (null when the region has no search file). */
    suspend fun index(regionId: String, file: () -> File?): PlaceIndex? {
        cached(regionId)?.let { return it }
        return loadLock.withLock {
            cached(regionId) ?: run {
                val f = file() ?: return@withLock null
                val idx = withContext(Dispatchers.IO) { PlaceIndex.read(f) }
                loaded = regionId to idx
                idx
            }
        }
    }

    fun forget(regionId: String) {
        if (loaded?.first == regionId) loaded = null
    }

    suspend fun search(index: PlaceIndex, query: String, near: LngLat?, limit: Int = 8): List<PlaceHit> =
        withContext(worker) { index.search(query, near, limit) }
}
