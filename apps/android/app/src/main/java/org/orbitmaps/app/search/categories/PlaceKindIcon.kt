package org.orbitmaps.app.search.categories

/**
 * Picks a category icon for a place's kind, so the place card can show a
 * recognisable glyph beside the name (Amap gives every place a category
 * mark). Pure and unit-tested; the drawing itself reuses the category icons
 * already in ui/SearchCategories.
 *
 * A place's kind is either a search-index kind ("food", "fuel", "hospital",
 * "hotel"…) or a category's place label when it came from a category result
 * ("Café", "Fuel station", "Restaurant"…). Both are matched here. A kind with
 * no matching category (a city, a hotel, a road, a dropped pin, or an unknown
 * tag) returns null, and the card falls back to a plain pin.
 */
object PlaceKindIcon {
    private val BY_KIND: Map<String, SearchCategory> = buildMap {
        // Search-index kinds (search/PlaceIndex.KIND_LABEL) that map to a category icon.
        put("fuel", SearchCategory.FUEL)
        put("food", SearchCategory.FOOD)
        put("hospital", SearchCategory.HOSPITAL)
        put("mall", SearchCategory.SUPERMARKET)
        put("shop", SearchCategory.SUPERMARKET)
        // Category place labels (search/categories/SearchCategory.placeLabel), lower-cased.
        for (cat in SearchCategory.entries) put(cat.placeLabel.lowercase(), cat)
    }

    /** The category whose icon fits [kind], or null to fall back to a plain pin. */
    fun categoryOf(kind: String?): SearchCategory? {
        val key = kind?.trim()?.lowercase()?.ifBlank { null } ?: return null
        return BY_KIND[key]
    }
}
