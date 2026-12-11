package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.location.fusion.Scenarios
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DeviationKind
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.TripProgress
import uniffi.ferrostar.TripState
import uniffi.ferrostar.TripSummary
import uniffi.ferrostar.UserLocation
import java.time.Instant

/**
 * The turn card's "Rerouting…" and the car's off-route state follow the app's own judgement
 * (OffRouteJudge, the reroute gate), not Ferrostar's "completely off the route".
 */
class RerouteShownTest {
    private val origin = LngLat(77.326, 28.570)
    private val a = GeographicCoordinate(origin.lat, origin.lon)
    private val b = Scenarios.offset(origin, 0.0, 2_000.0).let { GeographicCoordinate(it.lat, it.lon) }
    private val step = RouteStep(
        geometry = listOf(a, b), distance = 2_000.0, duration = 200.0, roadName = "Expressway", exits = emptyList(),
        instruction = "", visualInstructions = emptyList(), spokenInstructions = emptyList(), annotations = null,
        incidents = emptyList(), drivingSide = DrivingSide.LEFT, roundaboutExitNumber = null,
    )
    private val info = RouteInfo(Route(listOf(a, b), BoundingBox(a, b), 2_000.0, emptyList(), listOf(step)), 0)

    private fun trip(deviation: RouteDeviation, at: LngLat = Scenarios.offset(origin, 60.0, 500.0)) = TripState.Navigating(
        currentStepGeometryIndex = 0uL,
        userLocation = UserLocation(GeographicCoordinate(at.lat, at.lon), 8.0, null, Instant.ofEpochMilli(1_000), null),
        snappedUserLocation = UserLocation(a, 8.0, null, Instant.ofEpochMilli(1_000), null),
        remainingSteps = listOf(step),
        remainingWaypoints = emptyList(),
        progress = TripProgress(1_500.0, 1_500.0, 150.0, 150.0),
        summary = TripSummary(0.0, 0.0, java.util.Date(), null),
        deviation = deviation,
        visualInstruction = null,
        spokenInstruction = null,
        annotationJson = null,
    )

    private val completelyOff = RouteDeviation.Deviation(DeviationKind.CompletelyOffRoute(60.0))

    @Test
    fun ferrostarOffButTheJudgeKeepsTheCarOnTheRoute() {
        val fresh = HudState.from(trip(completelyOff), info, null)
        // What the turn card used to say "Rerouting…" on.
        assertTrue(fresh.offRoute)
        val shown = RerouteShown.hud(fresh) { false }
        assertFalse("the car is on its route by the app's judgement", shown.offRoute)
        // No reroute was asked for, none is being fetched: no "Rerouting…".
        assertFalse(RerouteShown.card(recalculating = false, asked = false, offRoute = shown.offRoute))
        // Even with a reroute asked for earlier on this route: the car the judge keeps on it gets none.
        assertFalse(RerouteShown.card(recalculating = false, asked = true, offRoute = shown.offRoute))
    }

    @Test
    fun offByBothCountsButTheCardWaitsForTheRequest() {
        val fresh = HudState.from(trip(completelyOff), info, null)
        val shown = RerouteShown.hud(fresh) { true }
        assertSame(fresh, shown)
        assertTrue("the car is drawn off the route", shown.offRoute)
        // Off the route, the reroute gate still counting: guidance has not asked for a new route yet.
        assertFalse(RerouteShown.card(recalculating = false, asked = false, offRoute = true))
        // Asked for, and still off (a reroute that found nothing, tried again as the car moves on).
        assertTrue(RerouteShown.card(recalculating = false, asked = true, offRoute = true))
        // Being fetched: always.
        assertTrue(RerouteShown.card(recalculating = true, asked = false, offRoute = false))
        assertTrue(RerouteShown.card(recalculating = true, asked = true, offRoute = true))
    }

    @Test
    fun theJudgeIsOnlyAskedWhenFerrostarFindsTheCarOff() {
        var asked = 0
        for (d in listOf(RouteDeviation.NoDeviation, RouteDeviation.Deviation(DeviationKind.OffStepOnRoute(30.0)))) {
            val fresh = HudState.from(trip(d), info, null)
            assertFalse(fresh.offRoute)
            assertSame(fresh, RerouteShown.hud(fresh) { asked++; true })
        }
        assertTrue("never measured on an ordinary fix", asked == 0)
        assertFalse(RerouteShown.card(recalculating = false, asked = false, offRoute = false))
    }

    @Test
    fun theNotificationCarAndVoiceAskTheJudgeOnlyAfterAReroute() {
        var measured = 0
        val judge = { measured++; true }
        // Nothing asked, nothing fetched: an ordinary fix measures nothing.
        assertFalse(RerouteShown.card(recalculating = false, asked = false, offRoute = judge))
        // Being fetched: rerouting whatever the judge would say, without asking it.
        assertTrue(RerouteShown.card(recalculating = true, asked = true, offRoute = judge))
        assertTrue("not measured", measured == 0)
        // Asked for and none on its way: the judge decides, as for the turn card.
        assertTrue(RerouteShown.card(recalculating = false, asked = true, offRoute = judge))
        assertFalse(RerouteShown.card(recalculating = false, asked = true) { false })
        assertTrue(measured == 1)
    }

    @Test
    fun theLineInPlaceOfTheOldManeuver() {
        assertEquals(null, RerouteShown.line(rerouting = false, failed = false))
        // A failure left over from earlier says nothing once the car is guided again.
        assertEquals(null, RerouteShown.line(rerouting = false, failed = true))
        assertEquals("Rerouting…", RerouteShown.line(rerouting = true, failed = false))
        assertEquals("Can't find a new route here", RerouteShown.line(rerouting = true, failed = true))
    }
}
