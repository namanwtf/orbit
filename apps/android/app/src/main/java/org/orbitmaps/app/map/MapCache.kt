package org.orbitmaps.app.map

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.storage.FileSource
import org.orbitmaps.app.packs.PackDownloads
import java.io.File
import kotlin.coroutines.resume

/**
 * Settings › Privacy › Clear map cache: removes the online map pieces
 * (tiles, TileJSON, label glyphs) MapLibre keeps in its cache database
 * (`mbgl-offline.db` in the app's private storage), which show which areas
 * you looked at. That is the app's only HTTP cache: its own HTTP client
 * (AppHttp) keeps none.
 *
 * Not touched: downloaded regions (their own files, read straight from disk,
 * never kept in this database), saved places, tracks, the trip diary and
 * settings. MapLibre's "ambient cache" is everything in the database that is
 * not part of a MapLibre offline region (Orbit makes none), so
 * [OfflineManager.clearAmbientCache] empties it, and
 * [OfflineManager.packDatabase] then gives the space back to the phone.
 */
object MapCache {
    const val DATABASE = "mbgl-offline.db"

    /** The cache database and the SQLite side files next to it. */
    fun files(dir: File): List<File> = listOf("", "-journal", "-wal", "-shm").map { File(dir, DATABASE + it) }

    /** Bytes the cache takes in [dir] now. */
    fun size(dir: File): Long = files(dir).filter { it.isFile }.sumOf { it.length() }

    /** What the row says after a clear that went from [before] to [after] bytes. */
    fun result(before: Long, after: Long): String {
        val freed = before - after
        return if (freed >= 1_000) "Cleared. ${PackDownloads.formatSize(freed)} freed." else "Cleared."
    }

    /** Shown when MapLibre reports an error. */
    const val FAILED = "Could not clear the map cache. Try again."

    /** Clears the cache and returns [result]'s text, or [FAILED]. Call from the main thread. */
    suspend fun clear(context: Context): String {
        val app = context.applicationContext
        val dir = withContext(Dispatchers.IO) { File(FileSource.getResourcesCachePath(app)) }
        val before = withContext(Dispatchers.IO) { size(dir) }
        val manager = OfflineManager.getInstance(app)
        if (!await { manager.clearAmbientCache(it) }) return FAILED
        // Gives the freed pages back; a failure here leaves a cleared but unshrunk file.
        await { manager.packDatabase(it) }
        val after = withContext(Dispatchers.IO) { size(dir) }
        return result(before, after)
    }

    private suspend fun await(call: (OfflineManager.FileSourceCallback) -> Unit): Boolean =
        suspendCancellableCoroutine { cont ->
            call(object : OfflineManager.FileSourceCallback {
                override fun onSuccess() {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onError(message: String) {
                    if (cont.isActive) cont.resume(false)
                }
            })
        }
}
