package org.orbitmaps.app.search.categories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaceKindIconTest {
    @Test
    fun searchIndexKindsMapToACategoryIcon() {
        assertEquals(SearchCategory.FUEL, PlaceKindIcon.categoryOf("fuel"))
        assertEquals(SearchCategory.FOOD, PlaceKindIcon.categoryOf("food"))
        assertEquals(SearchCategory.HOSPITAL, PlaceKindIcon.categoryOf("hospital"))
        assertEquals(SearchCategory.SUPERMARKET, PlaceKindIcon.categoryOf("mall"))
        assertEquals(SearchCategory.SUPERMARKET, PlaceKindIcon.categoryOf("shop"))
    }

    @Test
    fun categoryPlaceLabelsMapToTheirOwnIcon() {
        assertEquals(SearchCategory.COFFEE, PlaceKindIcon.categoryOf("Café"))
        assertEquals(SearchCategory.FOOD, PlaceKindIcon.categoryOf("Restaurant"))
        assertEquals(SearchCategory.EV_CHARGING, PlaceKindIcon.categoryOf("Charging station"))
        assertEquals(SearchCategory.PARKING, PlaceKindIcon.categoryOf("Parking"))
        assertEquals(SearchCategory.ATM, PlaceKindIcon.categoryOf("ATM"))
    }

    @Test
    fun matchingIgnoresCaseAndSurroundingSpace() {
        assertEquals(SearchCategory.FUEL, PlaceKindIcon.categoryOf("  FUEL  "))
        assertEquals(SearchCategory.COFFEE, PlaceKindIcon.categoryOf("café"))
    }

    @Test
    fun kindsWithNoCategoryFallBackToNull() {
        assertNull(PlaceKindIcon.categoryOf(null))
        assertNull(PlaceKindIcon.categoryOf(""))
        assertNull(PlaceKindIcon.categoryOf("city"))
        assertNull(PlaceKindIcon.categoryOf("hotel"))
        assertNull(PlaceKindIcon.categoryOf("Dropped pin"))
    }
}
