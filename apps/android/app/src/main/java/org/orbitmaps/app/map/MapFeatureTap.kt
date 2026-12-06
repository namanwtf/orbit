package org.orbitmaps.app.map

import org.orbitmaps.app.Place
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.places.PlaceDetails
import org.orbitmaps.app.search.PlaceHit
import org.orbitmaps.app.search.PlaceIndex
import org.orbitmaps.app.search.categories.SearchCategory

/**
 * Turns a tap on the browse map into a place card: given the named vector-tile
 * features under the finger (from MapLibre's queryRenderedFeatures over the
 * POI, place-label, landuse and building layers), it picks the one the user
 * most likely meant and resolves it to the app's [Place] — name, a
 * representative position, and a kind the place card already understands
 * (search/categories/PlaceKindIcon, places/PlaceCard.kindLabel).
 *
 * Pure (no map, no Android), so the choice and the tag→kind mapping are
 * unit-tested. The glue in [MapController] reads the features off the map,
 * reduces each to a [Tapped] (its layer group, its string properties and its
 * geometry) and calls [resolve]; the actual hit-test needs the renderer.
 *
 * The bundled style's layer ids are grouped in [MapController]: the dedicated
 * POI symbol layers (`poi-z13`…`poi-z17`, OpenMapTiles `poi` source-layer),
 * the place labels (`place-minor`, `place-major`), the named landuse fills
 * (`landuse-*`, `park`) and the building fills (`building`, `building-3d`).
 *
 * The features carry OpenMapTiles attributes, not raw OSM tags: a POI's
 * `class`/`subclass` come straight from the OSM `amenity`/`shop`/… value, so
 * the same category set the search index and the place cards use
 * ([SearchCategory]) matches them back to a category, and its place label
 * becomes the kind (so the card shows the right glyph and a sensible type).
 */
object MapFeatureTap {

    /** Which kind of style layer a hit came from; lower [priority] is more specific. */
    enum class Group(val priority: Int) {
        /** A dedicated point-of-interest symbol: a shop, café, station, hospital… */
        POI(0),

        /** A place label: a city, town, suburb or neighbourhood. */
        PLACE(1),

        /** A named landuse area: a park, a retail or industrial estate. */
        LANDUSE(2),

        /** A named building footprint. */
        BUILDING(3),
    }

    /** The geometry of a hit, reduced to what a representative point needs. */
    sealed class Geometry {
        /** The point under the finger, for a POI or a place label. */
        data class At(val point: LngLat) : Geometry()

        /**
         * A polygon or line hit (a building or landuse area): its representative
         * point is the centre of its bounding box, as the search index builder
         * does it (infra/scripts/build_search_index.py `representative`).
         */
        data class Area(val coordinates: List<LngLat>) : Geometry()
    }

    /** One named feature under the tap, reduced from a MapLibre `Feature`. */
    data class Tapped(val group: Group, val properties: Map<String, String?>, val geometry: Geometry)

    /**
     * The place for the most specific named feature under the tap, or null when
     * nothing named was hit (an empty-map tap). Among several hits the most
     * specific group wins (POI over place over landuse over building); within a
     * group the one whose representative point sits nearest the finger wins.
     */
    fun resolve(hits: List<Tapped>, tap: LngLat): Place? {
        val named = hits.mapNotNull { h -> nameOf(h.properties)?.let { Pair(h, it) } }
        if (named.isEmpty()) return null
        val best = named.minWithOrNull(
            compareBy<Pair<Tapped, String>> { it.first.group.priority }
                .thenBy { haversine(tap, representative(it.first.geometry)) },
        ) ?: return null
        val (feature, name) = best
        return Place(name, kindOf(feature), representative(feature.geometry))
    }

    /** How far the search index's point for a tapped place may lie from the map's (a polygon's centre differs). */
    const val SAME_PLACE_M = 150.0

    /**
     * The phone, hours, website and address the offline search index holds for a tapped [place]:
     * from the hit of the same name (or one of its other names) nearest the tapped point, within
     * [SAME_PLACE_M], that carries any. The map's tiles have only a name and a class, so without
     * this a café tapped on the map shows no "Open now", Call or Website that a search for it shows.
     */
    fun details(place: Place, hits: List<PlaceHit>): PlaceDetails? {
        val want = PlaceIndex.normalize(place.name)
        if (want.isEmpty()) return null
        return hits
            .filter { h -> h.details != null && !h.online && (PlaceIndex.normalize(h.name) == want || h.matchedName?.let { PlaceIndex.normalize(it) } == want) }
            .map { h -> h to haversine(place.position, LngLat(h.lon, h.lat)) }
            .filter { (_, d) -> d <= SAME_PLACE_M }
            .minByOrNull { (_, d) -> d }
            ?.first?.details
    }

