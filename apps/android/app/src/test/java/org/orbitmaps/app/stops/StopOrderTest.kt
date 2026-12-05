package org.orbitmaps.app.stops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class StopOrderTest {
    private val start = LngLat(0.0, 0.0)
    private val dest = LngLat(1.0, 0.0)

    private fun p(x: Double, y: Double = 0.0) = LngLat(x, y)

    @Test
    fun fewStopsStayAsGiven() {
        assertEquals(emptyList<Int>(), StopOrder.optimise(start, emptyList(), dest))
        assertEquals(listOf(0), StopOrder.optimise(start, listOf(p(0.5)), dest))
    }

    @Test
    fun sortsStopsOnALineFromTheStartToTheDestination() {
        val stops = listOf(p(0.6), p(0.2), p(0.8), p(0.4))
        val order = StopOrder.optimise(start, stops, dest)
        assertEquals(listOf(1, 3, 0, 2), order)
    }

    @Test
    fun theResultIsAPermutationAndNeverLonger() {
        val rnd = java.util.Random(7)
        repeat(30) {
            val n = 3 + rnd.nextInt(5)
            val stops = List(n) { p(rnd.nextDouble(), rnd.nextDouble()) }
            val order = StopOrder.optimise(start, stops, dest)
            assertEquals(stops.indices.toSet(), order.toSet())
            assertEquals(n, order.size)
            val before = StopOrder.length(start, stops, dest, stops.indices.toList())
            val after = StopOrder.length(start, stops, dest, order)
            assertTrue(after <= before + 1e-6)
        }
    }

    @Test
    fun anOrderThatIsAlreadyBestIsKept() {
        val stops = listOf(p(0.2), p(0.5), p(0.8))
        assertEquals(listOf(0, 1, 2), StopOrder.optimise(start, stops, dest))
    }

    @Test
    fun twoOptUntanglesACrossing() {
        // A square tour that crosses itself in the given order.
        val stops = listOf(p(0.2, 0.0), p(0.8, 0.5), p(0.8, 0.0), p(0.2, 0.5))
        val order = StopOrder.optimise(start, stops, p(1.0, 0.5))
        val before = StopOrder.length(start, stops, p(1.0, 0.5), stops.indices.toList())
        val after = StopOrder.length(start, stops, p(1.0, 0.5), order)
        assertTrue(after < before)
    }
}
