package org.orbitmaps.app.search.categories

/**
 * What the category chips search for, worldwide, from a region pack's offline
 * indexes. Each category is a set of:
 *
 *  - [tags]: OSM tags from the search index's `"tags"` section (written by
 *    infra/scripts/build_search_index.py for packs built since it exists);
 *  - [featureKinds]: kinds of the road-features index (`<id>-features.json`:
 *    fuel, charging, parking), which also lists unnamed stations and car parks;
 *  - [legacyKinds]: search-index kinds used only for packs built before the
 *    `"tags"` section existed, where the kind alone is close enough
 *    ("food" covers restaurants, fast food and cafés; "hospital" covers clinics).
 *
 * A category that an older pack cannot answer is [CategoryPlaces.available] =
 * false: the app says that an updated region download adds it, instead of
 * showing a misleading empty list. A chip added after the `"tags"` section
 * ([listedOnly]) is answered only by packs whose section lists one of its tags,
 * even with no places: the builder lists every chip tag it knows.
 *
 * @property label the chip's text.
 * @property placeLabel what one place is called when OSM gives it no name.
 * @property plural for sentences: "No fuel stations nearby".
 * @property listedOnly answered only where the pack's `"tags"` section lists one of [tags].
 */
enum class SearchCategory(
    val label: String,
    val placeLabel: String,
    val plural: String,
    val tags: Set<String>,
    val featureKinds: Set<String> = emptySet(),
    val legacyKinds: Set<String> = emptySet(),
    val listedOnly: Boolean = false,
) {
    FUEL("Fuel", "Fuel station", "fuel stations", setOf("amenity=fuel"), featureKinds = setOf("fuel")),
    EV_CHARGING("EV charging", "Charging station", "charging stations", setOf("amenity=charging_station"), featureKinds = setOf("charging")),
    PARKING("Parking", "Parking", "car parks", setOf("amenity=parking"), featureKinds = setOf("parking")),
    FOOD("Food", "Restaurant", "places to eat", setOf("amenity=restaurant", "amenity=fast_food", "amenity=food_court"), legacyKinds = setOf("food")),
    COFFEE("Coffee", "Café", "cafés", setOf("amenity=cafe", "shop=coffee")),
    TOILETS("Toilets", "Toilets", "toilets", setOf("amenity=toilets")),
    ATM("ATM", "ATM", "ATMs", setOf("amenity=atm", "atm=yes")),
    PHARMACY("Pharmacy", "Pharmacy", "pharmacies", setOf("amenity=pharmacy", "healthcare=pharmacy")),
    HOSPITAL("Hospital", "Hospital", "hospitals", setOf("amenity=hospital", "healthcare=hospital"), legacyKinds = setOf("hospital")),
    SUPERMARKET("Supermarket", "Supermarket", "supermarkets", setOf("shop=supermarket")),
    POLICE("Police", "Police station", "police stations", setOf("amenity=police")),
    COWORKING("Coworking", "Coworking space", "coworking spaces", setOf("amenity=coworking_space", "office=coworking"), listedOnly = true),
    ;

    /** This category's bit in a place's category mask. */
    val bit: Int get() = 1 shl ordinal

    companion object {
        private val BY_TAG: Map<String, Int> = HashMap<String, Int>().also { m ->
            for (c in entries) for (t in c.tags) m[t] = (m[t] ?: 0) or c.bit
        }
        private val BY_FEATURE: Map<String, Int> = HashMap<String, Int>().also { m ->
            for (c in entries) for (k in c.featureKinds) m[k] = (m[k] ?: 0) or c.bit
        }
        private val BY_LEGACY_KIND: Map<String, Int> = HashMap<String, Int>().also { m ->
            for (c in entries) for (k in c.legacyKinds) m[k] = (m[k] ?: 0) or c.bit
        }

        /** Categories of a search-index tag ("amenity=cafe" → COFFEE), 0 for none. */
        fun maskOfTag(tag: String): Int = BY_TAG[tag] ?: 0

        /** Categories of a road-features kind ("charging" → EV_CHARGING), 0 for none. */
        fun maskOfFeature(kind: String): Int = BY_FEATURE[kind] ?: 0

        /** Categories of a search-index kind in a pack without tags ("food" → FOOD), 0 for none. */
        fun maskOfLegacyKind(kind: String): Int = BY_LEGACY_KIND[kind] ?: 0

        /** Categories that a pack without the `"tags"` section still answers from search-index kinds. */
        val LEGACY_MASK: Int = entries.filter { it.legacyKinds.isNotEmpty() }.fold(0) { m, c -> m or c.bit }

        /** Categories the road-features index answers. */
        val FEATURE_MASK: Int = entries.filter { it.featureKinds.isNotEmpty() }.fold(0) { m, c -> m or c.bit }

        /** Categories that a pack answers only when its `"tags"` section lists one of their tags. */
        val LISTED_ONLY_MASK: Int = entries.filter { it.listedOnly }.fold(0) { m, c -> m or c.bit }

        /** Every category. */
        val ALL_MASK: Int = entries.fold(0) { m, c -> m or c.bit }
    }
}
