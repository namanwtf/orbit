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

    /** [seconds] fixes at [kmh] against [limit] from 100 m in: the alerts of each fix, and the chimes. */
    private fun driveAt(kmh: Int, limit: SpeedLimit, seconds: Int = 6, warning: SpeedWarning = SpeedWarning.PLUS_5): Pair<List<SpeedAlerts>, Int> {
        val w = SpeedWatch()
        var chimes = 0
        val seen = ArrayList<SpeedAlerts>()
        var d = 100.0
        for (t in 0 until seconds) {
            val r = w.update(info, hud(d, limit), kmh / 3.6, "km/h", features, t.toDouble(), t * 1000L, warning, checkSpeed = true, motorised = true)
            if (r.chime) chimes++
            seen += r.alerts
            d += kmh / 3.6
        }
        return seen to chimes
    }

    @Test
    fun aLittleOverAnEstimatedLimitIsNoWarningAtAll() {
        // 58 km/h against an estimated 50 (+5 %): over, but within the estimate's 10 km/h margin.
        val (seen, chimes) = driveAt(58, SpeedLimit(50, "km/h", inferred = true))
        assertTrue(seen.any { it.over })
        assertTrue(seen.none { it.overEstimated || it.overPosted })
        assertTrue(seen.all { it.glow == OverGlow.NONE })
        assertEquals(0, chimes)
        // The owner's drive: 55 against an estimated 50 never turns the circle red, nor is it announced.
        val (owner, ownerChimes) = driveAt(55, SpeedLimit(50, "km/h", inferred = true), warning = SpeedWarning.AT_LIMIT)
        assertTrue(owner.last().over)
        assertTrue(owner.none { it.red || it.warned })
        assertEquals(0, owner.last().overSeq)
        assertEquals(0, ownerChimes)
    }

    @Test
    fun onlyAPostedLimitTurnsTheCircleRed() {
        val (posted, _) = driveAt(58, SpeedLimit(50, "km/h"))
        assertTrue(posted.last().red)
        assertTrue(posted.last().warned)
        assertEquals(1, posted.last().overSeq)
        // Clearly over an estimate: the amber glow and one announcement, but not the red circle.
        val (estimated, chimes) = driveAt(70, SpeedLimit(50, "km/h", inferred = true))
        assertFalse(estimated.any { it.red })
        assertTrue(estimated.last().warned)
        assertEquals(1, estimated.last().overSeq)
        assertEquals(0, chimes)
        // A lost signal clears `over`: nothing red.
        assertFalse(SpeedAlerts(over = false, overPosted = true).red)
    }

    @Test
    fun inAnAverageSpeedZoneThePanelKeepsItsOwnCue() {
        val zone = ZoneTracker.Shown(org.orbitmaps.app.features.SpeedZone("1", 1_000.0, 6_000.0, SpeedLimit(80, "km/h"), ""), 85.0, 900.0, over = true)
        assertTrue(SpeedAlerts(over = true, zone = zone).red)
        assertFalse(SpeedAlerts(over = false, zone = zone).red)
    }

    @Test
    fun wellOverAnEstimatedLimitGetsTheSofterGlowButNoChime() {
        // 70 km/h against an estimated 50: past 50 + 10 (+5 %), the amber glow; never the tone.
        val (seen, chimes) = driveAt(70, SpeedLimit(50, "km/h", inferred = true))
        assertEquals(OverGlow.ESTIMATED, seen.last().glow)
        assertTrue(seen.last().overEstimated)
        assertFalse(seen.any { it.overPosted })
        assertEquals(0, chimes)
        // Right at the margin (60 against an estimated 50, warning at the limit): only the bubble.
        val (atMargin, _) = driveAt(60, SpeedLimit(50, "km/h", inferred = true), warning = SpeedWarning.AT_LIMIT)
        assertTrue(atMargin.last().over)
        assertEquals(OverGlow.NONE, atMargin.last().glow)
    }

    @Test
    fun overAPostedLimitTheRedGlowAndTheChimeAtTheDriversTolerance() {
        // 58 km/h against a posted 50 (+5 %): no extra margin for a posted limit.
        val (seen, chimes) = driveAt(58, SpeedLimit(50, "km/h"))
        assertEquals(OverGlow.POSTED, seen.last().glow)
        assertFalse(seen.last().overEstimated)
        assertEquals(1, chimes)
    }

    @Test
    fun theGlowGoesWithTheWarning() {
        // A lost signal clears `over` (the view model copies it false): no glow of either kind.
        assertEquals(OverGlow.NONE, SpeedAlerts(over = false, overPosted = true).glow)
        assertEquals(OverGlow.NONE, SpeedAlerts(over = false, overEstimated = true).glow)
        assertEquals(OverGlow.POSTED, SpeedAlerts(over = true, overPosted = true).glow)
        assertEquals(OverGlow.ESTIMATED, SpeedAlerts(over = true, overEstimated = true).glow)
    }

    @Test
    fun theEstimateLineIsInTheDisplayUnit() {
        assertEquals(60, OverSpeedMonitor.estimateLine(SpeedLimit(50, "km/h", inferred = true), "km/h"))
        // 50 km/h reads as 31 mph, and the margin is 6 mph.
        assertEquals(37, OverSpeedMonitor.estimateLine(SpeedLimit(50, "km/h", inferred = true), "mph"))
        assertNull(OverSpeedMonitor.estimateLine(SpeedLimit(50, "km/h"), "km/h"))
        assertNull(OverSpeedMonitor.estimateLine(null, "km/h"))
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
