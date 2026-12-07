package org.orbitmaps.app.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.orbitmaps.app.geo.LngLat

/** How the reroute scenario reads the route back from the map (RouteOnMap.lines), on synthetic routes. */
@RunWith(AndroidJUnit4::class)
@SmallTest
class RouteOnMapTest {
    private val start = LngLat(4.90096, 52.37743)

    /** [n] points every 20 m from [from] heading [bearing]. */
    private fun line(from: LngLat, bearing: Double, n: Int) = (0 until n).map { OffRoute.offset(from, bearing, it * 20.0) }

    /** The old route heads east; the new one leaves it 100 m along, heading south. */
    private val old = line(start, 90.0, 30)
    private val fork = OffRoute.offset(start, 90.0, 100.0)
    private val new = line(OffRoute.offset(fork, 180.0, 120.0), 180.0, 30)

    private fun sample(lines: RouteOnMap.Lines, near: Int = 1, link: Int = 0) =
        RouteOnMap.Sample(lines.points, lines.onNew, lines.oldOnly, lines.drivenAlongNewM, lines.drivenPoints, link, near, 3)

    @Test
    fun theNewRouteInTheSourceIsDrawn() {
        val l = RouteOnMap.lines(route = new, driven = emptyList(), newLine = new, oldLine = old)
        assertEquals(new.size, l.onNew)
        assertEquals(0, l.oldOnly)
        assertTrue(sample(l).newRouteDrawn)
        assertTrue(sample(l).drivenUpTo(0.0))
    }

    @Test
    fun theOldRouteStillInTheSourceIsNot() {
        val l = RouteOnMap.lines(route = old, driven = emptyList(), newLine = new, oldLine = old)
        assertEquals(0, l.onNew)
        assertEquals(old.size, l.oldOnly)
        assertFalse(sample(l).newRouteDrawn)
    }

    @Test
    fun partlyUpdatedTilesAreNotTheNewRoute() {
        val l = RouteOnMap.lines(route = new.take(10) + old.drop(20), driven = emptyList(), newLine = new, oldLine = old)
        assertEquals(10, l.onNew)
        assertEquals(10, l.oldOnly)
        assertFalse(sample(l).newRouteDrawn)
    }

    @Test
    fun theOldRoutesDrivenPartDoesNotCountOnTheNewRoute() {
        // Grey on the old route only (east of the fork), far from the new route.
        val l = RouteOnMap.lines(route = new, driven = old.take(5), newLine = new, oldLine = old)
        assertEquals(0.0, l.drivenAlongNewM, 0.0)
        assertTrue(sample(l).drivenUpTo(0.0))
    }

    @Test
    fun greyAheadOfTheCarOnTheNewRouteFails() {
        // 200 m of the new route grey while the car has driven 20 m of it.
        val l = RouteOnMap.lines(route = new, driven = new.take(11), newLine = new, oldLine = old)
        // 200 m by the flat-earth offset, 1 % more along the line in great-circle metres.
        assertEquals(200.0, l.drivenAlongNewM, 4.0)
        assertFalse(sample(l).drivenUpTo(20.0))
        assertTrue(sample(l).drivenUpTo(190.0))
    }

    @Test
    fun theCarIsReachedByTheLineOrTheLink() {
        val l = RouteOnMap.lines(route = new, driven = emptyList(), newLine = new, oldLine = old)
        assertTrue(sample(l, near = 2).reachesCar)
        assertTrue(sample(l, near = 0, link = 2).reachesCar)
        assertFalse(sample(l, near = 0).reachesCar)
        assertFalse(sample(l, near = -1).reachesCar)
    }

    @Test
    fun withoutAnOldRouteNothingIsOld() {
        val l = RouteOnMap.lines(route = old, driven = emptyList(), newLine = new, oldLine = emptyList())
        assertEquals(0, l.oldOnly)
        assertEquals(0, l.onNew)
    }
}
