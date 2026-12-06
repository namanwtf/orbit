package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.map.MapFeatureTap.Geometry
import org.orbitmaps.app.map.MapFeatureTap.Group
import org.orbitmaps.app.map.MapFeatureTap.Tapped
import org.orbitmaps.app.search.categories.SearchCategory

/**
 * The pure feature→Place resolution a map tap runs through ([MapFeatureTap]):
 * tags→name+category+coords, a polygon's representative point, and picking the
 * most specific of several hits. The hit-test itself (queryRenderedFeatures)
 * needs the renderer and is not covered here.
 */
class MapFeatureTapTest {
    private val tap = LngLat(10.0, 50.0)

    private fun poi(name: String, cls: String? = null, subclass: String? = null, lon: Double = 10.0, lat: Double = 50.0) =
        Tapped(
            Group.POI,
            buildMap<String, String?> {
                put("name", name)
                if (cls != null) put("class", cls)
                if (subclass != null) put("subclass", subclass)
            },
            Geometry.At(LngLat(lon, lat)),
        )

    @Test
    fun aNamedPoiResolvesToItsNameCategoryAndPoint() {
        val place = MapFeatureTap.resolve(listOf(poi("Blue Bottle", cls = "cafe", subclass = "coffee_shop", lon = 10.1, lat = 50.2)), tap)!!
        assertEquals("Blue Bottle", place.name)
        // amenity=cafe / shop=coffee → the Coffee category, whose place label is the kind the card shows.
        assertEquals(SearchCategory.COFFEE.placeLabel, place.kind)
        assertEquals(LngLat(10.1, 50.2), place.position)
    }

    @Test
    fun poiCategoriesComeFromTheSharedTagSet() {
        assertEquals(SearchCategory.FUEL.placeLabel, MapFeatureTap.resolve(listOf(poi("Shell", subclass = "fuel")), tap)!!.kind)
        assertEquals(SearchCategory.PARKING.placeLabel, MapFeatureTap.resolve(listOf(poi("Lot 5", subclass = "parking")), tap)!!.kind)
        assertEquals(SearchCategory.SUPERMARKET.placeLabel, MapFeatureTap.resolve(listOf(poi("Lidl", subclass = "supermarket")), tap)!!.kind)
        assertEquals(SearchCategory.PHARMACY.placeLabel, MapFeatureTap.resolve(listOf(poi("Boots", subclass = "pharmacy")), tap)!!.kind)
    }

    @Test
    fun poiWithoutACategoryFallsBackToASearchIndexKind() {
        assertEquals("hotel", MapFeatureTap.resolve(listOf(poi("Grand Hotel", cls = "lodging", subclass = "hotel")), tap)!!.kind)
        assertEquals("station", MapFeatureTap.resolve(listOf(poi("Hbf", cls = "railway", subclass = "station")), tap)!!.kind)
        assertEquals("metro", MapFeatureTap.resolve(listOf(poi("Odeon", subclass = "subway")), tap)!!.kind)
        assertEquals("landmark", MapFeatureTap.resolve(listOf(poi("The Museum", cls = "attraction", subclass = "museum")), tap)!!.kind)
        assertEquals("education", MapFeatureTap.resolve(listOf(poi("Trinity", subclass = "college")), tap)!!.kind)
    }

    @Test
    fun aPlaceLabelResolvesToCityOrArea() {
        val city = Tapped(Group.PLACE, mapOf("name" to "Oslo", "class" to "city"), Geometry.At(LngLat(10.0, 59.9)))
        assertEquals("city", MapFeatureTap.resolve(listOf(city), tap)!!.kind)
        val hood = Tapped(Group.PLACE, mapOf("name" to "Grünerløkka", "class" to "neighbourhood"), Geometry.At(LngLat(10.0, 59.9)))
        assertEquals("area", MapFeatureTap.resolve(listOf(hood), tap)!!.kind)
    }

    @Test
    fun aNamedResidentialAreaIsAHousingSociety() {
        val society = Tapped(Group.LANDUSE, mapOf("name" to "Galaxy Vega", "class" to "residential"), Geometry.Area(listOf(LngLat(9.8, 49.8), LngLat(10.2, 50.2))))
        val place = MapFeatureTap.resolve(listOf(society), tap)!!
        assertEquals("Galaxy Vega", place.name)
        assertEquals("residential", place.kind)
        assertEquals("Residential", org.orbitmaps.app.search.PlaceIndex.KIND_LABEL[place.kind])
    }

    @Test
    fun aPolygonsRepresentativePointIsItsBoundingBoxCentre() {
        val ring = listOf(LngLat(2.0, 4.0), LngLat(6.0, 4.0), LngLat(6.0, 10.0), LngLat(2.0, 10.0), LngLat(2.0, 4.0))
        val building = Tapped(Group.BUILDING, mapOf("name" to "Town Hall"), Geometry.Area(ring))
        val place = MapFeatureTap.resolve(listOf(building), tap)!!
        assertEquals("Town Hall", place.name)
        assertEquals("building", place.kind)
        assertEquals(LngLat(4.0, 7.0), place.position)
    }

