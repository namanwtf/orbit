package org.orbitmaps.app.search.categories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.search.PlaceIndex

/**
 * The search index's "tags" section (infra/scripts/build_search_index.py) as
 * the app reads it: tags before or after the items, packs without tags, and
 * the merge with the road-features index.
 */
class CategoryIndexTest {
    private val items = """
        [
          ["Koffie Huis", "food", 4.88, 52.36, 30],
          ["Koffiehuis", "food", 4.88, 52.36, 30],
          ["De Pijp Eten", "food", 4.89, 52.355, 30],
          ["Albert Heijn", "shop", 4.881, 52.361, 25],
          ["Rabobank", "amenity", 4.883, 52.363, 25],
          ["Shell Amstel", "fuel", 4.90, 52.35, 45],
          ["Toilets", "amenity", 4.89, 52.37, 20],
          ["OLVG", "hospital", 4.92, 52.36, 60],
          ["Damrak", "road", 4.896, 52.375, 55]
        ]
    """.trimIndent()
    private val tags = """{"amenity=cafe":[0],"amenity=restaurant":[2],"shop=supermarket":[3],"amenity=bank":[4],"atm=yes":[4],"amenity=fuel":[5],"amenity=toilets":[6],"amenity=hospital":[7],"tourism=hotel":[99]}"""

    private fun names(c: CategoryCandidates, cat: SearchCategory) =
        (0 until c.size).filter { c.masks[it] and cat.bit != 0 }.map { c.names[it] }

    @Test
    fun tagsBeforeItems() {
        val idx = PlaceIndex.parse("""{"v":2,"tags":$tags,"items":$items}""")
        val c = idx.categories
        assertTrue(c.tagged)
        assertEquals(listOf("Koffie Huis"), names(c, SearchCategory.COFFEE))
        assertEquals(listOf("De Pijp Eten"), names(c, SearchCategory.FOOD))
        assertEquals(listOf("Albert Heijn"), names(c, SearchCategory.SUPERMARKET))
        assertEquals(listOf("Rabobank"), names(c, SearchCategory.ATM))
        assertEquals(listOf("Shell Amstel"), names(c, SearchCategory.FUEL))
        assertEquals(listOf("Toilets"), names(c, SearchCategory.TOILETS))
        assertEquals(listOf("OLVG"), names(c, SearchCategory.HOSPITAL))
        // only tagged main entries: the name variant and the road are not candidates
        assertEquals(7, c.size)
        // text search is unchanged
        assertEquals("Koffie Huis", idx.search("koffie", null, 1).first().name)
    }

    @Test
    fun tagsAfterItemsAreReadLikeAnOlderPack() {
        // The builder writes "tags" first; reading it after the items would mean keeping every entry.
        val after = PlaceIndex.parse("""{"v":2,"items":$items,"tags":$tags}""").categories
        val none = PlaceIndex.parse("""{"v":2,"items":$items}""").categories
        assertFalse(after.tagged)
        assertEquals(none.names.toList(), after.names.toList())
        assertEquals(none.masks.toList(), after.masks.toList())
    }

    @Test
    fun anOlderPackKeepsOnlyItsLegacyKindEntries() {
        val b = CategoryCandidates.Builder()
        assertTrue(b.wantsTags)
        b.item(0, "Damrak", "road", 4.896, 52.375)
        b.item(1, "Albert Heijn", "shop", 4.881, 52.361)
        b.item(2, "De Pijp Eten", "food", 4.89, 52.355)
        b.item(3, "OLVG", "hospital", 4.92, 52.36)
        assertFalse(b.wantsTags)
        // only the kinds an older pack can answer (food, hospital) are kept while streaming
        assertEquals(2, b.kept)
        b.tags(mapOf("shop=supermarket" to intArrayOf(1)))
        val c = b.build()
        assertFalse(c.tagged)
        assertEquals(listOf("De Pijp Eten", "OLVG"), c.names.toList())
    }

    @Test
    fun anEmptyTagsSectionMeansNoTaggedPlaces() {
        val c = PlaceIndex.parse("""{"v":2,"tags":{},"items":$items}""").categories
        assertTrue(c.tagged)
        assertEquals(0, c.size)
    }

    @Test
    fun coworkingNeedsItsTagListed() {
        // A pack built before the Coworking chip has a "tags" section without its tags: not answered,
        // so the app says an updated region adds it instead of "no coworking spaces nearby".
        val older = CategoryPlaces.build(PlaceIndex.parse("""{"v":2,"tags":$tags,"items":$items}""").categories, emptyList())
        assertTrue(older.available(SearchCategory.COFFEE))
        assertFalse(older.available(SearchCategory.COWORKING))
        // The builder lists every chip tag, with [] where the region has none: answered, and empty.
        val none = PlaceIndex.parse("""{"v":3,"tags":{"amenity=coworking_space":[],"office=coworking":[]},"items":$items}""").categories
        assertTrue(CategoryPlaces.build(none, emptyList()).available(SearchCategory.COWORKING))
        assertEquals(0, none.size)
        val some = PlaceIndex.parse("""{"v":3,"tags":{"amenity=coworking_space":[4],"office=coworking":[]},"items":$items}""").categories
        assertEquals(listOf("Rabobank"), names(some, SearchCategory.COWORKING))
        val places = CategoryPlaces.build(some, emptyList())
        assertTrue(places.available(SearchCategory.COWORKING))
        assertEquals(listOf("Rabobank"), places.nearest(SearchCategory.COWORKING, LngLat(4.88, 52.36)).map { it.place.name })
        // packs without "tags" never answer it
        assertFalse(CategoryPlaces.build(PlaceIndex.parse("""{"v":2,"items":$items}""").categories, emptyList()).available(SearchCategory.COWORKING))
    }

