package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

/** No 0 m routes from the map centre or to where you already are (report F3, F7). */
class RouteOriginTest {
    private val rijksmuseum = LngLat(4.8852, 52.36)
    private val dam = LngLat(4.8922, 52.3731)
    private val fewMetresAway = LngLat(4.88525, 52.36005)

    @Test
    fun withAFixTheRouteStartsThere() {
        val o = RouteOrigin.pick(dam, rijksmuseum, rijksmuseum, hasStops = false, hasPermission = true)
        assertEquals(RouteOrigin.Choice.Start(dam, fromFix = true), o)
    }

    @Test
    fun directionsToWhereYouAreAreRefused() {
        assertEquals(RouteOrigin.Choice.Refuse(RouteOrigin.ALREADY_HERE), RouteOrigin.pick(fewMetresAway, null, rijksmuseum, hasStops = false, hasPermission = true))
        // With stops on the way, coming back to the start is a real trip.
        assertTrue(RouteOrigin.pick(fewMetresAway, null, rijksmuseum, hasStops = true, hasPermission = true) is RouteOrigin.Choice.Start)
    }

    @Test
    fun withoutAFixTheMapCentreOnThePlaceIsNotAStart() {
        // The place card centred the map on the destination: a route from there is 0 m.
        assertEquals(
            RouteOrigin.Choice.Refuse(RouteOrigin.NO_LOCATION),
            RouteOrigin.pick(null, rijksmuseum, rijksmuseum, hasStops = false, hasPermission = false),
        )
        assertEquals(
            RouteOrigin.Choice.Refuse(RouteOrigin.NO_FIX_YET),
            RouteOrigin.pick(null, fewMetresAway, rijksmuseum, hasStops = false, hasPermission = true),
        )
        assertEquals(RouteOrigin.Choice.Refuse(RouteOrigin.NO_FIX_YET), RouteOrigin.pick(null, null, rijksmuseum, hasStops = false, hasPermission = true))
        // Stops do not make the map centre on the destination a start either.
        assertTrue(RouteOrigin.pick(null, rijksmuseum, rijksmuseum, hasStops = true, hasPermission = false) is RouteOrigin.Choice.Refuse)
    }

    @Test
    fun withoutAFixAMapMovedToAStartIsUsed() {
        assertEquals(RouteOrigin.Choice.Start(dam, fromFix = false), RouteOrigin.pick(null, dam, rijksmuseum, hasStops = false, hasPermission = false))
    }

    @Test
    fun theMessagesSayWhatToDo() {
        assertTrue(RouteOrigin.NO_LOCATION.startsWith("Turn on location to start from where you are"))
        assertTrue(RouteOrigin.NO_FIX_YET.contains("move the map to your starting point"))
    }

    @Test
    fun aRouteOfAFewMetresIsNotStarted() {
        assertTrue(RouteOrigin.tooShort(0.0, hasStops = false))
        assertTrue(RouteOrigin.tooShort(12.0, hasStops = false))
        assertFalse(RouteOrigin.tooShort(12.0, hasStops = true))
        assertFalse(RouteOrigin.tooShort(450.0, hasStops = false))
    }

    @Test
    fun onlyARecentFixStartsATripFromAShortcut() {
        val now = 1_000_000L
        assertFalse(RouteOrigin.freshFix(null, now))
        assertTrue(RouteOrigin.freshFix(now - 2_000, now))
        assertFalse(RouteOrigin.freshFix(now - 6 * 3_600_000L, now))
        assertFalse(RouteOrigin.freshFix(now - RouteOrigin.FRESH_FIX_MS - 1, now))
    }
}
