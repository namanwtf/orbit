package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RoadFeatures
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat

/** "Railway crossing ahead" on a trip (nav/RailCrossingWatch): said once per crossing, the sign within range. */
class RailCrossingWatchTest {
    private val crossing = RoadFeature("level_crossing", LngLat(77.2, 28.605), "", "road")
    private val other = RoadFeature("level_crossing", LngLat(77.2, 28.612), "", "road")

    /** Drives [crossings] from [from] to [to] m in 20 m fixes; the fixes on which the warning is said. */
    private fun drive(w: RailCrossingWatch, crossings: List<RouteFeature>, from: Double, to: Double): List<Double> {
        val said = ArrayList<Double>()
        var t = from
        while (t <= to) {
            if (w.update(crossings, t).say) said += t
            t += 20.0
        }
        return said
    }

    @Test
    fun aCrossingOnTheRouteIsAnnouncedOnce() {
        val w = RailCrossingWatch()
        val route = listOf(RouteFeature(crossing, 1_000.0))
        val said = drive(w, route, 0.0, 1_200.0)
        // Said once, as it comes within range; never again on the way to it or past it.
        assertEquals(listOf(600.0), said)
    }

    @Test
    fun theSignShowsWithinRangeUntilPassed() {
        val w = RailCrossingWatch()
        val route = listOf(RouteFeature(crossing, 1_000.0))
        assertNull(w.update(route, 500.0).next)
        val near = w.update(route, 700.0)
        assertEquals(crossing, near.next?.feature)
        assertEquals(300.0, near.distanceM, 0.01)
        assertEquals(crossing, w.update(route, 990.0).next?.feature)
        assertNull(w.update(route, 1_000.0).next)
        assertNull(w.update(route, 1_100.0).next)
    }

    @Test
    fun eachCrossingIsSaidAndAfterARerouteNotAgain() {
        val w = RailCrossingWatch()
        val route = listOf(RouteFeature(crossing, 1_000.0), RouteFeature(other, 2_000.0))
        assertEquals(listOf(600.0, 1_600.0), drive(w, route, 0.0, 2_100.0))
        // The trip is rerouted before the second crossing: the new route has it at a new distance.
        val w2 = RailCrossingWatch()
        assertEquals(listOf(600.0), drive(w2, route, 0.0, 700.0))
        val rerouted = listOf(RouteFeature(crossing.copy(), 250.0, offset = 1.0))
        assertTrue(drive(w2, rerouted, 0.0, 300.0).isEmpty())
        // A new trip says it again.
        w2.reset()
        assertEquals(listOf(0.0), drive(w2, rerouted, 0.0, 300.0))
    }

    @Test
    fun aCrossingOnTheLineIsSaidOneThirtyMetresOffIsNot() {
        // From the pack rows through the route match to the warning.
        val line = listOf(LngLat(77.2, 28.6), LngLat(77.2, 28.609), LngLat(77.2, 28.618))
        val m = RoadFeatures.parse(
            """{"v":1,"items":[["level_crossing",77.2,28.605,"","road"],["level_crossing",77.20031,28.612,"","road"],["level_crossing",77.2,28.615,"","foot"]]}""",
        ).matchRoute(line)
        val w = RailCrossingWatch()
        val said = ArrayList<RouteFeature>()
        var t = 0.0
        while (t <= 2_000.0) {
            val u = w.update(m.rail, t)
            if (u.say) said += u.next!!
            t += 10.0
        }
        assertEquals(listOf(LngLat(77.2, 28.605)), said.map { it.feature.position })
    }

    @Test
    fun noCrossingsNothingShown() {
        val u = RailCrossingWatch().update(emptyList(), 100.0)
        assertNull(u.next)
        assertFalse(u.say)
    }

    @Test
    fun theWarningIsAnAlertSoAlertsOnlySaysItAndMuteDoesNot() {
        assertEquals(SoundKind.ALERT, SoundSource.RAIL_CROSSING.kind)
        assertTrue(SoundMode.VOICE.plays(SoundSource.RAIL_CROSSING))
        assertTrue(SoundMode.ALERTS.plays(SoundSource.RAIL_CROSSING))
        assertFalse(SoundMode.MUTE.plays(SoundSource.RAIL_CROSSING))
        assertEquals("Railway crossing ahead", RailCrossingWatch.SPOKEN)
    }
}
