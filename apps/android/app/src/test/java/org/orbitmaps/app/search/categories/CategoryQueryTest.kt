package org.orbitmaps.app.search.categories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The search box opens the nearby list only for a query that is a category and nothing more. */
class CategoryQueryTest {
    @Test
    fun categoryWordsAndTheirPlurals() {
        assertEquals(SearchCategory.ATM, CategoryQuery.match("atm"))
        assertEquals(SearchCategory.ATM, CategoryQuery.match("ATMs"))
        assertEquals(SearchCategory.PHARMACY, CategoryQuery.match("Pharmacy"))
        assertEquals(SearchCategory.PHARMACY, CategoryQuery.match("pharmacies"))
        assertEquals(SearchCategory.PHARMACY, CategoryQuery.match("chemists"))
        assertEquals(SearchCategory.COFFEE, CategoryQuery.match("café"))
        assertEquals(SearchCategory.COFFEE, CategoryQuery.match("Cafes"))
        assertEquals(SearchCategory.FUEL, CategoryQuery.match("petrol pumps"))
        assertEquals(SearchCategory.FUEL, CategoryQuery.match("Gas station"))
        assertEquals(SearchCategory.EV_CHARGING, CategoryQuery.match("EV charging"))
        assertEquals(SearchCategory.TOILETS, CategoryQuery.match("restroom"))
        assertEquals(SearchCategory.HOSPITAL, CategoryQuery.match("hospitals"))
        assertEquals(SearchCategory.COWORKING, CategoryQuery.match("co-working"))
    }

    @Test
    fun nearMeWordsAreDropped() {
        assertEquals(SearchCategory.PHARMACY, CategoryQuery.match("pharmacy near me"))
        assertEquals(SearchCategory.ATM, CategoryQuery.match("  ATM nearby "))
        assertEquals(SearchCategory.ATM, CategoryQuery.match("nearest atm"))
        assertEquals(SearchCategory.FUEL, CategoryQuery.match("find a petrol station near me"))
        assertEquals(SearchCategory.SUPERMARKET, CategoryQuery.match("supermarkets around here"))
        assertEquals(SearchCategory.HOSPITAL, CategoryQuery.match("hospital, near me?"))
    }

    @Test
    fun ordinaryPlaceSearchesStayPlaceSearches() {
        assertNull(CategoryQuery.match(""))
        assertNull(CategoryQuery.match("   "))
        assertNull(CategoryQuery.match("a"))
        assertNull(CategoryQuery.match("at"))
        assertNull(CategoryQuery.match("near me"))
        assertNull(CategoryQuery.match("Apollo Pharmacy"))
        assertNull(CategoryQuery.match("ATM Street"))
        assertNull(CategoryQuery.match("Vondelpark"))
        assertNull(CategoryQuery.match("Central Hospital Road"))
        assertNull(CategoryQuery.match("pharm"))
    }
}
