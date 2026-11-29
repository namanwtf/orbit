package org.orbitmaps.app.nav

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep

class SpeedAheadTest {
    private fun kmh(v: Int) = SpeedLimit(v, "km/h")

    // 0-1000 m: 60, 1000-1500: nothing posted, 1500-2000: 60, 2000-3000: 80, 3000-4000: 50
    private val profile = LimitProfile.fromSegments(
        listOf(500.0 to kmh(60), 500.0 to kmh(60), 500.0 to null, 500.0 to kmh(60), 1000.0 to kmh(80), 1000.0 to kmh(50)),
        length = 4000.0,
    )

    @Test
    fun piecesMergeAndKeepGaps() {
        assertEquals(listOf(60, null, 60, 80, 50), profile.pieces.map { it.limit?.value })
        assertEquals(0.0, profile.pieces[0].start, 1e-9)
        assertEquals(1000.0, profile.pieces[0].end, 1e-9)
        assertEquals(kmh(80), profile.at(2500.0))
        assertNull(profile.at(1200.0))
    }

    @Test
    fun roundedAnnotationLengthsAreStretchedOntoTheRoute() {
        val p = LimitProfile.fromSegments(listOf(990.0 to kmh(50), 990.0 to kmh(70)), length = 2000.0)
        assertEquals(1000.0, p.pieces[1].start, 1e-6)
        assertEquals(2000.0, p.pieces[1].end, 1e-6)
    }

    @Test
    fun nextChangeSkipsUntaggedStretchesAndTheSameLimit() {
        // On 60: the gap and the next 60 are no change; 80 at 2000 is.
        val c = profile.nextChange(100.0, kmh(60), 5_000.0)!!
        assertEquals(80, c.limit.value)
        assertEquals(1900.0, c.distanceM, 1e-6)
        // Out of range
        assertNull(profile.nextChange(100.0, kmh(60), 1_500.0))
        // On the 80 stretch, the 50 ahead
        assertEquals(50, profile.nextChange(2_100.0, kmh(80), 1_500.0)?.limit?.value)
        // In the untagged gap with an estimate of 60 shown: the posted 60 ahead is no change
        assertEquals(80, profile.nextChange(1_200.0, SpeedLimit(60, "km/h", inferred = true), 1_500.0)?.limit?.value)
        // Nothing shown: the first posted limit ahead is called out
        assertEquals(60, profile.nextChange(1_200.0, null, 1_500.0)?.limit?.value)
        // Past the last change
        assertNull(profile.nextChange(3_100.0, kmh(50), 1_500.0))
    }

    @Test
    fun limitsCompareAcrossUnits() {
        assertTrue(LimitProfile.same(SpeedLimit(30, "mph"), kmh(48)))
        assertFalse(LimitProfile.same(SpeedLimit(30, "mph"), kmh(50)))
    }

    @Test
    fun limitChangeNeedsTwoFixesAndIgnoresGaps() {
        val d = LimitChangeDetector()
        assertFalse(d.update(kmh(60))) // the first limit of the trip is not a change
        assertFalse(d.update(kmh(60)))
        assertFalse(d.update(null)) // a stretch with nothing shown
        assertFalse(d.update(kmh(60))) // 60, none, 60: no change
        assertFalse(d.update(kmh(80))) // first fix of 80
        assertTrue(d.update(kmh(80))) // confirmed
        assertFalse(d.update(kmh(80)))
        assertEquals(1, d.changes)
        // An estimate wobbling for one fix does not count
        assertFalse(d.update(SpeedLimit(70, "km/h", inferred = true)))
        assertFalse(d.update(kmh(80)))
        assertFalse(d.update(kmh(80)))
        assertEquals(1, d.changes)
        // The same number posted after estimated is no change either
        assertFalse(d.update(SpeedLimit(80, "km/h", inferred = true)))
        assertFalse(d.update(SpeedLimit(80, "km/h", inferred = true)))
        d.reset()
        assertFalse(d.update(kmh(50)))
        assertEquals(0, d.changes)
    }

    private fun camera(at: Double, limit: Int? = 80) =
        RouteFeature(RoadFeature("camera", LngLat(0.0, 0.0), "", if (limit != null) "maxspeed=$limit" else ""), at)

