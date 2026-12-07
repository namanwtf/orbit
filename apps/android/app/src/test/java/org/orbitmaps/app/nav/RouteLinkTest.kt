package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.location.fusion.Scenarios

/** When the dotted link from the car to the route shows (nav/RouteLink). */
class RouteLinkTest {
    private val origin = LngLat(77.326, 28.570)
    private fun p(e: Double, n: Double) = Scenarios.offset(origin, e, n)

    /** The new route starts on the road at the origin; the car is [e] m east of it, off the line. */
    private fun RouteLink.at(route: Any?, e: Double, onLine: Boolean = false, n: Double = 0.0) =
        update(route, p(e, n), onLine) { p(0.0, 0.0) }

    @Test
    fun aCarInACarParkAfterARerouteIsLinkedToTheStartOfTheRoute() {
        val link = RouteLink()
        val route = Any()
        val line = link.at(route, 60.0)
        assertNotNull(line)
        assertEquals(2, line!!.size)
        assertEquals(p(60.0, 0.0), line[0])
        assertEquals(p(0.0, 0.0), line[1])
    }

    @Test
    fun notWithinFifteenMetresAndGoneWithinTen() {
        val link = RouteLink()
        val route = Any()
        assertNull("close by: no link", link.at(route, 12.0))
        assertNotNull(link.at(route, 18.0))
        // Shown: it stays until the car is within 10 m (no blinking around 15 m).
        assertNotNull(link.at(route, 13.0))
        assertNull(link.at(route, 9.0))
        assertNull(link.at(route, 14.0))
    }

    @Test
    fun onceTheCarIsOnTheLineItIsGoneForTheRestOfTheRoute() {
        val link = RouteLink()
        val route = Any()
        assertNotNull(link.at(route, 50.0))
        assertNull("on the line: faded out", link.at(route, 5.0, onLine = true))
        // Later on the same route, beside it (a service road 35 m away, the car drawn there): never again.
        for (i in 1..30) assertNull(link.at(route, 35.0, n = i * 15.0))
        // A new route (a reroute from a car park again) starts afresh.
        assertNotNull(link.at(Any(), 60.0))
    }

    @Test
    fun neverWhileDrivingTheRoute() {
        val link = RouteLink()
        val route = Any()
        for (i in 0..100) {
            assertNull(link.update(route, p(3.0, i * 14.0), onLine = true) { p(0.0, i * 14.0) })
        }
    }

    @Test
    fun hiddenOutsideNavigationAndWithoutAPosition() {
        val link = RouteLink()
        assertNull(link.at(null, 80.0))
        assertNull(link.update(Any(), null, onLine = false) { p(0.0, 0.0) })
        val route = Any()
        assertNotNull(link.at(route, 80.0))
        // Arrived or ended (no route): hidden; the same route again does not forget it was shown.
        assertNull(link.at(null, 80.0))
        assertNull(link.update(route, p(80.0, 0.0), onLine = false) { null })
    }

    @Test
    fun theStartIsOnlyMeasuredWhileTheCarIsApart() {
        val link = RouteLink()
        val route = Any()
        var asked = 0
        link.update(route, p(0.0, 0.0), onLine = true) { asked++; p(0.0, 0.0) }
        repeat(50) { link.update(route, p(0.0, it * 10.0), onLine = true) { asked++; p(0.0, 0.0) } }
        assertEquals(0, asked)
    }
}
