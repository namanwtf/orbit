package org.orbitmaps.app.transit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class MotisLiveTransitTest {
    private val from = LngLat(lon = 4.9, lat = 52.37)
    private val to = LngLat(lon = 4.89, lat = 52.36)
    private val depart = java.time.Instant.parse("2026-03-02T08:04:00Z").epochSecond

    @Test
    fun buildsTheV5PlanQueryWithCoordinatesAndTime() {
        val url = MotisLiveTransit.planUrl("https://api.transitous.org/api", from, to, depart)!!
        assertTrue(url.encodedPath.endsWith("/api/v5/plan"))
        // lat,lon order, matching apps/web/src/transit/motis.ts.
        assertEquals("52.37,4.9", url.queryParameter("fromPlace"))
        assertEquals("52.36,4.89", url.queryParameter("toPlace"))
        assertEquals("2026-03-02T08:04:00Z", url.queryParameter("time"))
        assertEquals("false", url.queryParameter("arriveBy"))
    }

    @Test
    fun trailingSlashOnTheBaseIsHandled() {
        val url = MotisLiveTransit.planUrl("https://example.org/api/", from, to, depart)!!
        assertTrue(url.encodedPath.endsWith("/api/v5/plan"))
    }

    @Test
    fun blankOrNonWebBaseGivesNoUrl() {
        assertNull(MotisLiveTransit.planUrl("", from, to, depart))
        assertNull(MotisLiveTransit.planUrl("   ", from, to, depart))
        assertNull(MotisLiveTransit.planUrl("not a url", from, to, depart))
    }

    @Test
    fun carriesNothingPersonalInTheQuery() {
        val url = MotisLiveTransit.planUrl("https://api.transitous.org/api", from, to, depart)!!
        // Only the trip's two coordinates, the time and arriveBy are sent — nothing else.
        assertEquals(setOf("fromPlace", "toPlace", "time", "arriveBy"), url.queryParameterNames)
    }
}