    @Test
    fun packWithoutTagsFallsBackToKinds() {
        val c = PlaceIndex.parse("""{"v":2,"items":$items}""").categories
        assertFalse(c.tagged)
        assertEquals(4, c.size)
        // "food" covers restaurants and cafés in packs built before tags
        assertEquals(listOf("Koffie Huis", "Koffiehuis", "De Pijp Eten"), names(c, SearchCategory.FOOD))
        assertEquals(listOf("OLVG"), names(c, SearchCategory.HOSPITAL))
        assertTrue(names(c, SearchCategory.COFFEE).isEmpty())
        val places = CategoryPlaces.build(c, emptyList())
        assertTrue(places.available(SearchCategory.FOOD))
        assertTrue(places.available(SearchCategory.HOSPITAL))
        assertFalse(places.available(SearchCategory.COFFEE))
        assertFalse(places.available(SearchCategory.TOILETS))
        // Fuel, charging and parking come from the road-features index, also in old packs
        assertFalse(places.available(SearchCategory.FUEL))
        assertTrue(CategoryPlaces.build(c, listOf(RoadFeature("fuel", LngLat(4.9, 52.3), "", ""))).available(SearchCategory.FUEL))
    }

    @Test
    fun malformedTagsAreIgnored() {
        val c = PlaceIndex.parse("""{"v":2,"tags":{"amenity=cafe":"x","amenity=toilets":[6,"y",null]},"items":$items}""").categories
        assertTrue(c.tagged)
        assertEquals(listOf("Toilets"), names(c, SearchCategory.TOILETS))
        assertTrue(names(c, SearchCategory.COFFEE).isEmpty())
    }

    @Test
    fun roadFeaturesMergeWithoutDuplicates() {
        val c = PlaceIndex.parse("""{"v":2,"tags":$tags,"items":$items}""").categories
        val features = listOf(
            // the same station as "Shell Amstel" (10 m away): one place, with no new name
            RoadFeature("fuel", LngLat(4.90012, 52.35004), "Shell", "Shell"),
            // an unnamed station: goes by its brand
            RoadFeature("fuel", LngLat(4.95, 52.33), "", "Indian Oil"),
            RoadFeature("charging", LngLat(4.91, 52.36), "", "4"),
            RoadFeature("parking", LngLat(4.89, 52.371), "", "fee,underground,capacity=200"),
            RoadFeature("camera", LngLat(4.90, 52.36), "", "maxspeed=50"),
        )
        val p = CategoryPlaces.build(c, features)
        val here = LngLat(4.90, 52.35)
        val fuel = p.nearest(SearchCategory.FUEL, here)
        assertEquals(listOf("Shell Amstel", "Indian Oil"), fuel.map { it.place.name })
        assertEquals(null, fuel[1].place.detail)
        val ev = p.nearest(SearchCategory.EV_CHARGING, here).single()
        assertEquals("Charging station", ev.place.name)
        assertEquals("4 charging points", ev.place.detail)
        val park = p.nearest(SearchCategory.PARKING, here).single()
        assertEquals("Parking", park.place.name)
        assertEquals("Paid · Underground · 200 spaces", park.place.detail)
        assertEquals(0, p.count(SearchCategory.TOILETS) - 1)
        // speed cameras are not a category
        assertEquals(c.size + 3, p.size)
    }

    @Test
    fun roadFeaturesOfOnePlaceMergeButNeighboursDoNot() {
        val p = CategoryPlaces.build(
            CategoryCandidates.EMPTY,
            listOf(
                RoadFeature("parking", LngLat(4.9000, 52.3500), "", ""),
                RoadFeature("parking", LngLat(4.9002, 52.3501), "", "free"), // ~18 m: the same car park
                RoadFeature("parking", LngLat(4.9003, 52.3500), "P1", ""),
                RoadFeature("parking", LngLat(4.9004, 52.3500), "P2", ""), // a different, named car park next door
                RoadFeature("parking", LngLat(4.9100, 52.3500), "", ""),
            ),
        )
        val hits = p.nearest(SearchCategory.PARKING, LngLat(4.9, 52.35))
        assertEquals(listOf("Parking", "P1", "P2", "Parking"), hits.map { it.place.name })
        assertEquals("Free", hits[0].place.detail) // the facts of the merged duplicate are kept
    }

    @Test
    fun compassPoints() {
        assertEquals("N", Compass.point(0.0))
        assertEquals("N", Compass.point(359.0))
        assertEquals("NE", Compass.point(40.0))
        assertEquals("E", Compass.point(95.0))
        assertEquals("SW", Compass.point(-135.0))
        assertEquals("north-west", Compass.spoken(310.0))
    }
}
