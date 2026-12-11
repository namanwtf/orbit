package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.pointAlong
import org.orbitmaps.app.location.fusion.Scenarios
import org.orbitmaps.app.nav.CameraModel
import org.orbitmaps.app.nav.CameraPose
import org.orbitmaps.app.nav.FollowGlide

/** Which zoom the follow keeps when it picks up from the camera on screen. */
class SeedZoomTest {
    private val o = LngLat(77.326, 28.570)
    private val line = listOf(Scenarios.offset(o, 0.0, 0.0), Scenarios.offset(o, 0.0, 2_000.0))
    private val cum = cumulative(line)

    @Test
    fun onlyAZoomTheUsersHandSetWhileFollowingIsKept() {
        assertTrue("a pinch while following", SeedZoom.keeps(handOnMap = true, freshFollow = false))
        assertFalse("the trip starting from the route preview", SeedZoom.keeps(handOnMap = false, freshFollow = true))
        assertFalse("back in front", SeedZoom.keeps(handOnMap = false, freshFollow = false))
        assertFalse("a fresh follow after a pan", SeedZoom.keeps(handOnMap = true, freshFollow = true))
    }

    @Test
    fun aRealTripStartedAtAStandstillFollowsAtStreetLevel() {
        // As the drive screen does it: the first fix of a trip with the car standing (speed 0) and
        // the turn 125 m ahead, the loop picking up from the route preview's whole-trip camera
        // (zoom 9), then the stationary deadband holding the car (no second fix).
        val zoom = CameraModel.zoomFor(0.0) + 0.7 * (1 - 125.0 / 250.0)
        val g = FollowGlide()
        g.onFix(FollowGlide.Target(line, cum, true, 0.0, pointAlong(line, cum, 0.0).first, null, 0.0, zoom, 52.5, false, 1_000), 0)
        g.rebase(CameraPose(line[0], 0.0, 9.0, 0.0), 0, SeedZoom.keeps(handOnMap = false, freshFollow = g.needsSeed))
        g.hold(0)
        var t = 0L
        var shown = 9.0
        repeat(300) { t += 33; g.frame(t)?.let { shown = it.pose.zoom } }
        assertEquals(zoom, shown, 0.01)
        assertTrue("street level", shown >= 16.0)
    }
}
