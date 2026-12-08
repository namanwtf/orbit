package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.location.fusion.Scenarios
import org.orbitmaps.app.map.FrameCap
import org.orbitmaps.app.map.RouteLevel
import org.orbitmaps.app.map.RouteTrail
import org.orbitmaps.app.map.TrailPlan
import org.orbitmaps.app.map.LevelRun
import org.orbitmaps.app.nav.FollowGlide
import org.orbitmaps.app.nav.TravelMode

/** When the per-frame follow loop, and the route split it moves, stop asking for frames. */
class GlideStopTest {
    private val o = LngLat(77.326, 28.570)
    private val line = listOf(Scenarios.offset(o, 0.0, 0.0), Scenarios.offset(o, 0.0, 2_000.0))
    private val cum = cumulative(line)

    private fun on(along: Double, speed: Double) =
        FollowGlide.Target(line, cum, true, along, pointAlong(line, cum, along).first, null, speed, 17.0, 45.0, false, 1_000)

    @Test
    fun theLoopRunsOnlyWhileFollowingAnUnfinishedTripOnTheMapWithAnimations() {
        assertTrue(GlideGate.runs(navigating = true, arrived = false, following = true, animationsOff = false, mapInFront = true))
        assertFalse("no trip", GlideGate.runs(navigating = false, arrived = false, following = true, animationsOff = false, mapInFront = true))
        assertFalse("arrived", GlideGate.runs(navigating = true, arrived = true, following = true, animationsOff = false, mapInFront = true))
        assertFalse("panned or overview", GlideGate.runs(navigating = true, arrived = false, following = false, animationsOff = false, mapInFront = true))
        assertFalse("animations off", GlideGate.runs(navigating = true, arrived = false, following = true, animationsOff = true, mapInFront = true))
        assertFalse("map covered", GlideGate.runs(navigating = true, arrived = false, following = true, animationsOff = false, mapInFront = false))
    }

    @Test
    fun drivingIsCappedFarBelowAFastScreensRefreshRate() {
        for (saver in listOf(false, true)) {
            for (mode in TravelMode.entries) {
                for (compact in listOf(false, true)) {
                    val fps = FrameCap.maxFps(navigating = true, mode = mode, freeDrive = false, compact = compact, saver = saver)
                    assertTrue("$mode saver=$saver compact=$compact: $fps", fps in 1..30)
                }
            }
        }
        assertEquals(30, FrameCap.maxFps(navigating = true, mode = TravelMode.DRIVE, freeDrive = false, compact = false, saver = false))
        assertEquals(20, FrameCap.maxFps(navigating = true, mode = TravelMode.DRIVE, freeDrive = false, compact = false, saver = true))
    }

    @Test
    fun aCarThatStopsWithoutBeingHeldStillStopsTheFrames() {
        val g = FollowGlide()
        var t = 0L
        var along = 100.0
        // Driving at 14 m/s, a fix a second.
        repeat(5) {
            g.onFix(on(along, 14.0), t)
            repeat(30) { t += 33; g.frame(t) }
            along += 14.0
        }
        // Then standing: the same place, speed 0, fix after fix (the deadband has not held it yet).
        var lastFixFrames = -1
        repeat(5) {
            g.onFix(on(along, 0.0), t)
            var frames = 0
            repeat(30) {
                t += 33
                if (g.frame(t) != null) frames++
            }
            lastFixFrames = frames
        }
        assertEquals("no frame for a fix that moves nothing", 0, lastFixFrames)
        assertNull(g.frame(t + 33))
    }

    @Test
    fun aStandingCarMovesNothingOnTheMap() {
        val trail = RouteTrail.of(cum, listOf(LevelRun(0.0, cum.last(), RouteLevel.GROUND))) { 0x3366ff }
        val plan = TrailPlan(trail)
        assertTrue(plan.update(500.0, 0))
        // Thirty frames a second for ten seconds, GPS jitter under the step: nothing changes.
        var changes = 0
        for (i in 1..300) {
            val jitter = if (i % 2 == 0) 0.1 else 0.0
            if (plan.update(500.0 + jitter, i * 33L)) changes++
        }
        assertEquals(0, changes)
    }
}
