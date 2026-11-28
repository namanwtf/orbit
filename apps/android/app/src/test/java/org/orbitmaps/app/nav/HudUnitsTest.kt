package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.location.fusion.HeadingSource
import org.orbitmaps.app.location.fusion.Positioned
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
 * HudState.travelled is metres along the route geometry, whether the shown
 * position is snapped or not. The route here is 1 900 m for Ferrostar
 * (Valhalla's distance) and about 2 001 m along its polyline, so the two
 * units differ by 5 %: a mix-up shows.
 */
class HudUnitsTest {
    private val a = GeographicCoordinate(52.0, 4.9)
    private val b = GeographicCoordinate(52.018, 4.9)

    private val info = RouteInfo(
        Route(
            geometry = listOf(a, b),
            bbox = BoundingBox(a, b),
            distance = 1_900.0,
            waypoints = emptyList(),
            steps = listOf(
                RouteStep(
                    geometry = listOf(a, b),
                    distance = 1_900.0,
                    duration = 190.0,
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

    private fun location(p: LngLat) = UserLocation(GeographicCoordinate(p.lat, p.lon), 5.0, null, Instant.ofEpochMilli(1_000), null)

    /** Ferrostar's trip state with [remaining] of its metres left, snapped to [snapped]. */
    private fun trip(remaining: Double, snapped: LngLat, deviation: RouteDeviation = RouteDeviation.NoDeviation) = TripState.Navigating(
        currentStepGeometryIndex = 0uL,
        userLocation = location(snapped),
        snappedUserLocation = location(snapped),
        remainingSteps = info.route.steps,
        remainingWaypoints = emptyList(),
        progress = TripProgress(distanceToNextManeuver = remaining, distanceRemaining = remaining, durationRemaining = remaining / 10, durationToNextManeuver = remaining / 10),
        summary = TripSummary(0.0, 0.0, java.util.Date(), null),
        deviation = deviation,
        visualInstruction = null,
        spokenInstruction = null,
        annotationJson = null,
    )

    private fun positioned(p: LngLat, along: Double?, snapped: Boolean, held: Boolean = false, heading: Double? = 0.0, estimated: Boolean = false) =
        Positioned(p, along, heading, if (heading == null) HeadingSource.NONE else HeadingSource.ROUTE, 10.0, held, estimated, snapped)

    @Test
    fun theTwoLengthsDiffer() {
        assertEquals(1_900.0, info.length, 0.0)
        assertTrue(info.lineLength > 1_990.0)
        assertEquals(info.lineLength, info.toLineMetres(info.length), 1e-9)
        assertEquals(500.0, info.toRouteMetres(info.toLineMetres(500.0)), 1e-9)
    }

    @Test
    fun ferrostarProgressIsConvertedToLineMetres() {
        // Half of Ferrostar's 1 900 m left: half of the line driven.
        val mid = pointAlong(info.line, info.cum, info.lineLength / 2).first
        val hud = HudState.from(trip(950.0, mid), info, null)
        assertEquals(info.lineLength / 2, hud.travelled, 1e-6)
        assertEquals(info.lineLength, hud.routeLength, 1e-9)
        assertEquals(0.5f, hud.fraction, 1e-6f)
        // The remaining distance stays Ferrostar's (arrival radius, trip pill).
        assertEquals(950.0, hud.remainingM, 0.0)
        // pointAlong on the line lands where Ferrostar's snapped point is.
        val (here, _) = pointAlong(info.line, info.cum, hud.travelled)
        assertEquals(mid.lat, here.lat, 1e-7)
    }

    @Test
    fun snappedOrNotTheShownTravelledIsInLineMetres() {
        val mid = pointAlong(info.line, info.cum, info.lineLength / 2).first
        val fresh = HudState.from(trip(950.0, mid), info, null)
        // Snapped: the snapper's along-distance on the line.
        val snapped = ShownHud.of(fresh, null, positioned(mid, info.lineLength / 2 + 3.0, snapped = true))
        assertEquals(info.lineLength / 2 + 3.0, snapped.travelled, 1e-9)
        assertTrue(snapped.onRouteLine)
        // Not snapped (a fix too far off the line): Ferrostar's progress, in the same line metres, not 950 m.
        val raw = LngLat(4.902, mid.lat)
        val off = ShownHud.of(fresh, snapped, positioned(raw, null, snapped = false))
        assertEquals(info.lineLength / 2, off.travelled, 1e-6)
        assertNotEquals(950.0, off.travelled, 1.0)
        assertFalse(off.onRouteLine)
        assertEquals(raw, off.position)
        // The step between the two fixes is metres actually moved along the line, not the 5 % unit gap.
        assertEquals(-3.0, off.travelled - snapped.travelled, 1e-6)
    }

    @Test
    fun heldGivesThePreviousHudItself() {
        val mid = pointAlong(info.line, info.cum, 800.0).first
        val fresh = HudState.from(trip(1_100.0, mid), info, null)
        val shown = ShownHud.of(fresh, null, positioned(mid, 800.0, snapped = true))
        val again = HudState.from(trip(1_099.0, mid), info, null)
        val held = ShownHud.of(again, shown, positioned(mid, 800.0, snapped = true, held = true))
        assertSame(shown, held)
        // A heading change while held: a copy marked held, same place and progress.
        val turned = ShownHud.of(again, shown, positioned(mid, 800.0, snapped = true, held = true, heading = 12.0))
        assertTrue(turned.held)
        assertEquals(shown.travelled, turned.travelled, 0.0)
        assertEquals(shown.position, turned.position)
        // Moving again: not held.
        assertFalse(ShownHud.of(again, turned, positioned(mid, 801.0, snapped = true)).held)
    }

    @Test
    fun estimatedAndHeadinglessStatesReachTheHud() {
        val mid = pointAlong(info.line, info.cum, 800.0).first
        val fresh = HudState.from(trip(1_100.0, mid), info, null)
        val hud = ShownHud.of(fresh, null, positioned(mid, 800.0, snapped = true, estimated = true, heading = null))
        assertTrue(hud.estimated)
        assertEquals(null, hud.heading)
        assertEquals(PuckLook(directional = false, dimmed = true), PuckLook.of(hud))
        assertEquals(PuckLook(directional = true, dimmed = false), PuckLook.of(hud.copy(heading = 10.0, estimated = false)))
    }
}
