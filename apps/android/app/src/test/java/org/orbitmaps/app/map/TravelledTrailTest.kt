package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The faded look of the already-driven part of the route behind the car (map/TravelledTrail). */
class TravelledTrailTest {
    @Test
    fun theDrivenTailIsFaintlySeeThroughNotAnOpaqueBand() {
        // Quieter than the opaque live route ahead, but still plainly there (never hidden).
        assertTrue("the trail is see-through", TravelledTrail.OPACITY < 1f)
        assertTrue("the trail stays visible", TravelledTrail.OPACITY >= 0.4f)
    }

    @Test
    fun theGroundAndBridgeTailsFadeToTheTrailOpacity() {
        assertEquals(TravelledTrail.OPACITY, TravelledTrail.opacity(RouteLevel.GROUND), 0f)
        assertEquals(TravelledTrail.OPACITY, TravelledTrail.opacity(RouteLevel.RAISED), 0f)
    }

    @Test
    fun theTunnelTailKeepsTheDimmedTunnelLook() {
        // In a tunnel the driven grey stays as dim as the tunnel line it greys out, not fainter still.
        assertEquals(OrbitStyle.TUNNEL_OPACITY.toFloat(), TravelledTrail.opacity(RouteLevel.TUNNEL), 0f)
    }
}
