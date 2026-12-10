package org.orbitmaps.app.search

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.places.PlaceDetails
import org.orbitmaps.app.search.categories.CategoryCandidates
import org.orbitmaps.app.search.categories.SearchCategory
import org.orbitmaps.search.IndexFormatException
import org.orbitmaps.search.IndexMismatchException
import org.orbitmaps.search.PackIndex
import org.orbitmaps.search.PackJson
import org.orbitmaps.search.PlaceKey
import org.orbitmaps.search.SearchHit
import org.orbitmaps.search.SearchIndex
import org.orbitmaps.search.TextBuffer
import org.orbitmaps.search.TextNormalizer
import java.io.File
import java.io.IOException
import java.io.Reader
import java.io.StringReader
import org.orbitmaps.search.LngLat as SearchLngLat

data class PlaceHit(
    val name: String,
    val kind: String,
    val lon: Double,
    val lat: Double,
    val rank: Int,
    val distanceM: Double,
    /** The alternative / old / other-language name that matched, when it is not [name]. */
    val matchedName: String? = null,
    /** From the online search server (search/OnlineSearch), labelled "Online" in the list. */
    val online: Boolean = false,
    /** Where it is, for online hits ("Futian, Shenzhen, China"); offline hits are all in the region. */
    val detail: String? = null,
    /** Relevance from the index (match quality, importance, nearness): comparable between packs searched with the same origin. */
    val score: Double = 0.0,
    /** Phone, hours, website, cuisine, address… when the pack's index (v3) carries them for this place. */
    val details: PlaceDetails? = null,
    /** An online hit far from where the search was aimed ([OnlineNearness]): listed apart, under "Far away". */
    val far: Boolean = false,
)

/** A place of an index ([PlaceIndex.placeAt], [PlaceIndex.placesAround]) and the details the index holds for it (null: none). */
data class IndexedPlace(val place: LocatedPlace, val extra: PlaceExtra?)

/**
 * Offline place search over a region pack's search index
 * ({"v":1|2|3,"items":[[name,kind,lon,lat,rank(,latin)(,details)]...]}), backed by
 * packages/search-core: typo tolerance, abbreviations (St, Rd, Sec, Hbf…),
 * compound words, transliteration across scripts, name variants, and ranking by
 * match quality, importance and distance.
 *
 * The index is built once per region, off the main thread; [search] then takes
 * a few milliseconds per keystroke on the JVM. search-core's search is
 * synchronized and reuses its buffers, so call it from one background thread
 * ([PlaceSearch] does).
 *
 * Version 3 adds address entries (kind "address": "H-34, Sector 29, Gurgaon")
 * and, on places, a details object (phone, hours, website, cuisine…): see
 * [PlaceExtra]. A file of an older version loads as before and simply has
 * neither. Details are kept in a side table of the places that have any; the
 * search engine itself only sees names, kinds and positions.
 *
 * The same pass over the file also fills [density], a coarse grid of how many
 * named places lie around a point, which guidance uses to tell built-up areas
 * from open country without reading the file twice.
 *
 * A region whose pack has a binary index ("<region>-search-v2.bin",
 * packages/search-core/FORMAT.md) keeps that instead of the search file, and it is
 * opened in place ([read]): a read-only memory map, nothing parsed or built, so a
 * region opens in a fraction of the time and memory. It answers exactly as the file;
 * the density grid, category entries and locator are made from the rows it keeps
 * when first asked for. The file checks itself when opened (its header, checksum,
 * format version, word lists and Unicode tables). One that fails there, or while in
 * use, is passed over for the search file while the phone still has it (an update
 * that is not finished); otherwise it is reported ([Unusable]): the region is then
 * offered an update that brings a file it can read, and search has nothing to read
 * there until then. Nothing is downloaded on its own.
 */