    /** The feature's display name, matching the style's text-field fallback order (en, latin, local). */
    internal fun nameOf(props: Map<String, String?>): String? =
        NAME_KEYS.firstNotNullOfOrNull { k -> props[k]?.trim()?.ifBlank { null } }

    /** The representative position of a hit's geometry (the point itself, or a polygon's bbox centre). */
    internal fun representative(geometry: Geometry): LngLat = when (geometry) {
        is Geometry.At -> geometry.point
        is Geometry.Area -> {
            val pts = geometry.coordinates
            if (pts.isEmpty()) {
                LngLat(0.0, 0.0)
            } else {
                val lons = pts.map { it.lon }
                val lats = pts.map { it.lat }
                LngLat((lons.min() + lons.max()) / 2, (lats.min() + lats.max()) / 2)
            }
        }
    }

    /**
     * The place card kind for a hit (null for a plain pin). A POI is first
     * matched to a [SearchCategory] through its OpenMapTiles `class`/`subclass`
     * (reusing the category tag set), so the card shows the category glyph and
     * its place label as the type; otherwise it falls back to a search-index
     * kind (places/PlaceIndex.KIND_LABEL) from the class, the place label group
     * or the building.
     */
    internal fun kindOf(feature: Tapped): String? {
        val cls = feature.properties["class"]?.trim()?.lowercase()?.ifBlank { null }
        val subclass = feature.properties["subclass"]?.trim()?.lowercase()?.ifBlank { null }
        return when (feature.group) {
            Group.POI -> categoryOf(cls, subclass)?.placeLabel ?: poiKind(cls, subclass)
            Group.PLACE -> placeKind(cls)
            Group.LANDUSE -> landuseKind(cls)
            Group.BUILDING -> "building"
        }
    }

    /** The category a POI's class/subclass belongs to, via the shared tag set ([SearchCategory.tags]), or null. */
    private fun categoryOf(cls: String?, subclass: String?): SearchCategory? {
        val candidates = buildSet {
            for (v in listOfNotNull(subclass, cls)) {
                for (key in TAG_KEYS) add("$key=$v")
            }
        }
        if (candidates.isEmpty()) return null
        return SearchCategory.entries.firstOrNull { cat -> cat.tags.any { it in candidates } }
    }

    /** A search-index kind for a POI with no category (places/PlaceIndex.KIND_LABEL), mirroring the index builder's classify. */
    private fun poiKind(cls: String?, subclass: String?): String? {
        val tags = listOfNotNull(subclass, cls)
        fun has(vararg v: String) = tags.any { it in v }
        return when {
            has("hospital", "clinic") -> "hospital"
            has("university", "college", "school", "kindergarten") -> "education"
            has("mall", "department_store") -> "mall"
            has("attraction", "museum", "viewpoint", "zoo", "theme_park", "gallery", "art_gallery", "arts_centre", "artwork", "information") -> "landmark"
            has("hotel", "guest_house", "hostel", "motel", "lodging") -> "hotel"
            has("place_of_worship", "religion") -> "worship"
            has("park", "garden", "stadium", "pitch", "dog_park", "picnic_site") -> "park"
            has("subway", "subway_entrance") -> "metro"
            has("station", "halt", "train_station_entrance", "railway") -> "station"
            has("bus_stop", "bus_station", "tram_stop", "ferry_terminal", "bus") -> "stop"
            has("office", "townhall", "town_hall", "courthouse", "post_office") -> "office"
            has("supermarket", "convenience", "grocery", "general", "shoes", "books", "shop", "bakery", "alcohol_shop") -> "shop"
            else -> "amenity"
        }
    }

    /** A place label's kind: a city or town, else a neighbourhood-level area. */
    private fun placeKind(cls: String?): String? = when (cls) {
        null -> null
        "city", "town" -> "city"
        else -> "area"
    }

    /**
     * A named landuse area's kind: a commercial/industrial estate reads as an office, a housing
     * society as residential, green space as a park.
     */
    private fun landuseKind(cls: String?): String? = when (cls) {
        "commercial", "retail", "industrial" -> "office"
        "residential" -> "residential"
        "park", "forest", "wood", "grass", "recreation_ground", "garden", "cemetery" -> "park"
        else -> null
    }

    /** The style's text-field order: English, then transliterated, then the local name. */
    private val NAME_KEYS = listOf("name:en", "name_en", "name:latin", "name")

    /** OSM keys a POI's class/subclass value could belong to, to rebuild a tag for the category match. */
    private val TAG_KEYS = listOf("amenity", "shop", "healthcare", "tourism", "leisure")
}
