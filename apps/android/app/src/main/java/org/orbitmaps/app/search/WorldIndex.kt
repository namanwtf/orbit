package org.orbitmaps.app.search

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.geo.inBbox
import org.orbitmaps.app.packs.BundledFiles
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.WorldBase
import org.orbitmaps.search.JsonReader
import org.orbitmaps.search.SearchHit
import org.orbitmaps.search.SearchIndex
import java.io.InputStreamReader
import java.io.Reader
import java.io.StringReader
import org.orbitmaps.search.LngLat as SearchLngLat

/**
 * Offline search over the bundled world index (world-search.json, built from
 * Natural Earth by infra/scripts/world_base.py index): countries, states and
 * provinces, cities and towns, each with its other names (local script,
 * English, former names), so a city can be found with nothing downloaded,
 * also in Private mode. Same engine as the region packs (search-core): typo
 * tolerance, transliteration across scripts, ranking by importance.
 *
 * Hits are [PlaceHit]s with [kind] `country`, `region` or `city` ([KIND_LABEL])
 * and [PlaceHit.detail] saying where they are ("Haryana, India").
 */
class WorldIndex private constructor(
    private val index: SearchIndex,
    private val details: Map<String, Pair<String, String>>,
) {
    /** Number of names (other names included). */
    val size: Int get() = index.size

    /** Number of distinct places. */
    val places: Int get() = index.places

    /** search-core is synchronized and reuses buffers: call from one thread ([WorldSearch] does). */
    fun search(query: String, near: LngLat?, limit: Int = MAX_HITS): List<PlaceHit> {
        if (PlaceIndex.normalize(query).length < PlaceIndex.MIN_QUERY) return emptyList()
        return index.search(query, near?.let { SearchLngLat(it.lon, it.lat) }, limit).map(::toHit)
    }

    /** ISO country code of a hit from this index ("" when unknown). */
    fun country(hit: PlaceHit): String = details[key(hit.kind, hit.lon, hit.lat)]?.second.orEmpty()

    private fun toHit(h: SearchHit): PlaceHit {
        val (detail, _) = details[key(h.kind, h.lon, h.lat)] ?: ("" to "")
        return PlaceHit(
            name = h.name,
            kind = h.kind,
            lon = h.lon,
            lat = h.lat,
            rank = h.rank,
            distanceM = h.distanceM,
            matchedName = h.matchedName,
            detail = detail.ifEmpty { null },
        )
    }

    companion object {
        const val REGION = "world"
        const val MAX_HITS = 5

        /** What the result list says a world hit is (the same words are in [PlaceIndex.KIND_LABEL], which the list reads). */
        val KIND_LABEL = mapOf("country" to "Country", "region" to "Region", "city" to "City")

        private fun key(kind: String, lon: Double, lat: Double) = "$kind|${Math.round(lon * 1e5)}|${Math.round(lat * 1e5)}"

        fun parse(json: String): WorldIndex = read(StringReader(json))

        /** The bundled index of [world], or null when none is bundled. Reads the APK: off the main thread. */
        fun load(files: BundledFiles, world: WorldBase): WorldIndex? {
            val f = world.search ?: return null
            return files.open(f.path)?.use { read(InputStreamReader(it, Charsets.UTF_8)) }
        }

        /**
         * Streams world-search.json ({"v":2,"items":[[name, kind, lon, lat,
         * rank, latin|null, detail, cc], …]}) into search-core. The two extra
         * fields are kept per place (the first entry with a kind and
         * position), as search-core folds other names into that entry.
         */
        fun read(reader: Reader): WorldIndex {
            val builder = SearchIndex.Builder()
            val details = HashMap<String, Pair<String, String>>()
            val json = JsonReader(reader)
            json.beginObject()
            while (json.hasNext()) {
                if (json.nextName() != "items") {
                    json.skipValue()
                    continue
                }
                json.beginArray()
                while (json.hasNext()) {
                    val values = json.nextValue() as? List<*> ?: continue
                    if (values.size < 5) continue
                    val name = values[0] as? String ?: continue
                    val kind = values[1] as? String ?: continue
                    val lon = values[2] as? Double ?: continue
                    val lat = values[3] as? Double ?: continue
                    val rank = (values[4] as? Double)?.toInt() ?: 0
                    builder.add(name, kind, lon, lat, rank, values.getOrNull(5) as? String, REGION)
                    details.getOrPut(key(kind, lon, lat)) {
                        (values.getOrNull(6) as? String).orEmpty() to (values.getOrNull(7) as? String).orEmpty()
                    }
                }
                json.endArray()
            }
            json.endObject()
            return WorldIndex(builder.build(), details)
        }
    }
}

