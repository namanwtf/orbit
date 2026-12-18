package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import uniffi.ferrostar.BoundingBox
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
 * [HudState.from] carries the ETA self-correction into [HudState.remainingSShown] (display only) and
 * leaves the router's own [HudState.remainingS] untouched, so routing, detours and arrival keep it.
 */
class HudEtaTest {
    private val a = GeographicCoordinate(52.0, 4.9)
    private val b = GeographicCoordinate(52.09, 4.9)

    private val info = RouteInfo(
        Route(
            geometry = listOf(a, b),
            bbox = BoundingBox(a, b),
            distance = 10_000.0,
            waypoints = emptyList(),
            steps = listOf(
                RouteStep(
                    geometry = listOf(a, b),
                    distance = 10_000.0,
                    duration = 500.0,
                    roadName = "Straight",
                    exits = emptyList(),
                    instruction = "",
                    visualInstructions = emptyList(),
                    spokenInstructions = emptyList(),
                    annotations = null,
                    incidents = emptyList(),
                    drivingSide = DrivingSide.RIGHT,
                    roundaboutExitNumber = null,
                ),
            ),
        ),
        0,
    )

    private fun loc() = UserLocation(a, 5.0, null, Instant.ofEpochMilli(1_000), null)

    private fun trip(remaining: Double, durationRemaining: Double) = TripState.Navigating(
        currentStepGeometryIndex = 0uL,
        userLocation = loc(),
        snappedUserLocation = loc(),
        remainingSteps = info.route.steps,
        remainingWaypoints = emptyList(),
        progress = TripProgress(distanceToNextManeuver = remaining, distanceRemaining = remaining, durationRemaining = durationRemaining, durationToNextManeuver = durationRemaining),
        summary = TripSummary(0.0, 0.0, java.util.Date(), null),
        deviation = RouteDeviation.NoDeviation,
        visualInstruction = null,
        spokenInstruction = null,
        annotationJson = null,
    )

    @Test
    fun noFactorLeavesTheShownTimeEqualToTheRouters() {
        val hud = HudState.from(trip(5_000.0, 250.0), info, null)
        assertEquals(250.0, hud.remainingS, 0.0)
        assertEquals(hud.remainingS, hud.remainingSShown, 1e-9)
    }

    @Test
    fun aFactorEasesTheShownTimeButNotTheRouters() {
        // Half the route left: full strength, so the shown time doubles while remainingS stays raw.
        val hud = HudState.from(trip(5_000.0, 250.0), info, null, etaFactor = 2.0)
        assertEquals(250.0, hud.remainingS, 0.0)
        assertEquals(500.0, hud.remainingSShown, 1e-6)
    }

    @Test
    fun theCorrectionFadesOnTheFinalApproach() {
        // An eighth of the route left (fraction 0.125 of the 0.25 taper window): half strength, ×1.5.
        val hud = HudState.from(trip(1_250.0, 60.0), info, null, etaFactor = 2.0)
        assertEquals(60.0, hud.remainingS, 0.0)
        assertEquals(90.0, hud.remainingSShown, 1e-6)
    }
}