class PlaceIndex private constructor(
    @Volatile private var source: Source,
    /** Reads the pack's search file instead, when [source] is a binary index that failed. */
    private val fallback: (() -> Source)? = null,
    /** Called once when [source] is a binary index that fails in use and there is no [fallback]. */
    private val failed: (() -> Unit)? = null,
) {
    /**
     * Told about a binary index that cannot be used: [damaged] true when it is corrupt or cut short (the same file
     * again is the cure), false when it is intact but not one this app reads (another format version, word lists
     * or Unicode tables: the search file is).
     */
    fun interface Unusable {
        fun report(file: File, damaged: Boolean)
    }

    /** What the index answers from: the search file read into memory, or a binary index. */
    private abstract class Source {
        abstract val index: SearchIndex
        abstract val density: PlaceDensity
        abstract val categories: CategoryCandidates
        abstract val locator: PlaceLocator
        abstract val hasAddresses: Boolean
        abstract val carriesDetails: Boolean

        /** Whether any place has details (else none is looked up per hit). */
        abstract val hasExtras: Boolean
        abstract fun extra(name: String, kind: String, lon: Double, lat: Double): PlaceExtra?
    }

    /** The search file, read in one pass ([read]). */
    private class JsonSource(
        override val index: SearchIndex,
        override val density: PlaceDensity,
        override val categories: CategoryCandidates,
        override val locator: PlaceLocator,
        private val extras: Map<Long, PlaceExtra>,
        override val hasAddresses: Boolean,
        override val carriesDetails: Boolean,
    ) : Source() {
        override val hasExtras: Boolean get() = extras.isNotEmpty()
        override fun extra(name: String, kind: String, lon: Double, lat: Double): PlaceExtra? = extras[PlaceExtra.key(name, kind, lon, lat)]
    }

    /**
     * A binary index. The rows it keeps are every row of the file but plain addresses (an address row
     * without details or tags), which no grid, category or locator keeps; they are replayed into the same
     * builders the file's pass fills, so each gives what it gives from the file.
     */
    private class BinarySource(private val pack: PackIndex) : Source() {
        override val index: SearchIndex get() = pack.index
        override val hasAddresses: Boolean get() = pack.hasAddresses
        override val carriesDetails: Boolean get() = pack.version >= 3
        override val hasExtras: Boolean get() = pack.hasDetails
        private val loc by lazy { pack.loc() }

        override val density: PlaceDensity by lazy {
            val b = PlaceDensity.Builder()
            for (r in 0 until pack.rows) b.add(pack.rowKind(r), pack.rowLon(r), pack.rowLat(r))
            b.build()
        }

        override val categories: CategoryCandidates by lazy {
            val b = CategoryCandidates.Builder()
            pack.tags()?.let { tags -> b.tags(tags.filterKeys { SearchCategory.maskOfTag(it) != 0 }) }
            val pool = HashMap<String, String>()
            for (r in 0 until pack.rows) {
                val extra = pack.rowDetails(r)?.let { PlaceExtra.parse(it, loc, pool) }
                b.item(pack.rowIndex(r), pack.rowName(r), pack.rowKind(r), pack.rowLon(r), pack.rowLat(r), extra)
            }
            b.build()
        }

        override val locator: PlaceLocator by lazy {
            val b = PlaceLocator.Builder()
            for (r in 0 until pack.rows) b.add(pack.rowName(r), pack.rowKind(r), pack.rowLon(r), pack.rowLat(r), pack.rowRank(r))
            b.build()
        }

        override fun extra(name: String, kind: String, lon: Double, lat: Double): PlaceExtra? =
            pack.detailsOf(PlaceKey.of(name, kind, lon, lat)) { PlaceExtra.parse(it, loc, HashMap()) }
    }

    /**
     * [block] on the current source; when a binary index fails in it (a read outside its data, or data its
     * checks refuse), the pack's search file is read instead and [block] tried again on that. With no search
     * file the failure is reported once and thrown as an unchecked exception, as any other failure in a call.
     */
    private fun <T> use(block: (Source) -> T): T {
        val s = source
        return try {
            block(s)
        } catch (e: Exception) {
            if (s !is BinarySource || (e !is RuntimeException && e !is IndexFormatException)) throw e
            val read = fallback
            if (read == null) {
                val tell = synchronized(this) { if (reported) null else failed.also { reported = true } }
                tell?.invoke()
                throw e as? RuntimeException ?: IllegalStateException(e.message, e)
            }
            val json = synchronized(this) { source.takeIf { it !is BinarySource } ?: read().also { source = it } }
            block(json)
        }
    }

    private var reported = false

    /** Whether the index is read from the pack's binary index (not the search file). */
    val binary: Boolean get() = source is BinarySource

    /** A coarse grid of named places, for guidance's built-up test. */
    val density: PlaceDensity get() = use { it.density }

    /** Entries of the category chips (Fuel, Coffee, ATM…), picked out in the same pass (search/categories). */
    val categories: CategoryCandidates get() = use { it.categories }

    /** Named places for "where is this point" (a dropped pin's description). */
    val locator: PlaceLocator get() = use { it.locator }

    /** The file was written with address entries (index v3). */
    val hasAddresses: Boolean get() = source.hasAddresses

    /**
     * The file is index v3 or later, whose rows carry their details: a place there without, say, opening
     * hours has none in the map data (or one too long for the file), not just a file that never kept them.
     */
    val carriesDetails: Boolean get() = source.carriesDetails

    /** Number of names in the index (variants included). */
    val size: Int get() = source.index.size

    /** Number of distinct places. */
    val places: Int get() = source.index.places

    fun search(query: String, near: LngLat?, limit: Int = 8): List<PlaceHit> {
        if (normalize(query).length < MIN_QUERY) return emptyList()
        return use { s ->
            // Address entries are many: ask for more, so places that match are not pushed out by them.
            val ask = if (s.hasAddresses) limit * ADDRESS_OVERFETCH else limit
            val hits = s.index.search(query, near?.let { SearchLngLat(it.lon, it.lat) }, ask).map { toHit(s, it) }
            if (s.hasAddresses) AddressQuery.arrange(hits, query, limit) else hits
        }
    }

    /** The details the index holds for a place (its main name, kind and position), or null. */
    fun detailsOf(name: String, kind: String, lon: Double, lat: Double): PlaceDetails? =
        use { it.extra(name, kind, lon, lat) }?.toDetails()

    /**
     * The place named [name] of [kind] at [lon], [lat] (its main name and position, as a hit or a place card
     * has them) with the details this index holds for it, or null when the index does not hold it.
     */
    fun placeAt(name: String, kind: String, lon: Double, lat: Double): IndexedPlace? {
        return use { s ->
            val p = s.locator.at(kind, lon, lat)?.takeIf { it.name == name } ?: return@use null
            IndexedPlace(p, s.extra(p.name, p.kind, p.lon, p.lat))
        }
    }

    /** The places of [kinds] within [maxM] of [p], nearest first, at most [limit], with their details. */
    fun placesAround(p: LngLat, maxM: Double, kinds: Set<String>, limit: Int): List<IndexedPlace> =
        use { s -> s.locator.around(p, maxM, kinds, limit).map { IndexedPlace(it, s.extra(it.name, it.kind, it.lon, it.lat)) } }

    private fun toHit(s: Source, h: SearchHit) = PlaceHit(
        name = h.name,
        kind = h.kind,
        lon = h.lon,
        lat = h.lat,
        rank = h.rank,
        distanceM = h.distanceM,
        matchedName = h.matchedName,
        score = h.score,
        details = if (!s.hasExtras) null else s.extra(h.name, h.kind, h.lon, h.lat)?.toDetails(),
    )

    companion object {
        /** Queries shorter than this (after normalization) show no suggestions. */
        const val MIN_QUERY = 2

        private const val ADDRESS_OVERFETCH = 3

        /** search-core's normalization: transliterated, lower case, no accents or punctuation. */
        fun normalize(s: String): String = TextNormalizer.normalize(s)

        /**
         * The region's place index from [file]: a binary index ("<region>-search-v2.bin") opened in place, or a
         * search file read whole, plain or kept as its gzip copy ([org.orbitmaps.app.packs.PackFiles.open]). A
         * binary index that cannot be used is reported to [unusable] (see [PlaceIndex]) and throws, unless the
         * search file is still next to it.
         */
        fun read(file: File, unusable: Unusable? = null): PlaceIndex =
            if (file.name.endsWith(PackIndex.SUFFIX)) open(file, unusable) else readJson(file)

        private fun readJson(file: File): PlaceIndex = PlaceIndex(readSource(file))

        private fun readSource(file: File): Source =
            org.orbitmaps.app.packs.PackFiles.open(file).bufferedReader(Charsets.UTF_8).use { readSource(it) }

        /**
         * The search file next to the binary index [binary] ("amsterdam-search-v2.bin" → "amsterdam-search.json.gz"
         * or "amsterdam-search.json"), or null. A region keeps both only until an update to the binary index is in.
         */
        fun searchFileFor(binary: File): File? {
            val base = binary.name.removeSuffix(PackIndex.SUFFIX).takeIf { it != binary.name } ?: return null
            return listOf("$base-search.json.gz", "$base-search.json").map { File(binary.parentFile, it) }.firstOrNull { it.isFile }
        }

        /**
         * Opens the binary index [binary]. It checks itself (header, checksum, version, word lists, Unicode tables);
         * one that fails is passed over for the search file when the phone still has it, else reported to [unusable].
         * A read error of the storage itself (not of the file's content) is only thrown: the file may be fine.
         */
        private fun open(binary: File, unusable: Unusable?): PlaceIndex {
            val json = searchFileFor(binary)
            val pack = try {
                PackIndex.open(binary)
            } catch (e: Exception) {
                if (json != null) return readJson(json)
                val content = e is org.orbitmaps.search.IndexFormatException || e is RuntimeException
                if (content) unusable?.report(binary, damaged = e !is IndexMismatchException)
                throw if (e is IOException) e else IOException("binary search index ${binary.name}: ${e.message}", e)
            }
            return if (json != null) {
                PlaceIndex(BinarySource(pack), fallback = { readSource(json) })
            } else {
                PlaceIndex(BinarySource(pack), failed = unusable?.let { u -> { u.report(binary, damaged = true) } })
            }
        }

        fun parse(json: String): PlaceIndex = read(StringReader(json))

        /**
         * Streams the index into search-core (no intermediate string of the whole
         * file) and records each place in the density grid.
         */
        fun read(reader: Reader): PlaceIndex = PlaceIndex(readSource(reader))

        private fun readSource(reader: Reader): Source {
            val sink = Sink()
            PackJson.read(reader, sink)
            return JsonSource(
                sink.builder.build(), sink.density.build(), sink.categories.build(), sink.locator.build(), sink.extras,
                sink.addresses > 0, sink.version >= 3,
            )
        }

        /** What one pass over the file fills. */
        private class Sink : PackJson.Sink {
            val builder = SearchIndex.Builder()
            val density = PlaceDensity.Builder()
            val categories = CategoryCandidates.Builder()
            val locator = PlaceLocator.Builder()
            val extras = HashMap<Long, PlaceExtra>()
            val pool = HashMap<String, String>()
            var loc: List<String> = emptyList()
            var addresses = 0
            var version = 0

            override fun version(v: Int) {
                version = v
            }

            /** The `"tags"` section is used only before the items (see [CategoryCandidates]). */
            override val wantsTags: Boolean get() = categories.wantsTags

            override fun keepsTag(tag: String): Boolean = SearchCategory.maskOfTag(tag) != 0

            override fun tags(section: Map<String, IntArray>) = categories.tags(section)

            /** The optional `"loc"` section (index v3): the localities the rows' details point at; written before "items". */
            override fun loc(list: List<String>) {
                loc = list
            }

            override fun row(index: Int, name: TextBuffer, kind: String, lon: Double, lat: Double, rank: Int, latin: String?, details: Map<*, *>?) {
                val extra = details?.let { PlaceExtra.parse(it, loc, pool) }
                // A plain address is read from the buffer by every sink (none keeps it); any other row is made
                // a String once, shared by the sinks that keep its name.
                val text: CharSequence = if (kind == AddressQuery.KIND && extra == null) name else name.toString()
                builder.add(text, kind, lon, lat, rank, latin)
                density.add(kind, lon, lat)
                locator.add(text, kind, lon, lat, rank)
                if (kind == AddressQuery.KIND) addresses++
                if (extra != null) extras[PlaceExtra.key(text.toString(), kind, lon, lat)] = extra
                categories.item(index, text, kind, lon, lat, extra)
            }
        }

        val KIND_LABEL = mapOf(
            "city" to "City",
            // The bundled world index (search/WorldIndex) also lists countries and states or provinces.
            "country" to "Country",
            "region" to "Region",
            "area" to "Area",
            // Typed into the search box and read directly (places/SearchBoxInput).
            "coordinates" to "Coordinates",
            "plus_code" to "Plus code",
            "map_link" to "From a map link",
            "metro" to "Metro station",
            "station" to "Railway station",
            "stop" to "Stop",
            "airport" to "Airport",
            "hospital" to "Hospital",
            "education" to "Education",
            "mall" to "Mall",
            "landmark" to "Landmark",
            "hotel" to "Hotel",
            "food" to "Food",
            "fuel" to "Fuel",
            "worship" to "Place of worship",
            "park" to "Park",
            "office" to "Office",
            "building" to "Building",
            "residential" to "Residential",
            "amenity" to "Place",
            "shop" to "Shop",
            "road" to "Road",
            "address" to "Address",
        )
    }
}
