package org.orbitmaps.app.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

class RoadFeaturesTest {
    // Route: 2 km due north along lon 77.2 (Delhi-ish), then the destination.
    private val line = listOf(LngLat(77.2, 28.6), LngLat(77.2, 28.609), LngLat(77.2, 28.618))

    private val features = RoadFeatures.parse(
        """{"v":1,"items":[
            ["camera",77.2001,28.603,"","maxspeed=60"],
            ["camera",77.2001,28.6032,"",""],
            ["camera",77.21,28.605,"",""],
            ["toll",77.2002,28.612,"DND Toll",""],
            ["parking",77.201,28.6175,"P1",""],
            ["parking",77.25,28.7,"far",""],
            ["unknown",77.2,28.61,"",""]
        ]}""",
    )

    @Test
    fun matchesFeaturesOnTheRouteInOrder() {
        val m = features.matchRoute(line)
        assertEquals(listOf("camera", "toll"), m.ahead.map { it.feature.kind })
        assertEquals(60, m.ahead[0].feature.cameraLimit)
        assertEquals(333.0, m.ahead[0].at, 15.0)
        assertEquals(listOf("P1"), m.parking.map { it.first.label })
    }

    @Test
    fun nextFeatureWithinRange() {
        val ahead = features.matchRoute(line).ahead
        assertEquals("camera", RoadFeatures.next(ahead, 0.0, setOf("camera"), 800.0)?.feature?.kind)
        assertNull(RoadFeatures.next(ahead, 400.0, setOf("camera"), 800.0))
        assertEquals("toll", RoadFeatures.next(ahead, 400.0, setOf("toll"), 1000.0)?.feature?.kind)
    }
}
