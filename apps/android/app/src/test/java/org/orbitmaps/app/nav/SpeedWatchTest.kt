package org.orbitmaps.app.nav

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.features.ZoneTracker
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.settings.SpeedWarning
import uniffi.ferrostar.BoundingBox
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteStep

class SpeedWatchTest {
    private fun ann(kmh: Int, d: Double) = JSONObject().put("maxspeed", JSONObject().put("speed", kmh).put("unit", "km/h")).put("speed", 20.0).put("distance", d).toString()

    private fun step(from: GeographicCoordinate, to: GeographicCoordinate, distance: Double, annotations: List<String>) = RouteStep(
        geometry = listOf(from, to), distance = distance, duration = distance / 20, roadName = null, exits = emptyList(), instruction = "",
        visualInstructions = emptyList(), spokenInstructions = emptyList(), annotations = annotations, incidents = emptyList(),
        drivingSide = DrivingSide.RIGHT, roundaboutExitNumber = null,
    )

    // 4 km north: 50 for 2 km, then 80.
    private val a = GeographicCoordinate(22.50, 114.0)
    private val b = GeographicCoordinate(22.518, 114.0)
    private val c = GeographicCoordinate(22.536, 114.0)
    private val info = RouteInfo(
        Route(
            geometry = listOf(a, b, c), bbox = BoundingBox(a, c), distance = 4000.0, waypoints = emptyList(),
            steps = listOf(step(a, b, 2000.0, listOf(ann(50, 2000.0))), step(b, c, 2000.0, listOf(ann(80, 2000.0)))),
        ),
        0,
    )

    private fun hud(travelled: Double, limit: SpeedLimit?) = HudState(
        maneuver = Maneuver("arrive"), distanceToNext = 4000 - travelled, verb = "Arrive", target = "", lanes = emptyList(), then = null, road = "",
        remainingM = 4000 - travelled, remainingS = 200.0, travelled = travelled, routeLength = info.lineLength, speedLimit = limit,
        position = pointAlong(info.line, info.cum, travelled).first, offRoute = false,
    )

    private val features = listOf(
        RouteFeature(RoadFeature("avgspeed_start", LngLat(0.0, 0.0), "", "zone=5;maxspeed=80"), 2_200.0),
        RouteFeature(RoadFeature("camera", LngLat(0.0, 0.0), "", "maxspeed=80"), 3_000.0),
        RouteFeature(RoadFeature("avgspeed_end", LngLat(0.0, 0.0), "", "zone=5;maxspeed=80"), 3_800.0),
    )

    @Test
    fun aDriveThroughLimitChangeCameraAndZone() {
        val w = SpeedWatch()
        var t = 0.0
        var chimes = 0
        var limitSeq = 0
        val events = ArrayList<ZoneTracker.Event>()
        var calloutAt1000: Callout? = null
        var overAt = -1.0
        var zoneSeen = false
        var d = 0.0
        while (d < 3_990.0) {
            val posted = SpeedLimit(if (d < info.toLineMetres(2000.0)) 50 else 80, "km/h")
            // 60 km/h on the 50 stretch (over +5 %), 75 on the 80 stretch
            val mps = if (posted.value == 50) 60 / 3.6 else 75 / 3.6
            val r = w.update(info, hud(d, posted), mps, "km/h", features, t, (t * 1000).toLong(), SpeedWarning.PLUS_5, checkSpeed = true, motorised = true)
            if (r.chime) chimes++
            if (r.alerts.over && overAt < 0) overAt = d
            limitSeq = r.alerts.limitSeq
            events += r.zoneEvents
            if (d in 990.0..1_010.0) calloutAt1000 = r.alerts.callout
            if (r.alerts.zone != null) zoneSeen = true
            d += mps
            t += 1.0
        }
        assertEquals(1, chimes) // over once on the 50 stretch, back under on the 80 one
        assertTrue(overAt in 0.0..40.0)
        assertEquals(1, limitSeq) // 50 → 80
        // 1 km before the change to 80: the pill says so
        assertNotNull(calloutAt1000)
        assertEquals(Callout.Kind.LIMIT, calloutAt1000!!.kind)
        assertEquals(80, calloutAt1000.limit?.value)
        assertTrue(zoneSeen)
        assertEquals(2, events.size)
        assertTrue(events[0] is ZoneTracker.Event.Entered)
        val left = events[1] as ZoneTracker.Event.Left
        assertEquals(75.0, left.averageKmh!!, 1.5)
        assertFalse(left.over)
    }

    @Test
    fun overAnEstimatedLimitTurnsTheBubbleRedButNoGlowOrChime() {
        val w = SpeedWatch()
        var chimes = 0
        var over = false
        var glow = false
        var d = 100.0
        for (t in 0 until 6) {
            // 70 km/h against an estimated 50: over, but the estimate may be wrong.
            val r = w.update(info, hud(d, SpeedLimit(50, "km/h", inferred = true)), 70 / 3.6, "km/h", features, t.toDouble(), t * 1000L, SpeedWarning.PLUS_5, checkSpeed = true, motorised = true)
            if (r.chime) chimes++
            over = over || r.alerts.over
            glow = glow || r.alerts.overPosted
            d += 70 / 3.6
        }
        assertTrue(over)
        assertFalse(glow)
        assertEquals(0, chimes)
    }

    @Test
    fun noSpeedCheckMeansNoWarningButZonesStill() {
        val w = SpeedWatch()
        val r1 = w.update(info, hud(100.0, SpeedLimit(50, "km/h")), 30.0, "km/h", features, 0.0, 0, SpeedWarning.AT_LIMIT, checkSpeed = false, motorised = true)
        val r2 = w.update(info, hud(130.0, SpeedLimit(50, "km/h")), 30.0, "km/h", features, 1.0, 1000, SpeedWarning.AT_LIMIT, checkSpeed = false, motorised = true)
        assertFalse(r1.alerts.over || r2.alerts.over)
        assertFalse(r2.chime)
        val inZone = w.update(info, hud(2_300.0, SpeedLimit(80, "km/h")), 20.0, "km/h", features, 2.0, 2000, SpeedWarning.AT_LIMIT, checkSpeed = false, motorised = true)
        assertNotNull(inZone.alerts.zone)
    }

    @Test
    fun onFootNothing() {
        val w = SpeedWatch()
        val r = w.update(info, hud(2_300.0, null), 1.4, "km/h", features, 0.0, 0, SpeedWarning.PLUS_5, checkSpeed = false, motorised = false)
        assertEquals(SpeedAlerts.NONE, r.alerts)
        assertNull(r.alerts.callout)
    }
}
