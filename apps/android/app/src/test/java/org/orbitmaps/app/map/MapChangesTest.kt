package org.orbitmaps.app.map

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.lanes.LaneGeoJson
import org.orbitmaps.app.nav.CrowFly
import org.orbitmaps.app.nav.RouteInfo
import org.orbitmaps.app.nav.TravelledLine
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep

/**
 * The map is only changed when what it shows changes: what MapController
 * sends again after a style load, when the route's paint is set, and that
 * equal inputs make equal GeoJSON (MapController.put sends a source only
 * when its text changes). Also the debug change log (MapTrace) the e2e idle
 * checks print.
 */
class MapChangesTest {
    private var now = 0L

    @Before
    fun fakeClock() {
        MapTrace.clock = { now }
        MapTrace.log = false
        MapTrace.clear()
    }

    @After
    fun restore() {
        MapTrace.clear()
        MapTrace.log = true
    }

    private val empty = """{"type":"FeatureCollection","features":[]}"""

    @Test
    fun aStyleLoadSendsAgainOnlyTheSourcesThatHoldData() {
        // Browsing with no route: every runtime source is empty. Before, each style load (first
        // start, a theme switch) sent all of them again, and MapLibre reloaded each one for nothing.
        val browsing = mapOf(
            OrbitStyle.ROUTE to empty,
            OrbitStyle.ALTERNATES to MapController.collection(emptyList()),
            OrbitStyle.DESTINATION to empty,
            OrbitStyle.PUCK to MapController.pointFeature(LngLat(4.90096, 52.37743), null),
            OrbitStyle.FEATURES to MapController.collection(emptyList()),
            LaneLayers.SOURCE to LaneGeoJson.EMPTY,
            RouteExtras.TRAVELLED to RouteExtras.line(null),
            RouteExtras.CROW_FLY to RouteExtras.line(emptyList()),
            RouteExtras.PIN to RouteExtras.point(null),
        )
        assertEquals(setOf(OrbitStyle.PUCK), MapController.restoreAfterLoad(browsing).keys)
        assertTrue(MapController.restoreAfterLoad(browsing.filterKeys { it != OrbitStyle.PUCK }).isEmpty())
    }

    @Test
    fun theSameRouteIsTheSameRouteSourceTextAndGradient() {
        // setRoutes runs again for the same route (the trip starting on the chosen option, a
        // recomposition): the same text, so the route source is not sent again, and the same colour
        // stops, so the whole line's line-gradient paint property is set only once; another speed
        // (another colour) is another gradient.
        val r = route(listOf(GeographicCoordinate(52.0, 4.9), GeographicCoordinate(52.009, 4.9)), 1000.0, 72.0)
        assertEquals(RouteInfo(r, 0).levelsGeoJson, RouteInfo(r, 0).levelsGeoJson)
        assertEquals(RouteInfo(r, 0).xrayGeoJson, RouteInfo(r, 0).xrayGeoJson)
        assertEquals(RouteInfo(r, 0).colorStops, RouteInfo(r, 0).colorStops)
        val slower = r.copy(steps = r.steps.map { it.copy(duration = it.duration * 4) })
        assertNotEquals(RouteInfo(r, 0).colorStops, RouteInfo(slower, 0).colorStops)
    }

    @Test
    fun equalPositionsMakeEqualGeoJson() {
        // Two fixes at the same place (new objects, equal values): the same text, so no source update.
        val dest = LngLat(4.8952, 52.3702)
        val a = RouteExtras.line(CrowFly.line(LngLat(4.90096, 52.37743), dest))
        val b = RouteExtras.line(CrowFly.line(LngLat(4.90096, 52.37743), LngLat(4.8952, 52.3702)))
        assertEquals(a, b)
        assertEquals(RouteExtras.point(dest), RouteExtras.point(dest.copy()))
        // Within the arrival distance the line is gone: the empty collection, as a fresh style has it.
        assertEquals(RouteExtras.EMPTY, RouteExtras.line(CrowFly.line(dest, dest)))
        // The driven part only changes with its 25 m bucket, and the same bucket gives the same line.
        val line = listOf(LngLat(4.9, 52.0), LngLat(4.9, 52.001), LngLat(4.9, 52.002))
        val cum = org.orbitmaps.app.geo.cumulative(line)
        assertEquals(TravelledLine.bucket(60.0), TravelledLine.bucket(70.0))
        assertEquals(RouteExtras.line(TravelledLine.points(line, cum, 60.0)), RouteExtras.line(TravelledLine.points(line, cum, 60.0)))
        assertEquals(
            MapController.pointFeature(LngLat(4.9, 52.0), 12.34, estimated = true),
            MapController.pointFeature(LngLat(4.9, 52.0), 12.34, estimated = true),
        )
    }

    @Test
    fun theTraceKeepsChangesInOrderAndTellsThemApart() {
        now = 1_000
        MapTrace.record("source:orbit-crow-fly") { MapTrace.fingerprint("""{"a":1}""") }
        now = 2_500
        MapTrace.record("camera") { "follow" }
        now = 4_000
        MapTrace.record("source:orbit-crow-fly") { MapTrace.fingerprint("""{"a":2}""") }

        assertEquals(listOf("camera", "source:orbit-crow-fly"), MapTrace.between(2_000, 5_000).map { it.what })
        assertEquals("camera", MapTrace.lastBefore(4_000)?.what)
        assertNull(MapTrace.lastBefore(1_000))
        val text = MapTrace.describe(MapTrace.between(2_000, 5_000), 3_000)
        assertTrue(text, text.startsWith("2 changes: "))
        assertTrue(text, text.contains("camera ×1") && text.contains("source:orbit-crow-fly ×1"))
        assertTrue(text, text.contains("-0.500 s camera (follow)") && text.contains("+1.000 s source:orbit-crow-fly"))
        assertEquals("no map changes", MapTrace.describe(emptyList(), 0))
        // Equal data reads equal in the log, different data does not.
        assertEquals(MapTrace.fingerprint(empty), MapTrace.fingerprint(RouteExtras.EMPTY))
        assertNotEquals(MapTrace.fingerprint("""{"a":1}"""), MapTrace.fingerprint("""{"a":2}"""))
    }

    @Test
    fun theTraceKeepsTheLatestEntriesOnly() {
        for (i in 0 until MapTrace.CAPACITY + 50) {
            now = i.toLong()
            MapTrace.record("camera")
        }
        val all = MapTrace.between(Long.MIN_VALUE, Long.MAX_VALUE)
        assertEquals(MapTrace.CAPACITY, all.size)
        assertEquals(50L, all.first().atMs)
    }

    private fun route(points: List<GeographicCoordinate>, distance: Double, duration: Double) = Route(
        geometry = points,
        bbox = BoundingBox(points.first(), points.last()),
        distance = distance,
        waypoints = emptyList(),
        steps = listOf(
            RouteStep(
                geometry = points,
                distance = distance,
                duration = duration,
                roadName = null,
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
    )
}
