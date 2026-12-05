package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetentSheetTest {
    private val h = DetentHeights(peek = 200f, half = 500f, full = 900f)
    private val fling = 1000f

    @Test
    fun heightsAreCappedByTheContentAndTheRoom() {
        assertEquals(DetentHeights(200f, 500f, 900f), SheetDetents.heights(200f, 500f, 900f, 1500f))
        // The screen leaves 600 px: full is the room, half and peek stay under it.
        assertEquals(DetentHeights(200f, 500f, 600f), SheetDetents.heights(200f, 500f, 900f, 600f))
        // At a large font scale the half mark is beyond the room: half and full meet.
        assertEquals(DetentHeights(300f, 400f, 400f), SheetDetents.heights(300f, 700f, 900f, 400f))
        // A short card with no marks yet: one stop at its height.
        assertEquals(DetentHeights(120f, 120f, 120f), SheetDetents.heights(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, 120f, 800f))
    }

    @Test
    fun equalHeightsAreOneStopNamedByTheHigherDetent() {
        val short = DetentHeights(200f, 400f, 400f)
        assertEquals(listOf(Detent.PEEK to 200f, Detent.FULL to 400f), short.stops())
        assertEquals(listOf(Detent.FULL to 120f), DetentHeights(120f, 120f, 120f).stops())
    }

    @Test
    fun slowReleaseSettlesOnTheNearestDetent() {
        assertEquals(Detent.PEEK, SheetDetents.settle(h, 320f, 0f, fling))
        assertEquals(Detent.HALF, SheetDetents.settle(h, 380f, 0f, fling))
        assertEquals(Detent.HALF, SheetDetents.settle(h, 690f, 200f, fling))
        assertEquals(Detent.FULL, SheetDetents.settle(h, 720f, -200f, fling))
        // Past either end (the rubber band) it comes back to that end.
        assertEquals(Detent.FULL, SheetDetents.settle(h, 980f, 0f, fling))
        assertEquals(Detent.PEEK, SheetDetents.settle(h, 150f, 0f, fling))
    }

    @Test
    fun flingGoesToTheNextDetentInItsDirection() {
        // Just above peek, flung up: half, not back to the nearer peek.
        assertEquals(Detent.HALF, SheetDetents.settle(h, 230f, 1500f, fling))
        // Just below full, flung down: half.
        assertEquals(Detent.HALF, SheetDetents.settle(h, 880f, -1500f, fling))
        // Exactly at half, flung up or down: full or peek.
        assertEquals(Detent.FULL, SheetDetents.settle(h, 500f, 1500f, fling))
        assertEquals(Detent.PEEK, SheetDetents.settle(h, 500f, -1500f, fling))
        // Nothing further: it stays at the end.
        assertEquals(Detent.FULL, SheetDetents.settle(h, 950f, 3000f, fling))
        assertEquals(Detent.PEEK, SheetDetents.settle(h, 180f, -3000f, fling))
    }

    @Test
    fun dragFollowsTheFingerInsideAndResistsOutside() {
        assertEquals(450f, SheetDetents.drag(400f, 50f, 200f, 900f), 0.001f)
        assertEquals(350f, SheetDetents.drag(400f, -50f, 200f, 900f), 0.001f)
        // Already past full: 35 % of the travel.
        assertEquals(935f, SheetDetents.drag(900f, 100f, 200f, 900f), 0.001f)
        // Crossing full in one step: free up to it, resisted beyond.
        assertEquals(900f + 50f * SheetDetents.RESISTANCE, SheetDetents.drag(850f, 100f, 200f, 900f), 0.001f)
        // Below peek it resists too, and never goes under zero.
        assertEquals(200f - 100f * SheetDetents.RESISTANCE, SheetDetents.drag(200f, -100f, 200f, 900f), 0.001f)
        assertEquals(0f, SheetDetents.drag(10f, -1000f, 200f, 900f), 0.001f)
        // Moving back towards the range is never resisted.
        assertEquals(940f, SheetDetents.drag(960f, -20f, 200f, 900f), 0.001f)
    }

    @Test
    fun handleTapStepsUpThenWrapsToTheLowest() {
        assertEquals(Detent.HALF, SheetDetents.next(h, Detent.PEEK))
        assertEquals(Detent.FULL, SheetDetents.next(h, Detent.HALF))
        assertEquals(Detent.PEEK, SheetDetents.next(h, Detent.FULL))
        // Half and full are one stop: from half the next is the lowest.
        assertEquals(Detent.PEEK, SheetDetents.next(DetentHeights(200f, 400f, 400f), Detent.HALF))
    }

    @Test
    fun bottomSlotGivesASearchListTheRoomOverARouteOrCard() {
        // Picking a stop by search: the results list must not be squeezed under the route sheet.
        assertEquals(BottomSlot.HIDDEN, BottomSlots.of(hasDestination = true, hasCard = false, searchListing = true))
        assertEquals(BottomSlot.HIDDEN, BottomSlots.of(hasDestination = false, hasCard = true, searchListing = true))
        assertEquals(BottomSlot.ROUTE, BottomSlots.of(hasDestination = true, hasCard = true, searchListing = false))
        assertEquals(BottomSlot.PLACE, BottomSlots.of(hasDestination = false, hasCard = true, searchListing = false))
        assertEquals(BottomSlot.BROWSE, BottomSlots.of(hasDestination = false, hasCard = false, searchListing = true))
        assertEquals(BottomSlot.BROWSE, BottomSlots.of(hasDestination = false, hasCard = false, searchListing = false))
        assertTrue(BottomSlots.sheet(BottomSlot.ROUTE))
        assertTrue(BottomSlots.sheet(BottomSlot.PLACE))
        assertFalse(BottomSlots.sheet(BottomSlot.HIDDEN))
        assertFalse(BottomSlots.sheet(BottomSlot.BROWSE))
    }
}
