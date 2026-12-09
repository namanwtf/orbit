package org.orbitmaps.app.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind
import java.io.File

/** A downloaded region whose place index can be searched. [bytes] is its search file's size. */
class SearchPack(val id: String, val bbox: List<Double>, val bytes: Long, val file: () -> File?)

/**
 * Searches the place indexes of every downloaded region at once and merges the
 * hits, so a place in the next city or country is found without switching the
 * active region.
 *
 * Memory and battery: an index is read the first time its region is searched
 * and then kept by [PlaceSearch] (least recently used out) within a budget of
 * [SLOTS] regions and [BUDGET_BYTES] of search files; [PackOrder.select]
 * picks which regions to ask, nearest to where the user is looking first, so
 * the budget goes to the regions that matter and queries never make the
 * indexes push each other out. A region that does not fit is not searched
 * until the map or the user is closer to it than to the others. Nothing is
 * read in the background: only a search (or the search box getting focus) reads
 * an index.
 *
 * The nearest region is always waited for. The other regions' indexes that are
 * still being read are waited for [OTHER_WAIT_MS] at most: their hits join the
 * next keystroke's list instead of delaying this one (the read goes on).
 *
 * @param packs the shared per-region index cache.
 */
class AllPacksSearch(
    private val packs: PlaceSearch,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val otherWaitMs: Long = OTHER_WAIT_MS,
    private val slots: Int = SLOTS,
    private val budgetBytes: Long = BUDGET_BYTES,
) {
    /** Hits of [query] across [regions], best first (relevance, then nearness to [origin]), places on a border once. */
    suspend fun search(regions: List<SearchPack>, query: String, origin: LngLat?, limit: Int = 8): List<PlaceHit> {
        if (regions.isEmpty()) return emptyList()
        val chosen = PackOrder.select(regions.map { PackOrder.Candidate(it.id, it.bbox, it.bytes) }, origin, slots, budgetBytes)
        val byId = regions.associateBy { it.id }
        val lists = coroutineScope {
            chosen.mapIndexed { rank, id ->
                async {
                    val pack = byId.getValue(id)
                    val idx = indexOf(pack, wait = rank > 0 && packs.cached(id) == null)
                    idx?.let { packs.search(it, query, origin, limit) } ?: emptyList()
                }
            }.awaitAll()
        }
        return HitMerge.merge(lists, limit)
    }

    /**
     * Reads the indexes a search near [origin] would ask (the same choice as [search]), nearest first,
     * and returns when they are built: a query run after this is answered from all of them. A broken
     * file is skipped. For a search that must not be answered from indexes still loading (a map link
     * opened on a cold start).
     */
    suspend fun warm(regions: List<SearchPack>, origin: LngLat?) {
        if (regions.isEmpty()) return
        val byId = regions.associateBy { it.id }
        for (id in PackOrder.select(regions.map { PackOrder.Candidate(it.id, it.bbox, it.bytes) }, origin, slots, budgetBytes)) {
            val pack = byId.getValue(id)
            indexOf(pack, wait = false)
        }
    }

    /**
     * The indexes of the regions within [withinM] of [origin] (the same choice and budget as [search]),
     * nearest first, broken files skipped. With [loadedOnly] only those already in memory are given and
     * nothing is read (the place card asks this way); otherwise they are read and waited for.
     */
    suspend fun indexesNear(regions: List<SearchPack>, origin: LngLat, withinM: Double, loadedOnly: Boolean): List<PlaceIndex> {
        val near = regions.filter { PackOrder.distanceM(it.bbox, origin) <= withinM }
        if (near.isEmpty()) return emptyList()
        val byId = near.associateBy { it.id }
        return PackOrder.select(near.map { PackOrder.Candidate(it.id, it.bbox, it.bytes) }, origin, slots, budgetBytes).mapNotNull { id ->
            if (loadedOnly) packs.cached(id) else indexOf(byId.getValue(id), wait = false)
        }
    }

    /** The index of [pack]: the nearest one is waited for, a later one only for [otherWaitMs] while it loads. A broken file counts as no hits. */
    private suspend fun indexOf(pack: SearchPack, wait: Boolean): PlaceIndex? =
        try {
            if (wait) withTimeoutOrNull(otherWaitMs) { packs.index(pack.id, pack.file) } else packs.index(pack.id, pack.file)
        } catch (e: CancellationException) {
            // The caller (the next keystroke) cancelled us, or a load was pushed out of the cache: only the first stops.
            currentCoroutineContext().ensureActive()
            null
        } catch (e: Exception) {
            null
        }

    /** The regions of [installed] with a search file, sized off the main thread. */
    suspend fun packsOf(installed: List<InstalledRegion>): List<SearchPack> = withContext(io) {
        installed.mapNotNull { r ->
            r.file(PackKind.SEARCH)?.let { f -> SearchPack(r.pack.id, r.pack.bbox, org.orbitmaps.app.packs.PackFiles.contentLength(f)) { r.file(PackKind.SEARCH) } }
        }
    }

    companion object {
        /** Regions kept in memory at once. */
        const val SLOTS = 4

        /**
         * Search-file bytes kept in memory at once besides the nearest region (always held).
         * A parsed index takes a few times its file size and budget phones have small heaps,
         * so this stays modest; regions beyond it are searched when the map moves near them.
         */
        const val BUDGET_BYTES = 12L * 1024 * 1024

        /** How long a keystroke waits for a region other than the nearest to finish loading. */
        const val OTHER_WAIT_MS = 1_500L
    }
}

