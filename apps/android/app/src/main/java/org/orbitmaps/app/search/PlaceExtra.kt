package org.orbitmaps.app.search

import org.orbitmaps.app.places.PlaceDetails

/**
 * The optional details a pack's search index (v3, infra/scripts/build_search_index.py)
 * carries for a place: the last element of a row, an object with short keys
 * (`p` phone, `h` opening hours, `w` website, `c` cuisine, `wc` wheelchair,
 * `a` address line, `l` index of the locality in the file's `"loc"` list,
 * `d` a short offline description, `wd` Wikidata id, `wk` the `wikipedia` tag,
 * `s` "o" for a row from Overture rather than OpenStreetMap).
 * Packs built before v3 have none; every field is optional.
 */
data class PlaceExtra(
    val phone: String? = null,
    val hours: String? = null,
    val website: String? = null,
    /** OSM cuisine value(s), `;`-separated and raw ("north_indian;mughlai"). */
    val cuisine: String? = null,
    /** "y", "l" (limited) or "n". */
    val wheelchair: String? = null,
    /** "H-34, Sector 29": house number and street or place. */
    val address: String? = null,
    /** "Gurgaon 122001": suburb, city and postcode. */
    val locality: String? = null,
    /** A short offline place description (OSM `description`, or a Wikipedia/Wikimedia summary), already capped by the builder. */
    val description: String? = null,
    /** The place's Wikidata id ("Q42"), for a "Wikipedia" credit; never fetched. */
    val wikidata: String? = null,
    /** The OSM `wikipedia` tag ("en:Taj Mahal"), for the credit when there is no Wikidata id. */
    val wikipedia: String? = null,
    /** The row comes from Overture (`"s":"o"`), not OpenStreetMap: OSM does not have this place. */
    val overture: Boolean = false,
) {
    /** The address as one line: [address] then [locality], without repeating a part. */
    fun fullAddress(): String? {
        val seen = HashSet<String>()
        val parts = listOfNotNull(address, locality).flatMap { it.split(',') }
            .map { it.trim() }
            .filter { it.isNotEmpty() && seen.add(it.lowercase()) }
        return parts.joinToString(", ").ifEmpty { null }
    }

    /** What the place card shows: Call, Website, Hours, address, a short description, the Wikipedia credit, and chips for the cuisine and wheelchair access. */
    fun toDetails(): PlaceDetails = PlaceDetails(
        phone = phone,
        website = website,
        openingHours = hours,
        tags = cuisineChips(cuisine) + listOfNotNull(wheelchairChip(wheelchair)),
        address = fullAddress(),
        description = description,
        wikidata = wikidata,
        wikipedia = wikipedia,
    ).normalized()

    companion object {
        /** "north_indian;mughlai" → ["North Indian", "Mughlai"]. */
        fun cuisineChips(raw: String?): List<String> =
            raw.orEmpty().split(';')
                .map { it.trim().replace('_', ' ') }
                .filter { it.isNotEmpty() }
                .map { word -> word.split(' ').filter { it.isNotEmpty() }.joinToString(" ") { w -> w.replaceFirstChar(Char::uppercase) } }

        fun wheelchairChip(code: String?): String? = when (code) {
            "y" -> "Wheelchair accessible"
            "l" -> "Partly wheelchair accessible"
            "n" -> "Not wheelchair accessible"
            else -> null
        }

        /**
         * The details object of a row (as read by search-core's JSON reader: a
         * map), or null when it holds nothing the card can use. [loc] is the
         * file's locality list; [pool] shares equal strings between places
         * (opening hours and cuisines repeat a lot).
         */
        fun parse(obj: Map<*, *>, loc: List<String>, pool: MutableMap<String, String>): PlaceExtra? {
            fun str(key: String): String? = (obj[key] as? String)?.trim()?.takeIf { it.isNotEmpty() }?.let { pool.getOrPut(it) { it } }
            val locality = (obj["l"] as? Double)?.toInt()?.let { loc.getOrNull(it) }
            val extra = PlaceExtra(
                phone = str("p"),
                hours = str("h"),
                website = str("w"),
                cuisine = str("c"),
                wheelchair = str("wc")?.takeIf { it == "y" || it == "l" || it == "n" },
                address = str("a"),
                locality = locality,
                description = str("d"),
                wikidata = str("wd"),
                wikipedia = str("wk"),
                overture = obj["s"] == "o",
            )
            return extra.takeIf { it != EMPTY }
        }

        private val EMPTY = PlaceExtra()

        /**
         * Identifies a place within one index without keeping the name twice:
         * a 64-bit mix of its main name, kind and position (to ~1 m).
         */
        fun key(name: String, kind: String, lon: Double, lat: Double): Long = org.orbitmaps.search.PlaceKey.of(name, kind, lon, lat)
    }
}
