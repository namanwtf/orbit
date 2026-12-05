package org.orbitmaps.app.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.places.PlaceRole
import org.orbitmaps.app.places.PlacesData
import org.orbitmaps.app.places.RecentPlace
import org.orbitmaps.app.places.SavedPlace

class CarPlaceRowsTest {
    private fun saved(id: String, name: String, lat: Double, role: PlaceRole, at: Long = 1L, kind: String? = null) =
        SavedPlace(id, name, kind, lat, 5.0, role, at)

    private fun recent(name: String, lat: Double, at: Long = 1L, kind: String? = null) = RecentPlace(name, kind, lat, 5.0, at)

    @Test
    fun homeAndWorkComeFirst() {
        val data = PlacesData(
            saved = listOf(
                saved("a", "Cafe", 52.00, PlaceRole.STARRED, kind = "cafe"),
                saved("b", "Keizersgracht 1", 52.10, PlaceRole.HOME),
                saved("c", "Office", 52.20, PlaceRole.WORK),
            ),
        )
        val rows = CarPlaceRows.of(data)
        assertEquals(listOf("Home", "Work", "Cafe"), rows.map { it.title })
        assertEquals("Keizersgracht 1", rows[0].subtitle)
        assertEquals("Office", rows[1].subtitle)
        assertEquals("Cafe", rows[2].subtitle)
        assertEquals("Keizersgracht 1", rows[0].name)
    }

    @Test
    fun aHomeNamedHomeReadsAsAnInstruction() {
        val rows = CarPlaceRows.of(PlacesData(saved = listOf(saved("a", "Home", 52.0, PlaceRole.HOME))))
        assertEquals("Navigate home", rows.single().subtitle)
    }

    @Test
    fun starredNewestFirstThenRecents() {
        val data = PlacesData(
            saved = listOf(saved("a", "Old star", 52.00, PlaceRole.STARRED, at = 1), saved("b", "New star", 52.01, PlaceRole.STARRED, at = 9)),
            recents = listOf(recent("Recent one", 52.5, kind = "fuel"), recent("Recent two", 52.6)),
        )
        val rows = CarPlaceRows.of(data)
        assertEquals(listOf("New star", "Old star", "Recent one", "Recent two"), rows.map { it.title })
        assertEquals("Fuel", rows[2].subtitle)
        assertEquals("Recent", rows[3].subtitle)
    }

    @Test
    fun theSameSpotIsNotListedTwice() {
        val data = PlacesData(
            saved = listOf(saved("a", "Home", 52.0, PlaceRole.HOME)),
            recents = listOf(recent("Where I live", 52.0)),
        )
        assertEquals(1, CarPlaceRows.of(data).size)
    }

    @Test
    fun noMoreThanTheLimitAndNoRecentsWhenTheyAreOff() {
        val many = (1..20).map { recent("R$it", 40.0 + it) }
        assertEquals(CarPlaceRows.LIMIT, CarPlaceRows.of(PlacesData(recents = many)).size)
        assertEquals(2, CarPlaceRows.of(PlacesData(recents = many), limit = 2).size)
        assertTrue(CarPlaceRows.of(PlacesData(recents = many, keepRecents = false)).isEmpty())
    }

    @Test
    fun nothingSavedIsNoRows() {
        assertTrue(CarPlaceRows.of(PlacesData()).isEmpty())
    }

    @Test
    fun kindsReadAsText() {
        assertEquals("Coffee shop", CarPlaceRows.kindText("coffee_shop"))
        assertEquals("Place", CarPlaceRows.kindText("  "))
    }
}