/** Which regions to search, and in which order. Pure. */
object PackOrder {
    class Candidate(val id: String, val bbox: List<Double>, val bytes: Long)

    /**
     * Up to [slots] region ids whose search files fit [budgetBytes] together, nearest to [origin] first
     * (0 m inside a region's box; among boxes that hold the point, the smaller box first: a city inside a
     * country pack). The nearest region is always included, whatever its size. Without an [origin] the list
     * order stands (the caller puts the active region first).
     */
    fun select(candidates: List<Candidate>, origin: LngLat?, slots: Int, budgetBytes: Long): List<String> {
        if (candidates.isEmpty() || slots <= 0) return emptyList()
        val ordered = if (origin == null) candidates else candidates.sortedWith(
            compareBy<Candidate>({ distanceM(it.bbox, origin) }, { area(it.bbox) }),
        )
        val out = ArrayList<String>()
        var total = 0L
        for (c in ordered) {
            if (out.size >= slots) break
            if (out.isNotEmpty() && total + c.bytes > budgetBytes) continue
            out += c.id
            total += c.bytes
        }
        return out
    }

    /** Metres from [p] to the box (west, south, east, north), 0 inside. */
    fun distanceM(bbox: List<Double>, p: LngLat): Double {
        if (bbox.size != 4) return Double.MAX_VALUE
        val lon = p.lon.coerceIn(bbox[0], bbox[2])
        val lat = p.lat.coerceIn(bbox[1], bbox[3])
        if (lon == p.lon && lat == p.lat) return 0.0
        return haversine(p, LngLat(lon, lat))
    }

    private fun area(bbox: List<Double>): Double = if (bbox.size != 4) Double.MAX_VALUE else (bbox[2] - bbox[0]) * (bbox[3] - bbox[1])
}

/** Merges the hits of several indexes into one list. Pure. */
object HitMerge {
    /** Two hits of the same name and kind this close are one place (a place on the border of two regions is in both). */
    const val SAME_PLACE_M = 100.0

    /**
     * The best [limit] hits of [lists] by [PlaceHit.score] (equal scores: nearer first), each place once. Of two
     * copies of a place the better-scored stays, and it takes the other's details when it has none.
     */
    fun merge(lists: List<List<PlaceHit>>, limit: Int): List<PlaceHit> {
        val nonEmpty = lists.filter { it.isNotEmpty() }
        if (nonEmpty.size <= 1) return nonEmpty.firstOrNull()?.take(limit) ?: emptyList()
        val all = nonEmpty.flatten().sortedWith(compareByDescending<PlaceHit> { it.score }.thenBy { it.distanceM.takeUnless { d -> d.isNaN() } ?: Double.MAX_VALUE })
        val out = ArrayList<PlaceHit>(limit)
        for (h in all) {
            val dup = out.indexOfFirst { same(it, h) }
            if (dup >= 0) {
                if (out[dup].details == null && h.details != null) out[dup] = out[dup].copy(details = h.details)
                continue
            }
            out.add(h)
        }
        return out.take(limit)
    }

    private fun same(a: PlaceHit, b: PlaceHit): Boolean =
        a.kind == b.kind && a.name.equals(b.name, ignoreCase = true) &&
            haversine(LngLat(a.lon, a.lat), LngLat(b.lon, b.lat)) < SAME_PLACE_M
}
