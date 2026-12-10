package org.orbitmaps.app.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.search.categories.CategoryPlace
import org.orbitmaps.app.search.categories.SearchCategory

/** The GeoJSON [CategoryPinMarkers] feeds the map source (the layer and the sprites need a device). */
class CategoryPinMarkersTest {
    @Test
    fun noPinsIsTheSharedEmptyCollection() {
        assertSame(CategoryPinMarkers.EMPTY, CategoryPinMarkers.features(emptyList()))
    }

    @Test
    fun aFeaturePerPinWithIndexRankSpriteAndName() {
        val places = listOf(
            CategoryPlace("Bank \"Noord\"", null, LngLat(4.9001, 52.3702), null, SearchCategory.ATM),
            CategoryPlace("ATM", null, LngLat(4.91, 52.38), null, SearchCategory.ATM),
        )
        val features = JSONObject(CategoryPinMarkers.features(places)).getJSONArray("features")
        assertEquals(2, features.length())
        val first = features.getJSONObject(0)
        val props = first.getJSONObject("properties")
        assertEquals(0, props.getInt("i"))
        assertEquals(0, props.getInt("r"))
        assertEquals("atm", props.getString("c"))
        assertEquals("Bank \"Noord\"", props.getString("name"))
        val xy = first.getJSONObject("geometry").getJSONArray("coordinates")
        assertEquals(4.9001, xy.getDouble(0), 1e-9)
        assertEquals(52.3702, xy.getDouble(1), 1e-9)
        assertEquals(1, features.getJSONObject(1).getJSONObject("properties").getInt("i"))
    }

    @Test
    fun everyCategoryHasItsOwnSprite() {
        val ids = SearchCategory.entries.map(CategoryPinMarkers::imageId)
        assertEquals(ids.size, ids.toSet().size)
        assertEquals("orbit-category-ev_charging", CategoryPinMarkers.imageId(SearchCategory.EV_CHARGING))
        // The layer builds the sprite name from the feature's "c": the two must agree.
        val c = JSONObject(CategoryPinMarkers.features(listOf(CategoryPlace("x", null, LngLat(0.0, 0.0), null, SearchCategory.EV_CHARGING))))
            .getJSONArray("features").getJSONObject(0).getJSONObject("properties").getString("c")
        assertEquals("orbit-category-ev_charging", "orbit-category-$c")
    }
}