    @Test
    fun calloutPicksTheNearestCameraOrChange() {
        // A camera at 2600 (900 m ahead from 1700) beyond the chip's range; the change to 80 at 2000 is nearer.
        val c1 = AheadCallout.pick(listOf(camera(2_600.0)), profile, 1_700.0, kmh(60), warnsCameras = true)!!
        assertEquals(Callout.Kind.LIMIT, c1.kind)
        assertEquals(300.0, c1.distanceM, 1e-6)
        // On the 80 stretch at 2100: the 50 at 3000 (900 m) is nearer than the camera at 3050 (950 m).
        val c2 = AheadCallout.pick(listOf(camera(3_050.0)), profile, 2_100.0, kmh(80), warnsCameras = true)!!
        assertEquals(Callout.Kind.LIMIT, c2.kind)
        assertEquals(50, c2.limit?.value)
        val c3 = AheadCallout.pick(listOf(camera(2_950.0, limit = 80)), profile, 2_050.0, kmh(80), warnsCameras = true)!!
        assertEquals(Callout.Kind.CAMERA, c3.kind) // 900 m: before the 50 at 950 m
        assertEquals(80, c3.limit?.value)
        assertEquals(900.0, c3.distanceM, 1e-6)
    }

    @Test
    fun calloutLeavesTheCameraToTheChipWithin800m() {
        // A camera 600 m ahead: the camera chip shows it, the pill does not repeat it.
        assertNull(AheadCallout.pick(listOf(camera(3_200.0)), LimitProfile.EMPTY, 2_600.0, kmh(50), warnsCameras = true))
        // 1.2 km ahead: the pill
        assertEquals(Callout.Kind.CAMERA, AheadCallout.pick(listOf(camera(3_800.0)), LimitProfile.EMPTY, 2_600.0, kmh(50), warnsCameras = true)?.kind)
        // Beyond 1.5 km: nothing
        assertNull(AheadCallout.pick(listOf(camera(4_200.0)), LimitProfile.EMPTY, 2_600.0, kmh(50), warnsCameras = true))
        // Not for modes without camera warnings
        assertNull(AheadCallout.pick(listOf(camera(3_800.0)), LimitProfile.EMPTY, 2_600.0, kmh(50), warnsCameras = false))
        // A camera without its own limit: no number
        assertNull(AheadCallout.pick(listOf(camera(3_800.0, limit = null)), LimitProfile.EMPTY, 2_600.0, null, warnsCameras = true)?.limit)
    }

    // ---- From a Ferrostar route ------------------------------------------------

    private fun ann(kmh: Int?, d: Double) = JSONObject().apply {
        if (kmh != null) put("maxspeed", JSONObject().put("speed", kmh).put("unit", "km/h")) else put("maxspeed", JSONObject().put("unknown", true))
        put("speed", 15.0)
        put("distance", d)
    }.toString()

    private fun step(from: GeographicCoordinate, to: GeographicCoordinate, distance: Double, annotations: List<String>?) = RouteStep(
        geometry = listOf(from, to), distance = distance, duration = distance / 15, roadName = null, exits = emptyList(), instruction = "",
        visualInstructions = emptyList(), spokenInstructions = emptyList(), annotations = annotations, incidents = emptyList(),
        drivingSide = DrivingSide.RIGHT, roundaboutExitNumber = null,
    )

    @Test
    fun profileFromARoutesAnnotations() {
        val a = GeographicCoordinate(52.0, 4.9)
        val b = GeographicCoordinate(52.009, 4.9)
        val c = GeographicCoordinate(52.018, 4.9)
        val route = Route(
            geometry = listOf(a, b, c), bbox = BoundingBox(a, c), distance = 2000.0, waypoints = emptyList(),
            steps = listOf(step(a, b, 1000.0, listOf(ann(50, 500.0), ann(50, 500.0))), step(b, c, 1000.0, listOf(ann(null, 400.0), ann(80, 600.0)))),
        )
        val info = RouteInfo(route, 0)
        val p = LimitProfile.of(info)
        assertEquals(listOf(50, null, 80), p.pieces.map { it.limit?.value })
        // In the line's metres
        assertEquals(info.lineLength, p.pieces.last().end, 1e-6)
        val change = p.nextChange(100.0, kmh(50), 2_000.0)!!
        assertEquals(80, change.limit.value)
        assertEquals(info.toLineMetres(1400.0) - 100.0, change.distanceM, 1e-6)
    }
}
