package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.orbitmaps.app.features.AheadCounts
import org.orbitmaps.app.features.SpeedZone
import org.orbitmaps.app.features.ZoneTracker
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.Callout
import org.orbitmaps.app.nav.SpeedLimit

class SpeedAlertsUiTest {
    private val metric = Units(UnitSystem.METRIC)
    private val us = Units(UnitSystem.IMPERIAL, "US")

    @Test
    fun overSpeedWords() {
        assertEquals("Over the speed limit of 80 km/h", SpeedText.overSpeed(SpeedLimit(80, "km/h"), metric))
        assertEquals("Over the estimated speed limit of 50 km/h", SpeedText.overSpeed(SpeedLimit(50, "km/h", inferred = true), metric))
        assertEquals("Over the speed limit of 30 mph", SpeedText.overSpeed(SpeedLimit(30, "mph"), us))
        assertEquals("Over the speed limit", SpeedText.overSpeed(null, metric))
    }

    @Test
    fun calloutWords() {
        val limit = Callout(Callout.Kind.LIMIT, SpeedLimit(80, "km/h"), 885.0)
        assertEquals("80", SpeedText.calloutNumber(limit, metric))
        assertEquals("Ahead: speed limit 80 km/h in 900 m", SpeedText.callout(limit, metric))
        val cam = Callout(Callout.Kind.CAMERA, SpeedLimit(100, "km/h"), 1_240.0)
        assertEquals("Ahead: speed camera, limit 100 km/h, in 1.2 km", SpeedText.callout(cam, metric))
        assertEquals("62", SpeedText.calloutNumber(cam, us))
        val bare = Callout(Callout.Kind.CAMERA, null, 1_000.0)
        assertEquals("", SpeedText.calloutNumber(bare, metric))
        assertEquals("Ahead: speed camera in 1.0 km", SpeedText.callout(bare, metric))
    }

    @Test
    fun zoneWords() {
        val z = SpeedZone("1", 1_000.0, 6_000.0, SpeedLimit(80, "km/h"), "")
        val shown = ZoneTracker.Shown(z, 76.4, 3_200.0, over = false)
        assertEquals("Average speed check, limit 80 km/h, for 3.2 km", SpeedText.zoneEntered(shown, ZoneTracker.Event.Entered(z), metric))
        assertEquals("End of average speed check, average 76 km/h", SpeedText.zoneLeft(ZoneTracker.Event.Left(z, 76.4, false), metric))
        assertEquals("End of average speed check, average 91 km/h, over the limit", SpeedText.zoneLeft(ZoneTracker.Event.Left(z, 91.0, true), metric))
        assertEquals("End of average speed check", SpeedText.zoneLeft(ZoneTracker.Event.Left(z, null, false), metric))
        assertEquals("76", SpeedText.average(76.4, metric))
        assertEquals("–", SpeedText.average(null, metric))
        assertEquals(
            "Speed 78 km/h. Average speed check: average 76 km/h, 3.2 km left",
            SpeedText.zonePanel(78, shown, metric),
        )
        assertEquals(
            "Speed 78 km/h. Average speed check: average –, 3.2 km left",
            SpeedText.zonePanel(78, shown.copy(averageKmh = null), metric),
        )
    }

    @Test
    fun overviewWords() {
        assertEquals(
            "25 min and 12 km to go, arriving at 14:32. 14 traffic lights and 2 toll gates ahead.",
            OverviewText.summary("25 min", "12 km", "14:32", AheadCounts(14, 2)),
        )
        assertEquals(
            "25 min and 12 km to go, arriving at 14:32. 1 traffic light ahead, no toll gates.",
            OverviewText.summary("25 min", "12 km", "14:32", AheadCounts(1, 0)),
        )
        // A pack built before traffic signals: no light count at all
        assertEquals(
            "25 min and 12 km to go, arriving at 14:32. 1 toll gate ahead.",
            OverviewText.summary("25 min", "12 km", "14:32", AheadCounts(null, 1)),
        )
        assertEquals("No toll gates", OverviewText.tolls(0))
        assertEquals("Back to driving. Returns by itself after 15 seconds", OverviewText.backDescription(9))
        assertEquals("Back to driving", OverviewText.backDescription(null))
    }

    @Test
    fun edgeSweepTiming() {
        assertEquals(0f, EdgeSweep.phase(0), 1e-6f)
        assertEquals(0.5f, EdgeSweep.phase(600), 1e-6f)
        assertEquals(0f, EdgeSweep.phase(EdgeSweep.PERIOD_MS), 1e-6f)
        assertEquals(1f, EdgeSweep.topAlpha(0f), 1e-6f)
        assertEquals(0f, EdgeSweep.topAlpha(0.5f), 1e-6f)
        assertEquals(0f, EdgeSweep.bottomAlpha(0.5f), 1e-6f)
        assertEquals(1f, EdgeSweep.bottomAlpha(1f), 1e-6f)
        // At most 30 steps a second
        assertEquals(true, 1_000 / EdgeSweep.FRAME_MS <= 30)
    }

    @Test
    fun theEstimatedGlowSweepsOnceThenItsFrameLoopEnds() {
        // Over a posted limit the sweep goes on for as long as the driver is over.
        assertEquals(null, EdgeSweep.sweeps(estimated = false))
        assertEquals(true, EdgeSweep.running(3_600_000L, EdgeSweep.sweeps(estimated = false)))
        // Over an estimated limit: one sweep as it comes on, then a still amber edge (no frames).
        assertEquals(1, EdgeSweep.sweeps(estimated = true))
        assertEquals(true, EdgeSweep.running(EdgeSweep.PERIOD_MS - 1, EdgeSweep.sweeps(estimated = true)))
        assertEquals(false, EdgeSweep.running(EdgeSweep.PERIOD_MS, EdgeSweep.sweeps(estimated = true)))
        // Softer than the posted limit's steady red edge.
        assertEquals(true, EdgeSweep.ESTIMATED_STEADY < EdgeSweep.STEADY)
    }
}