    @Test
    fun theMostSpecificNamedFeatureWins() {
        val building = Tapped(Group.BUILDING, mapOf("name" to "Block A"), Geometry.Area(listOf(LngLat(9.9, 49.9), LngLat(10.1, 50.1))))
        val landuse = Tapped(Group.LANDUSE, mapOf("name" to "Riverside Retail Park", "class" to "retail"), Geometry.Area(listOf(LngLat(9.8, 49.8), LngLat(10.2, 50.2))))
        val point = poi("Greggs", subclass = "bakery", lon = 10.05, lat = 50.05)
        // POI over landuse over building, whatever order they come back in.
        val place = MapFeatureTap.resolve(listOf(building, landuse, point), tap)!!
        assertEquals("Greggs", place.name)
        // Drop the POI: landuse beats the building.
        assertEquals("Riverside Retail Park", MapFeatureTap.resolve(listOf(building, landuse), tap)!!.name)
    }

    @Test
    fun withinAGroupTheNearestHitWins() {
        val near = poi("Near", subclass = "fuel", lon = 10.001, lat = 50.001)
        val far = poi("Far", subclass = "fuel", lon = 10.05, lat = 50.05)
        assertEquals("Near", MapFeatureTap.resolve(listOf(far, near), tap)!!.name)
    }

    @Test
    fun nameFollowsTheStylesEnglishThenLatinThenLocalOrder() {
        val props = mapOf("name" to "北京", "name:latin" to "Beijing", "name:en" to "Peking", "class" to "city")
        assertEquals("Peking", MapFeatureTap.resolve(listOf(Tapped(Group.PLACE, props, Geometry.At(LngLat(10.0, 50.0)))), tap)!!.name)
        val latinOnly = mapOf("name" to "北京", "name:latin" to "Beijing", "class" to "city")
        assertEquals("Beijing", MapFeatureTap.resolve(listOf(Tapped(Group.PLACE, latinOnly, Geometry.At(LngLat(10.0, 50.0)))), tap)!!.name)
    }

    @Test
    fun anUnnamedOrEmptyTapResolvesToNothing() {
        assertNull(MapFeatureTap.resolve(emptyList(), tap))
        val unnamed = Tapped(Group.POI, mapOf("class" to "fuel"), Geometry.At(LngLat(10.0, 50.0)))
        val blank = Tapped(Group.POI, mapOf("name" to "   "), Geometry.At(LngLat(10.0, 50.0)))
        assertNull(MapFeatureTap.resolve(listOf(unnamed, blank), tap))
    }

    private fun hit(name: String, lon: Double, lat: Double, details: org.orbitmaps.app.places.PlaceDetails?, matched: String? = null, online: Boolean = false) =
        org.orbitmaps.app.search.PlaceHit(name, "office", lon, lat, rank = 50, distanceM = 0.0, matchedName = matched, online = online, details = details)

    @Test
    fun aTappedPlaceGetsTheDetailsTheSearchIndexHoldsForIt() {
        // WeWork tapped on the map: the tiles say only its name; the offline index has its phone and website.
        val wework = org.orbitmaps.app.Place("WeWork Two Horizon Center", "office", LngLat(77.0890, 28.4560))
        val known = org.orbitmaps.app.places.PlaceDetails(phone = "+91 124 000 0000", website = "wework.co.in", openingHours = "Mo-Fr 09:00-19:00")
        val hits = listOf(
            // Same name across the city: not this one.
            hit("WeWork Two Horizon Center", 77.2090, 28.6139, org.orbitmaps.app.places.PlaceDetails(phone = "+91 11 1111 1111")),
            hit("wework two horizon center", 77.0895, 28.4563, known),
            // Nearer, but another place.
            hit("Two Horizon Center", 77.0890, 28.4560, org.orbitmaps.app.places.PlaceDetails(phone = "+91 124 999 9999")),
        )
        assertEquals(known, MapFeatureTap.details(wework, hits))
        // Matched by one of its other names.
        val alt = listOf(hit("वीवर्क", 77.0891, 28.4561, known, matched = "WeWork Two Horizon Center"))
        assertEquals(known, MapFeatureTap.details(wework, alt))
    }

    @Test
    fun noDetailsFromAnotherPlaceAFarOneOrAnOnlineHit() {
        val cafe = org.orbitmaps.app.Place("Blue Tokai", "food", LngLat(77.0, 28.5))
        val d = org.orbitmaps.app.places.PlaceDetails(phone = "1")
        assertNull(MapFeatureTap.details(cafe, emptyList()))
        assertNull(MapFeatureTap.details(cafe, listOf(hit("Blue Tokai", 77.0, 28.5, null))))
        assertNull(MapFeatureTap.details(cafe, listOf(hit("Blue Tokai", 77.01, 28.5, d)))) // about 1 km away
        assertNull(MapFeatureTap.details(cafe, listOf(hit("Blue Tokai", 77.0, 28.5, d, online = true))))
        assertNull(MapFeatureTap.details(cafe, listOf(hit("Third Wave", 77.0, 28.5, d))))
    }
}
