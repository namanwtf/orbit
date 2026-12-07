package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Test
import org.orbitmaps.app.nav.NavigationEngine.Unattended
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.TripProgress
import uniffi.ferrostar.TripState
import uniffi.ferrostar.TripSummary
import uniffi.ferrostar.UserLocation
import java.time.Instant

class UnattendedTripTest {
    private val here = UserLocation(GeographicCoordinate(52.37, 4.89), 5.0, null, Instant.ofEpochMilli(1_000), null)

    private fun navigating(remaining: Double) = TripState.Navigating(
        currentStepGeometryIndex = 0uL,
        userLocation = here,
        snappedUserLocation = here,
        remainingSteps = emptyList(),
        remainingWaypoints = emptyList(),
        progress = TripProgress(distanceToNextManeuver = remaining, distanceRemaining = remaining, durationRemaining = remaining / 10, durationToNextManeuver = remaining / 10),
        summary = TripSummary(0.0, 0.0, java.util.Date(), null),
        deviation = RouteDeviation.NoDeviation,
        visualInstruction = null,
        spokenInstruction = null,
        annotationJson = null,
    )

    @Test
    fun aTripWithoutItsScreenGoesOnUntilTheDestination() {
        assertEquals(Unattended.GOES_ON, NavigationEngine.unattendedStep(true, navigating(2_000.0), TravelMode.DRIVE))
        assertEquals(Unattended.ARRIVED, NavigationEngine.unattendedStep(true, navigating(TravelMode.DRIVE.arrivalRadiusM), TravelMode.DRIVE))
        assertEquals(Unattended.ARRIVED, NavigationEngine.unattendedStep(true, TripState.Complete(here, TripSummary(0.0, 0.0, java.util.Date(), null)), TravelMode.DRIVE))
        // Ferrostar's Idle while the route is still set (a session starting) is not the end.
        assertEquals(Unattended.GOES_ON, NavigationEngine.unattendedStep(true, TripState.Idle(null), TravelMode.DRIVE))
    }

    @Test
    fun aStoppedTripHasEnded() {
        // The notification's Stop clears the route: the engine is then freed.
        assertEquals(Unattended.ENDED, NavigationEngine.unattendedStep(false, TripState.Idle(null), TravelMode.DRIVE))
        assertEquals(Unattended.ENDED, NavigationEngine.unattendedStep(false, navigating(2_000.0), TravelMode.DRIVE))
    }
}
