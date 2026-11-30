package org.orbitmaps.app.search

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.search.categories.CategoryCandidates
import org.orbitmaps.app.search.categories.SearchCategory
import org.orbitmaps.search.JsonReader
import org.orbitmaps.search.SearchHit
import org.orbitmaps.search.SearchIndex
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
)

/**
 * Offline place search over a region pack's search index
 * ({"v":1|2,"items":[[name,kind,lon,lat,rank(,latin)]...]}), backed by
 * packages/search-core: typo tolerance, abbreviations (St, Rd, Sec, Hbf…),
 * compound words, transliteration across scripts, name variants, and ranking by
 * match quality, importance and distance.
 *
 * The index is built once per region, off the main thread; [search] then takes
 * a few milliseconds per keystroke on the JVM. search-core's search is
 * synchronized and reuses its buffers, so call it from one background thread
 * ([PlaceSearch] does).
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
) {

    /** Number of names in the index (variants included). */
    val size: Int get() = index.size

    /** Number of distinct places. */
    val places: Int get() = index.places

    fun search(query: String, near: LngLat?, limit: Int = 8): List<PlaceHit> {
        if (normalize(query).length < MIN_QUERY) return emptyList()
        return index.search(query, near?.let { SearchLngLat(it.lon, it.lat) }, limit).map(::toHit)
    }

    companion object {
        /** Queries shorter than this (after normalization) show no suggestions. */
        const val MIN_QUERY = 2

        /** search-core's normalization: transliterated, lower case, no accents or punctuation. */
        fun normalize(s: String): String = TextNormalizer.normalize(s)

        fun read(file: File): PlaceIndex = file.bufferedReader(Charsets.UTF_8).use { read(it) }

        fun parse(json: String): PlaceIndex = read(StringReader(json))

        /**
         * Streams the index into search-core (no intermediate string of the whole
         * file) and records each place in the density grid.
         */
        fun read(reader: Reader): PlaceIndex {
            val builder = SearchIndex.Builder()
            val density = PlaceDensity.Builder()
            val categories = CategoryCandidates.Builder()
            val json = JsonReader(reader)
            json.beginObject()
            while (json.hasNext()) {
                when (json.nextName()) {
                    "items" -> {
                        json.beginArray()
                        var i = 0
                        while (json.hasNext()) readItem(json, builder, density, categories, i++)
                        json.endArray()
                    }
                    "tags" -> readTags(json, categories)
                    else -> json.skipValue()
                }
            }
            json.endObject()
            return PlaceIndex(builder.build(), density.build(), categories.build())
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

        private fun readItem(json: JsonReader, builder: SearchIndex.Builder, density: PlaceDensity.Builder, categories: CategoryCandidates.Builder, index: Int) {
            if (json.peekKind() != JsonReader.Kind.ARRAY) {
                json.skipValue()
                return
            }
            json.beginArray()
            val values = ArrayList<Any?>(6)
            while (json.hasNext()) values.add(json.nextValue())
            json.endArray()
            if (values.size < 5) return
            val name = values[0] as? String ?: return
            val kind = values[1] as? String ?: ""
            val lon = values[2] as? Double ?: return
            val lat = values[3] as? Double ?: return
            val rank = (values[4] as? Double)?.toInt() ?: 0
            builder.add(name, kind, lon, lat, rank, values.getOrNull(5) as? String)
            density.add(kind, lon, lat)
            categories.item(index, name, kind, lon, lat)
        }

        private fun toHit(h: SearchHit) = PlaceHit(
            name = h.name,
            kind = h.kind,
            lon = h.lon,
            lat = h.lat,
            rank = h.rank,
            distanceM = h.distanceM,
            matchedName = h.matchedName,
        )

        val KIND_LABEL = mapOf(
            "city" to "City",
            // The bundled world index (search/WorldIndex) also lists countries and states or provinces.
            "country" to "Country",
            "region" to "Region",
            "area" to "Area",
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
            "amenity" to "Place",
            "shop" to "Shop",
            "road" to "Road",
        )
    }
}
