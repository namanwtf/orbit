package org.orbitmaps.app.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.guidance.StreetLandmarks
import org.orbitmaps.guidance.phrasing.LandmarkKind

class WalkFeaturesTest {
    // 2 km due north along lon 77.2; 0.001 deg of latitude is about 111 m.
    private val line = listOf(LngLat(77.2, 28.6), LngLat(77.2, 28.609), LngLat(77.2, 28.618))

    private val features = RoadFeatures.parse(
        """{"v":1,"items":[
            ["steps",77.20005,28.602,"","len=12;n=24"],
            ["steps",77.20005,28.60202,"","len=10"],
            ["footbridge",77.2,28.606,"Skywalk","len=80"],
            ["underpass",77.2,28.612,"","len=30"],
            ["level_crossing",77.2,28.615,"",""],
            ["steps",77.2010,28.608,"","len=8"],
            ["landmark",77.20015,28.604,"HDFC Bank","bank;b"],
            ["landmark",77.2003,28.610,"Shiv Mandir","temple"],
            ["landmark",77.2020,28.611,"Far Bank","bank"],
            ["fuel",77.20025,28.6125,"","Shell"],
            ["fuel",77.20025,28.6135,"","" ],
            ["gate",77.2,28.6,"Gate 3","ref=3"]
        ]}""",
    )

    @Test
    fun walkingRowsOnTheRouteAreMatchedAndMerged() {
        val m = features.matchRoute(line)
        // the two steps rows 2 m apart are one flight; the one 80 m east of the line is not on the route
        assertEquals(listOf("steps", "footbridge", "underpass", "level_crossing"), m.walk.map { it.feature.kind })
        assertEquals(224.0, m.walk[0].at, 15.0)
        // they stay out of the driving features
        assertTrue(m.ahead.none { it.feature.kind in WalkFeatures.KINDS })
    }

    @Test
    fun landmarkRowsNearTheRouteAreCollected() {
        val m = features.matchRoute(line)
        assertEquals(listOf("HDFC Bank", "Shiv Mandir", ""), m.landmarks.map { it.label })
        // a named place 220 m from the route is not; a pump with no name and no brand is not
        assertTrue(m.landmarks.none { it.label == "Far Bank" })
    }

    @Test
    fun landmarkRowsBecomeCandidates() {
        val c = StreetLandmarks.candidates(features.matchRoute(line).landmarks)
        assertEquals(listOf(LandmarkKind.BANK, LandmarkKind.TEMPLE, LandmarkKind.FUEL), c.map { it.kind })
        assertEquals(listOf(true, false, true), c.map { it.prominent })
        assertEquals("Shell", c[2].name)
    }

    @Test
    fun notesAppearWithinEightyMetresAndStopOnceThePointIsPassed() {
        val walk = features.matchRoute(line).walk
        assertNull(WalkFeatures.next(walk, 0.0)) // steps are 220 m on
        val near = WalkFeatures.next(walk, 160.0)!!
        assertEquals("steps", near.kind)
        assertEquals("Steps in 60 m", WalkFeatures.line(near, "60 m"))
        val on = WalkFeatures.next(walk, 215.0)!!
        assertEquals("Steps ahead", WalkFeatures.line(on, "10 m"))
        // past the steps, the footbridge is next (its start is 40 m before its middle)
        val bridge = WalkFeatures.next(walk, 620.0)!!
        assertEquals("footbridge", bridge.kind)
        assertEquals("Take the footbridge", WalkFeatures.line(bridge, "5 m"))
        assertEquals("Footbridge in 70 m", WalkFeatures.line(WalkFeatures.Note("footbridge", 70.0, bridge.feature), "70 m"))
        assertEquals("Take the underpass", WalkFeatures.line(WalkFeatures.Note("underpass", 0.0, bridge.feature), "0 m"))
        assertEquals("Level crossing ahead", WalkFeatures.line(WalkFeatures.Note("level_crossing", 3.0, bridge.feature), "3 m"))
        assertNull(WalkFeatures.next(walk, 1900.0))
    }

    @Test
    fun onlyAWalkShowsThem() {
        val m = features.matchRoute(line)
        assertEquals(m.ahead, WalkFeatures.merge(m.ahead, m.walk, walking = false))
        val merged = WalkFeatures.merge(m.ahead, m.walk, walking = true)
        assertEquals(m.ahead.size + m.walk.size, merged.size)
        assertEquals(merged.sortedBy { it.at }, merged)
    }

    @Test
    fun oldPacksHaveNothingToShow() {
        val old = RoadFeatures.parse("""{"v":1,"items":[["camera",77.2001,28.603,"",""]]}""").matchRoute(line)
        assertTrue(old.walk.isEmpty())
        assertTrue(old.landmarks.isEmpty())
    }
}
