package org.orbitmaps.app.search

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.places.PlaceDetails
import org.orbitmaps.app.search.categories.CategoryCandidates
import org.orbitmaps.app.search.categories.SearchCategory
import org.orbitmaps.search.JsonReader
import org.orbitmaps.search.SearchHit
import org.orbitmaps.search.SearchIndex
import org.orbitmaps.search.TextBuffer
import org.orbitmaps.search.TextNormalizer
import java.io.File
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
 */
class PlaceIndex private constructor(
    private val index: SearchIndex,
    val density: PlaceDensity,
    /** Entries of the category chips (Fuel, Coffee, ATM…), picked out in the same pass (search/categories). */
    val categories: CategoryCandidates = CategoryCandidates.EMPTY,
    /** Named places for "where is this point" (a dropped pin's description). */
    val locator: PlaceLocator = PlaceLocator.EMPTY,
    private val extras: Map<Long, PlaceExtra> = emptyMap(),
    /** The file was written with address entries (index v3). */
    val hasAddresses: Boolean = false,
    /**
     * The file is index v3 or later, whose rows carry their details: a place there without, say, opening
     * hours has none in the map data (or one too long for the file), not just a file that never kept them.
     */
    val carriesDetails: Boolean = false,
) {

    /** Number of names in the index (variants included). */
    val size: Int get() = index.size

    /** Number of distinct places. */
    val places: Int get() = index.places

    fun search(query: String, near: LngLat?, limit: Int = 8): List<PlaceHit> {
        if (normalize(query).length < MIN_QUERY) return emptyList()
        // Address entries are many: ask for more, so places that match are not pushed out by them.
        val ask = if (hasAddresses) limit * ADDRESS_OVERFETCH else limit
        val hits = index.search(query, near?.let { SearchLngLat(it.lon, it.lat) }, ask).map(::toHit)
        return if (hasAddresses) AddressQuery.arrange(hits, query, limit) else hits
    }

    /** The details the index holds for a place (its main name, kind and position), or null. */
    fun detailsOf(name: String, kind: String, lon: Double, lat: Double): PlaceDetails? =
        extras[PlaceExtra.key(name, kind, lon, lat)]?.toDetails()

    /**
     * The place named [name] of [kind] at [lon], [lat] (its main name and position, as a hit or a place card
     * has them) with the details this index holds for it, or null when the index does not hold it.
     */
    fun placeAt(name: String, kind: String, lon: Double, lat: Double): IndexedPlace? {
        val p = locator.at(kind, lon, lat)?.takeIf { it.name == name } ?: return null
        return IndexedPlace(p, extras[PlaceExtra.key(p.name, p.kind, p.lon, p.lat)])
    }

    /** The places of [kinds] within [maxM] of [p], nearest first, at most [limit], with their details. */
    fun placesAround(p: LngLat, maxM: Double, kinds: Set<String>, limit: Int): List<IndexedPlace> =
        locator.around(p, maxM, kinds, limit).map { IndexedPlace(it, extras[PlaceExtra.key(it.name, it.kind, it.lon, it.lat)]) }

    private fun toHit(h: SearchHit) = PlaceHit(
        name = h.name,
        kind = h.kind,
        lon = h.lon,
        lat = h.lat,
        rank = h.rank,
        distanceM = h.distanceM,
        matchedName = h.matchedName,
        score = h.score,
        details = if (extras.isEmpty()) null else detailsOf(h.name, h.kind, h.lon, h.lat),
    )

    companion object {
        /** Queries shorter than this (after normalization) show no suggestions. */
        const val MIN_QUERY = 2

        private const val ADDRESS_OVERFETCH = 3

        /** search-core's normalization: transliterated, lower case, no accents or punctuation. */
        fun normalize(s: String): String = TextNormalizer.normalize(s)

        /** Reads a pack's search file, plain or kept as its gzip copy ([org.orbitmaps.app.packs.PackFiles.open]). */
        fun read(file: File): PlaceIndex = org.orbitmaps.app.packs.PackFiles.open(file).bufferedReader(Charsets.UTF_8).use { read(it) }

        fun parse(json: String): PlaceIndex = read(StringReader(json))

        /**
         * Streams the index into search-core (no intermediate string of the whole
         * file) and records each place in the density grid.
         */
        fun read(reader: Reader): PlaceIndex {
            val builder = SearchIndex.Builder()
            val density = PlaceDensity.Builder()
            val categories = CategoryCandidates.Builder()
            val sink = Sink(builder, density, categories)
            val json = JsonReader(reader)
            var version = 0
            json.beginObject()
            while (json.hasNext()) {
                when (json.nextName()) {
                    "v" -> if (json.peekKind() == JsonReader.Kind.NUMBER) version = json.nextDouble().toInt() else json.skipValue()
                    "items" -> {
                        json.beginArray()
                        var i = 0
                        while (json.hasNext()) readItem(json, sink, i++)
                        json.endArray()
                    }
                    "tags" -> readTags(json, categories)
                    "loc" -> readLoc(json, sink)
                    else -> json.skipValue()
                }
            }
            json.endObject()
            return PlaceIndex(builder.build(), density.build(), categories.build(), sink.locator.build(), sink.extras, sink.addresses > 0, version >= 3)
        }

        /** What one pass over the file fills. */
        private class Sink(val builder: SearchIndex.Builder, val density: PlaceDensity.Builder, val categories: CategoryCandidates.Builder) {
            val locator = PlaceLocator.Builder()
            val extras = HashMap<Long, PlaceExtra>()
            val pool = HashMap<String, String>()
            var loc: List<String> = emptyList()
            var addresses = 0

            /** The name of the row being read: most rows are addresses, added without a String of their own. */
            val name = TextBuffer()

            /** The kind of the previous row. */
            private var kind = ""

            /**
             * The row's kind, read as the previous row's String when it is the same: rows of a
             * kind come in runs (addresses by the hundred thousand), so no String is made for
             * them, and the kind lookups of every sink use its cached hash.
             */
            fun kindOf(json: JsonReader): String {
                kind = json.nextString(kind)
                return kind
            }
        }

        /** The optional `"loc"` section (index v3): the localities the rows' details point at; written before "items". */
        private fun readLoc(json: JsonReader, sink: Sink) {
            if (json.peekKind() != JsonReader.Kind.ARRAY) {
                json.skipValue()
                return
            }
            val out = ArrayList<String>()
            json.beginArray()
            while (json.hasNext()) {
                if (json.peekKind() == JsonReader.Kind.STRING) {
                    out.add(json.nextString())
                } else {
                    json.skipValue()
                    out.add("")
                }
            }
            json.endArray()
            sink.loc = out
        }

        /** The optional `"tags"` section: {"amenity=cafe": [positions in items], ...}; skipped after the items. */
        private fun readTags(json: JsonReader, categories: CategoryCandidates.Builder) {
            if (json.peekKind() != JsonReader.Kind.OBJECT || !categories.wantsTags) {
                json.skipValue()
                return
            }
            val section = HashMap<String, IntArray>()
            json.beginObject()
            while (json.hasNext()) {
                val tag = json.nextName()
                if (json.peekKind() != JsonReader.Kind.ARRAY || SearchCategory.maskOfTag(tag) == 0) {
                    json.skipValue()
                    continue
                }
                var out = IntArray(64)
                var n = 0
                json.beginArray()
                while (json.hasNext()) {
                    if (json.peekKind() != JsonReader.Kind.NUMBER) {
                        json.skipValue()
                        continue
                    }
                    if (n == out.size) out = out.copyOf(n * 2)
                    out[n++] = json.nextDouble().toInt()
                }
                json.endArray()
                section[tag] = out.copyOf(n)
            }
            json.endObject()
            categories.tags(section)
        }

        private fun readItem(json: JsonReader, sink: Sink, index: Int) {
            if (json.peekKind() != JsonReader.Kind.ARRAY) {
                json.skipValue()
                return
            }
            // Read element by element with typed reads: no list or boxed number per row (there are
            // hundreds of thousands); an element of an unexpected type counts as missing.
            json.beginArray()
            var size = 0
            var hasName = false
            var kind = ""
            var lon = 0.0
            var lat = 0.0
            var hasLon = false
            var hasLat = false
            var rank = 0
            // After the five fixed elements: the Latin form (a string), then the details (an object); either may be absent.
            var latin: String? = null
            var extra: PlaceExtra? = null
            while (json.hasNext()) {
                val k = json.peekKind()
                when {
                    size == 0 && k == JsonReader.Kind.STRING -> { json.nextString(sink.name); hasName = true }
                    size == 1 && k == JsonReader.Kind.STRING -> kind = sink.kindOf(json)
                    size == 2 && k == JsonReader.Kind.NUMBER -> { lon = json.nextDouble(); hasLon = true }
                    size == 3 && k == JsonReader.Kind.NUMBER -> { lat = json.nextDouble(); hasLat = true }
                    size == 4 && k == JsonReader.Kind.NUMBER -> rank = json.nextDouble().toInt()
                    size >= 5 && k == JsonReader.Kind.STRING -> latin = json.nextString()
                    size >= 5 && k == JsonReader.Kind.OBJECT -> extra = PlaceExtra.parse(json.nextValue() as Map<*, *>, sink.loc, sink.pool)
                    else -> json.skipValue()
                }
                size++
            }
            json.endArray()
            if (size < 5 || !hasName || !hasLon || !hasLat) return
            // A plain address is read from the buffer by every sink (none keeps it); any other row is made
            // a String once, shared by the sinks that keep its name.
            val name: CharSequence = if (kind == AddressQuery.KIND && extra == null) sink.name else sink.name.toString()
            sink.builder.add(name, kind, lon, lat, rank, latin)
            sink.density.add(kind, lon, lat)
            sink.locator.add(name, kind, lon, lat, rank)
            if (kind == AddressQuery.KIND) sink.addresses++
            if (extra != null) sink.extras[PlaceExtra.key(name.toString(), kind, lon, lat)] = extra
            sink.categories.item(index, name, kind, lon, lat, extra)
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
