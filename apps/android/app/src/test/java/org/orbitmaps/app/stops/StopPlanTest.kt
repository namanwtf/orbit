package org.orbitmaps.app.stops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.Place
import org.orbitmaps.app.geo.LngLat

class StopPlanTest {
    private fun place(name: String, lon: Double, lat: Double = 52.0) = Place(name, null, LngLat(lon, lat))

    private val a = place("A", 4.0)
    private val b = place("B", 4.1)
    private val c = place("C", 4.2)
    private val dest = place("Dest", 5.0)

    @Test
    fun addsToTheEndAndFirst() {
        assertEquals(listOf(a, b), StopPlan.add(listOf(a), b, dest).stops)
        assertEquals(listOf(b, a), StopPlan.addFirst(listOf(a), b, dest).stops)
        assertNull(StopPlan.add(listOf(a), b, dest).note)
    }

    @Test
    fun refusesDuplicatesAndTheDestination() {
        val same = place("A again", 4.0001)
        val dup = StopPlan.add(listOf(a), same, dest)
        assertEquals(listOf(a), dup.stops)
        assertNotNull(dup.note)
        assertFalse(dup.changed)
        assertNotNull(StopPlan.add(listOf(a), place("Dest too", 5.0), dest).note)
        assertNotNull(StopPlan.addFirst(listOf(a), same, dest).note)
    }

    @Test
    fun capsAtEightPlacesInAllWithTheDestination() {
        var stops = emptyList<Place>()
        for (i in 0 until StopPlan.MAX_STOPS) stops = StopPlan.add(stops, place("S$i", 4.0 + i * 0.1), dest).also { assertTrue(it.changed) }.stops
        assertEquals(7, stops.size)
        assertEquals(8, stops.size + 1)
        assertFalse(StopPlan.canAdd(stops.size))
        val over = StopPlan.add(stops, place("Eighth", 9.0), dest)
        assertEquals(stops, over.stops)
        assertNotNull(over.note)
        assertNotNull(StopPlan.addFirst(stops, place("Eighth", 9.0), dest).note)
    }

    @Test
    fun removesAndIgnoresABadIndex() {
        assertEquals(listOf(a, c), StopPlan.remove(listOf(a, b, c), 1))
        assertEquals(listOf(a, b), StopPlan.remove(listOf(a, b), 5))
        assertEquals(listOf(a, b), StopPlan.remove(listOf(a, b), -1))
    }

    @Test
    fun movesUpAndDownKeepingTheRest() {
        val l = listOf(a, b, c)
        assertEquals(listOf(b, a, c), StopPlan.moveBy(l, 1, -1))
        assertEquals(listOf(a, c, b), StopPlan.moveBy(l, 1, 1))
        assertEquals(l, StopPlan.moveBy(l, 0, -1))
        assertEquals(l, StopPlan.moveBy(l, 2, 1))
        assertEquals(listOf(c, a, b), StopPlan.move(l, 2, 0))
        assertEquals(l, StopPlan.move(l, 9, 0))
    }

    @Test
    fun insertsWhereThePlaceLiesAlongTheRoute() {
        assertEquals(0, StopPlan.insertIndexAlong(listOf(5_000.0, 9_000.0), 1_000.0))
        assertEquals(1, StopPlan.insertIndexAlong(listOf(5_000.0, 9_000.0), 6_000.0))
        assertEquals(2, StopPlan.insertIndexAlong(listOf(5_000.0, 9_000.0), 12_000.0))
        assertEquals(0, StopPlan.insertIndexAlong(emptyList(), 100.0))
        val x = place("X", 4.15)
        assertEquals(listOf(a, x, b), StopPlan.insert(listOf(a, b), 1, x, dest).stops)
    }

    @Test
    fun reorderNeedsAFullPermutation() {
        assertEquals(listOf(c, a, b), StopPlan.reorder(listOf(a, b, c), listOf(2, 0, 1)))
        assertEquals(listOf(a, b, c), StopPlan.reorder(listOf(a, b, c), listOf(0, 0, 1)))
        assertEquals(listOf(a, b, c), StopPlan.reorder(listOf(a, b, c), listOf(0, 1)))
    }
}
