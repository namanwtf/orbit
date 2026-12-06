package org.orbitmaps.app.search

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchResultTextTest {
    @Test
    fun offlineLeadsWithKindThenDistance() {
        assertEquals(
            "Fuel · 1.2 km",
            searchResultSubtitle(online = false, kindLabel = "Fuel", matchedName = null, detail = null, distance = "1.2 km"),
        )
    }

    @Test
    fun offlineIncludesMatchedNameAndDetailInOrder() {
        assertEquals(
            "City · Gurugram · Haryana, India · 40 km",
            searchResultSubtitle(online = false, kindLabel = "City", matchedName = "Gurugram", detail = "Haryana, India", distance = "40 km"),
        )
    }

    @Test
    fun onlineHitIsMarkedOnlineWithTheDistanceBeforeTheLongDetail() {
        assertEquals(
            "Online · Restaurant · 300 m · Futian, Shenzhen",
            searchResultSubtitle(online = true, kindLabel = "Restaurant", matchedName = "ignored", detail = "Futian, Shenzhen", distance = "300 m"),
        )
    }

    @Test
    fun blankAndNullPartsAreDropped() {
        assertEquals("Hospital", searchResultSubtitle(online = false, kindLabel = "Hospital", matchedName = "", detail = "  ", distance = null))
        assertEquals("", searchResultSubtitle(online = false, kindLabel = null, matchedName = null, detail = null, distance = null))
        assertEquals("Online", searchResultSubtitle(online = true, kindLabel = " ", matchedName = null, detail = null, distance = null))
    }

    @Test
    fun partsAreTrimmed() {
        assertEquals(
            "Café · 500 m",
            searchResultSubtitle(online = false, kindLabel = "  Café ", matchedName = null, detail = null, distance = " 500 m "),
        )
    }
}
