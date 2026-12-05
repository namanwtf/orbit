package org.orbitmaps.app.stops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.nav.RouteInfo
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.ManeuverModifier
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.VisualInstruction
import uniffi.ferrostar.VisualInstructionContent

class RouteLegsTest {
    private fun legs(vararg arrives: Boolean, distance: Double = 1_000.0, duration: Double = 60.0) =
        RouteLegs.fromSteps(arrives.map { distance }, arrives.map { duration }, arrives.toList(), arrives.count { it })

    @Test
    fun legsEndAtEachArriveStep() {
        // Steps: turn, ARRIVE (stop 1), turn, turn, ARRIVE (stop 2), turn, ARRIVE (destination).
        val l = RouteLegs.fromSteps(
            distances = List(7) { 1_000.0 },
            durations = List(7) { 60.0 },
            arrives = listOf(false, true, false, false, true, false, true),
            legCount = 3,
        )!!
        assertEquals(listOf(2_000.0, 5_000.0, 7_000.0), l.endsM)
        assertEquals(listOf(120.0, 300.0, 420.0), l.endsS)
        assertEquals(3, l.count)
        assertEquals(7_000.0, l.lengthM, 0.0)
        assertEquals(420.0, l.durationS, 0.0)
    }

    @Test
    fun aZeroLengthArriveStepAfterTheArrivingOneIsTheSameStop() {
        val l = RouteLegs.fromSteps(
            distances = listOf(1_000.0, 500.0, 0.0, 800.0, 400.0, 0.0),
            durations = listOf(60.0, 30.0, 0.0, 50.0, 20.0, 0.0),
            arrives = listOf(false, true, true, false, true, true),
            legCount = 2,
        )!!
        assertEquals(listOf(1_500.0, 2_700.0), l.endsM)
        assertEquals(listOf(90.0, 160.0), l.endsS)
    }

    @Test
    fun theLastLegEndsWithTheRouteEvenWithoutAnArriveBanner() {
        val l = RouteLegs.fromSteps(List(4) { 100.0 }, List(4) { 10.0 }, listOf(false, true, false, false), legCount = 2)!!
        assertEquals(listOf(200.0, 400.0), l.endsM)
    }

    @Test
    fun aWrongNumberOfLegsIsNotGuessed() {
        assertNull(RouteLegs.fromSteps(List(4) { 100.0 }, List(4) { 10.0 }, listOf(true, true, true, false), legCount = 2))
        assertNull(RouteLegs.fromSteps(List(4) { 100.0 }, List(4) { 10.0 }, listOf(false, false, false, false), legCount = 3))
        assertNull(RouteLegs.fromSteps(emptyList(), emptyList(), emptyList(), legCount = 0))
        assertNotNull(legs(false, true, false, true))
    }

    @Test
    fun byProjectionKeepsStopsInOrderAndScalesTime() {
        val line = listOf(LngLat(0.0, 0.0), LngLat(0.0, 0.1), LngLat(0.0, 0.2))
        val cum = cumulative(line)
        val length = cum.last()
        // The second stop lies before the first along the line: it is held at the first's distance.
        val l = RouteLegs.byProjection(line, cum, listOf(LngLat(0.0005, 0.15), LngLat(0.0005, 0.05)), length, 1_000.0) { it }
        assertEquals(3, l.count)
        assertEquals(length * 0.75, l.endsM[0], length * 0.01)
        assertEquals(l.endsM[0], l.endsM[1], 1e-6)
        assertEquals(length, l.endsM[2], 1e-6)
        assertEquals(1_000.0, l.endsS[2], 1e-6)
        assertEquals(750.0, l.endsS[0], 15.0)
    }

    // ---- From a Ferrostar route ------------------------------------------------

    private fun step(from: GeographicCoordinate, to: GeographicCoordinate, distance: Double, type: ManeuverType) = RouteStep(
        geometry = listOf(from, to),
        distance = distance,
        duration = distance / 10.0,
        roadName = null,
        exits = emptyList(),
        instruction = "",
        visualInstructions = listOf(
            VisualInstruction(VisualInstructionContent("", type, ManeuverModifier.RIGHT, null, emptyList(), emptyList()), null, null, distance),
        ),
        spokenInstructions = emptyList(),
        annotations = emptyList(),
        incidents = emptyList(),
        drivingSide = DrivingSide.RIGHT,
        roundaboutExitNumber = null,
    )

    private fun routeWithTwoStops(): Route {
        val pts = listOf(0.0, 0.01, 0.02, 0.03, 0.04).map { GeographicCoordinate(50.0 + it, 8.0) }
        val steps = listOf(
            step(pts[0], pts[1], 1_100.0, ManeuverType.TURN),
            step(pts[1], pts[2], 1_100.0, ManeuverType.ARRIVE),
            step(pts[2], pts[3], 1_100.0, ManeuverType.ARRIVE),
            step(pts[3], pts[4], 1_100.0, ManeuverType.ARRIVE),
        )
        return Route(pts, BoundingBox(pts.first(), pts.last()), 4_400.0, emptyList(), steps)
    }

    @Test
    fun aRouteInfoKnowsItsLegsFromTheSteps() {
        val stops = listOf(LngLat(8.0, 50.02), LngLat(8.0, 50.03))
        val info = RouteInfo(routeWithTwoStops(), 0, stops = stops)
        val legs = info.legs
        assertEquals(3, legs.count)
        assertEquals(listOf(2_200.0, 3_300.0, 4_400.0), legs.endsM.map { Math.round(it).toDouble() })
        assertEquals(info.length, legs.lengthM, 1e-6)
        assertEquals(info.duration, legs.durationS, 1e-6)
    }

    @Test
    fun aRouteWithoutStopsIsOneLeg() {
        val info = RouteInfo(routeWithTwoStops(), 0)
        assertEquals(1, info.legs.count)
        assertEquals(info.length, info.legs.lengthM, 1e-6)
    }

    @Test
    fun withoutArriveBannersTheLegsComeFromWhereTheStopsLie() {
        val route = routeWithTwoStops()
        val plain = route.copy(steps = route.steps.map { it.copy(visualInstructions = emptyList()) })
        val info = RouteInfo(plain, 0, stops = listOf(LngLat(8.0, 50.01), LngLat(8.0, 50.03)))
        val legs = info.legs
        assertEquals(3, legs.count)
        assertTrue(legs.endsM[0] < legs.endsM[1])
        assertEquals(info.length * 0.25, legs.endsM[0], info.length * 0.02)
        assertEquals(info.length * 0.75, legs.endsM[1], info.length * 0.02)
        assertEquals(info.length, legs.endsM[2], 1e-6)
    }
}
