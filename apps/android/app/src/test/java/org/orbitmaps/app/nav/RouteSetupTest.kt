package org.orbitmaps.app.nav

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteSetupTest {
    // Identity, not equality: a reroute can return a route equal in value to the old one.
    private data class R(val id: Int)

    @Test
    fun resultsApplyOnlyToTheRouteStillBeingNavigated() {
        val first = R(1)
        val reroute = R(1)
        assertTrue(RouteSetup.applies(first, first))
        // The first route's job finishing after the reroute: dropped.
        assertFalse(RouteSetup.applies(first, reroute))
        assertTrue(RouteSetup.applies(reroute, reroute))
    }

    @Test
    fun aJobFinishingAfterTheTripEndedChangesNothing() {
        assertFalse(RouteSetup.applies(R(1), null))
    }
}
