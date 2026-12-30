package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarUnderDeckTest {
    // A square deck covering the unit box [0,1]x[0,1], at true-scale top [top] metres.
    private fun deck(top: Double, key: String = "trunk/1"): RouteRibbon.Deck =
        RouteRibbon.Deck(listOf(doubleArrayOf(0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0, 0.0, 0.0)), top, key)

    // The level-1 and level-2 deck tops the pack builder produces, one OSM level apart.
    private val level1 = DeckHeight.topM("trunk", 1) // 11 m
    private val level2 = DeckHeight.topM("trunk", 2) // 16 m

    @Test
    fun carOnTheGroundUnderAnOverheadDeckFades() {
        // A deck overhead and the car on the ground beneath it (surface 0): under.
        assertTrue(CarUnderDeck.under(listOf(deck(level1)), 0.5, 0.5, 0.0))
        // Opacity is the dimmed value there, full otherwise.
        assertEquals(CarUnderDeck.UNDER_OPACITY, CarUnderDeck.opacity(true), 0f)
        assertEquals(CarUnderDeck.CLEAR_OPACITY, CarUnderDeck.opacity(false), 0f)
    }

    @Test
    fun carOnTheDeckItDrivesDoesNotFade() {
        // The car rides this very deck: its surface equals the deck top, clearance ~0, not under.
        assertFalse(CarUnderDeck.under(listOf(deck(level1)), 0.5, 0.5, level1))
        // A lower deck one level up still fades a car on the level-1 deck.
        assertTrue(CarUnderDeck.under(listOf(deck(level2)), 0.5, 0.5, level1))
    }

    @Test
    fun carBesideOrOutsideTheDeckDoesNotFade() {
        // Point outside the deck polygon: not under, however high the deck.
        assertFalse(CarUnderDeck.under(listOf(deck(level2)), 2.0, 2.0, 0.0))
        assertFalse(CarUnderDeck.under(listOf(deck(level2)), 0.5, 1.5, 0.0))
    }

    @Test
    fun noDecksNeverFades() {
        assertFalse(CarUnderDeck.under(emptyList(), 0.5, 0.5, 0.0))
    }

    @Test
    fun aDeckBelowOrLevelWithTheCarDoesNotFade() {
        // A deck at or just below the car's own surface (another carriageway at the same level) is not overhead.
        assertFalse(CarUnderDeck.under(listOf(deck(level1)), 0.5, 0.5, level1))
        assertFalse(CarUnderDeck.under(listOf(deck(level1 - 1.0)), 0.5, 0.5, level1))
        // Just short of one clearance above: still not overhead.
        assertFalse(CarUnderDeck.under(listOf(deck(level1 + CarUnderDeck.MIN_CLEARANCE_M - 0.01)), 0.5, 0.5, level1))
        // At exactly one clearance above: overhead.
        assertTrue(CarUnderDeck.under(listOf(deck(level1 + CarUnderDeck.MIN_CLEARANCE_M)), 0.5, 0.5, level1))
    }

    @Test
    fun amongManyDecksOnlyOneOverheadIsEnough() {
        val decks = listOf(
            deck(level1, "own"),      // the deck the car drives on (surface = level1): not overhead
            deck(1.0, "beneath"),     // a deck below the car: not overhead
            deck(level2, "crossing"), // a deck one level up crossing over: overhead
        )
        assertTrue(CarUnderDeck.under(decks, 0.5, 0.5, level1))
        // With the crossing deck gone, nothing is overhead.
        assertFalse(CarUnderDeck.under(decks.dropLast(1), 0.5, 0.5, level1))
    }

    @Test
    fun aNaNSurfaceCountsAsTheGround() {
        // Before the first fix the car's along is NaN; treat it as on the ground.
        assertTrue(CarUnderDeck.under(listOf(deck(level1)), 0.5, 0.5, Double.NaN))
        assertFalse(CarUnderDeck.under(listOf(deck(1.0)), 0.5, 0.5, Double.NaN))
    }
}
