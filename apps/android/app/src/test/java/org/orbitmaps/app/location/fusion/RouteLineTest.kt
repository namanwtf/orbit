package org.orbitmaps.app.location.fusion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.location.fusion.Scenarios.AMSTERDAM
import org.orbitmaps.app.location.fusion.Scenarios.offset
import org.orbitmaps.app.location.fusion.Scenarios.towards
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep

class RouteLineTest {
    private fun step(geometry: List<GeographicCoordinate>, distance: Double) = RouteStep(
        geometry = geometry,
        distance = distance,
        duration = distance / 10,
        roadName = null,
        exits = emptyList(),
        instruction = "",
        visualInstructions = emptyList(),
        spokenInstructions = emptyList(),
        annotations = null,
        incidents = emptyList(),
        drivingSide = DrivingSide.LEFT,
        roundaboutExitNumber = null,
    )

    @Test
    fun stepEndsComeFromTheStepGeometries() {
        // Delhi-ish: 1 km north, then 500 m east.
        val a = GeographicCoordinate(28.60, 77.20)
        val b = GeographicCoordinate(28.609, 77.20)
        val c = GeographicCoordinate(28.609, 77.2051)
        val route = Route(
            geometry = listOf(a, b, c),
            bbox = BoundingBox(a, c),
            distance = 1_500.0,
            waypoints = emptyList(),
            steps = listOf(step(listOf(a, b), 1_000.0), step(listOf(b, c), 500.0), step(listOf(c), 0.0)),
        )
        val line = RouteLine.of(route)
        assertEquals(3, line.stepEnds.size)
        assertEquals(line.cum[1], line.stepEnds[0], 0.01)
        assertEquals(line.length, line.stepEnds[1], 0.01)
        assertEquals(line.cum[1], line.nextStepEnd(200.0), 0.01)
        assertEquals(line.length, line.nextStepEnd(line.cum[1]), 0.01)
    }

    @Test
    fun projectionIsWindowed() {
        val l = Scenarios.straight(AMSTERDAM, 2_000.0)
        val p = offset(towards(AMSTERDAM, 0.0, 1_200.0), 5.0, 0.0)
        assertEquals(1_200.0, l.project(p)!!.along, 0.5)
        assertEquals(1_200.0, l.project(p, near = 1_100.0, windowM = 300.0)!!.along, 0.5)
        // Searching only around 300 m, the nearest point is the end of the window (plus one segment).
        assertEquals(650.0, l.project(p, near = 300.0, windowM = 300.0)!!.along, 1.0)
        assertNull(RouteLine(listOf(AMSTERDAM), DoubleArray(1)).project(p))
    }

    @Test
    fun bearingLooksAhead() {
        val l = Scenarios.lShaped(AMSTERDAM, 1_000.0)
        assertEquals(0.0, l.bearingAt(500.0), 0.5)
        assertEquals(90.0, l.bearingAt(1_200.0), 0.5)
        // 20 m before the corner the look-ahead point is already round it.
        val before = l.bearingAt(990.0)
        assertEquals(true, before > 10 && before < 80)
    }
}
