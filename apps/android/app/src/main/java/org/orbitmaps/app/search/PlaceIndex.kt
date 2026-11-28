package org.orbitmaps.app.search

import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import java.text.Normalizer

data class PlaceHit(
    val name: String,
    val kind: String,
    val lon: Double,
    val lat: Double,
    val rank: Int,
    val distanceM: Double,
)

/**
 * Instant place suggestions over a region pack's search index
 * ({"v":1|2,"items":[[name,kind,lon,lat,rank(,latin)]...]}), fully offline.
 * Port of apps/web/src/search/placeIndex.ts so both apps rank the same way:
 * whole-name prefix > word prefix > substring, then importance, then distance.
 * v2 indexes may carry a Latin transliteration as a sixth element; it is
 * matched too, so "dilli" finds a Devanagari-only name once transliterated.
 */
class PlaceIndex private constructor(private val entries: List<Entry>) {

    private class Entry(
        val name: String,
        val kind: String,
        val lon: Double,
        val lat: Double,
        val rank: Int,
        val norm: String,
        val words: List<String>,
        val latinNorm: String?,
        val latinWords: List<String>?,
    )

    val size: Int get() = entries.size

    fun search(query: String, near: LngLat, limit: Int = 8): List<PlaceHit> {
        val q = normalize(query)
        if (q.length < 2) return emptyList()
        val qWords = q.split(' ')
        data class Scored(val e: Entry, val s: Double, val d: Double)
        val scored = ArrayList<Scored>()
        for (e in entries) {
            var m = score(e.norm, e.words, q, qWords)
            var exact = e.norm == q
            if (e.latinNorm != null && e.latinWords != null) {
                val ml = score(e.latinNorm, e.latinWords, q, qWords)
                if (ml > m) m = ml
                exact = exact || e.latinNorm == q
            }
            if (m == 0) continue
            val d = haversine(near, LngLat(e.lon, e.lat))
            // match tier dominates; then importance; then closeness (−10 per ~5 km)
            val s = m * 1000.0 + e.rank * 2 - minOf(200.0, d / 500) + if (exact) 300 else 0
            scored.add(Scored(e, s, d))
        }
        scored.sortByDescending { it.s }
        // Collapse duplicates of the same name+kind (e.g. a road split into pieces): keep the best.
        val out = ArrayList<PlaceHit>(limit)
        val seen = HashSet<String>()
        for ((e, _, d) in scored) {
            if (!seen.add("${e.norm}|${e.kind}")) continue
            out.add(PlaceHit(e.name, e.kind, e.lon, e.lat, e.rank, d))
            if (out.size >= limit) break
        }
        return out
    }

    companion object {
        private val MARKS = Regex("\\p{M}+")
        private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

        fun normalize(s: String): String =
            Normalizer.normalize(s.lowercase(), Normalizer.Form.NFKD)
                .replace(MARKS, "")
                .replace(NON_WORD, " ")
                .trim()

        /** 3 = whole-name prefix, 2 = every query word starts a name word, 1 = substring, 0 = no match. */
        fun score(norm: String, words: List<String>, q: String, qWords: List<String>): Int = when {
            norm.startsWith(q) -> 3
            qWords.all { w -> words.any { it.startsWith(w) } } -> 2
            norm.contains(q) -> 1
            else -> 0
        }

        fun parse(json: String): PlaceIndex {
            val items: JSONArray = JSONObject(json).getJSONArray("items")
            val list = ArrayList<Entry>(items.length())
            for (i in 0 until items.length()) {
                val row = items.optJSONArray(i) ?: continue
                if (row.length() < 5) continue
                val name = row.optString(0)
                if (name.isEmpty()) continue
                val norm = normalize(name)
                val latin = if (row.length() > 5) row.optString(5).takeIf { it.isNotBlank() } else null
                val latinNorm = latin?.let(::normalize)?.takeIf { it != norm }
                list.add(
                    Entry(
                        name = name,
                        kind = row.optString(1),
                        lon = row.optDouble(2),
                        lat = row.optDouble(3),
                        rank = row.optInt(4),
                        norm = norm,
                        words = norm.split(' '),
                        latinNorm = latinNorm,
                        latinWords = latinNorm?.split(' '),
                    ),
                )
            }
            return PlaceIndex(list)
        }

        val KIND_LABEL = mapOf(
            "city" to "City",
            "area" to "Area",
            "metro" to "Metro station",
            "station" to "Railway station",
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
            "amenity" to "Place",
            "shop" to "Shop",
            "road" to "Road",
        )
    }
}