/**
 * The bundled world index, loaded once on first use, and the rule for
 * listing its hits with the local ones.
 *
 * Wiring (view model): after the offline hits of the active region,
 * `WorldSearch.merge(offline, world.search(q, near), WorldSearch.coveredBy(installed))`,
 * before any online hits. Nothing is sent anywhere, so it also runs in
 * Private mode.
 */
class WorldSearch(
    private val loader: () -> WorldIndex?,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(files: BundledFiles, world: WorldBase) : this({ WorldIndex.load(files, world) })

    @OptIn(ExperimentalCoroutinesApi::class)
    private val worker = Dispatchers.Default.limitedParallelism(1)
    private val lock = Any()
    private var load: CompletableDeferred<WorldIndex?>? = null

    /** The index (null when none is bundled); the first call reads it, later calls share that read. */
    suspend fun index(): WorldIndex? {
        val (d, start) = synchronized(lock) {
            load?.let { it to false } ?: CompletableDeferred<WorldIndex?>().also { load = it }.let { it to true }
        }
        if (start) {
            try {
                d.complete(withContext(io) { loader() })
            } catch (e: Throwable) {
                synchronized(lock) { if (load === d) load = null }
                d.completeExceptionally(e)
            }
        }
        return d.await()
    }

    /** World hits for [query] near [near] (empty without a bundled index). */
    suspend fun search(query: String, near: LngLat?, limit: Int = WorldIndex.MAX_HITS): List<PlaceHit> {
        val idx = index() ?: return emptyList()
        return withContext(worker) { idx.search(query, near, limit) }
    }

    companion object {
        /** A world hit this close to a local hit of the same name is the same place. */
        const val SAME_PLACE_M = 15_000.0

        /** The points a downloaded region covers (its box), where its own index answers. */
        fun coveredBy(installed: List<InstalledRegion>): (LngLat) -> Boolean {
            val boxes = installed.map { it.pack.bbox }
            return { p -> boxes.any { inBbox(it, p) } }
        }

        /** World hits a downloaded region's own index finds too, when they lie in it: settlements. */
        val COVERED_KINDS = setOf("city", "town")

        /**
         * [local] first, then the [world] hits no local hit already names
         * (same name within [SAME_PLACE_M]), at most [maxWorld]. A city or
         * town inside a downloaded region ([covered]) is left out too: the
         * region's index answers for it. A country or a state is kept even
         * when its centre point falls in a region's box (the Netherlands'
         * centre lies in a city pack's box, but the pack does not list the
         * country).
         */
        fun merge(local: List<PlaceHit>, world: List<PlaceHit>, covered: (LngLat) -> Boolean, maxWorld: Int = WorldIndex.MAX_HITS): List<PlaceHit> {
            val extra = world.asSequence()
                .filter { it.kind !in COVERED_KINDS || !covered(LngLat(it.lon, it.lat)) }
                .filter { w ->
                    local.none { l ->
                        (l.name.equals(w.name, ignoreCase = true) || l.matchedName?.equals(w.name, ignoreCase = true) == true) &&
                            haversine(LngLat(l.lon, l.lat), LngLat(w.lon, w.lat)) < SAME_PLACE_M
                    }
                }
                .take(maxWorld)
                .toList()
            return local + extra
        }
    }
}
