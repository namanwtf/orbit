package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RoadFeatures
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.features.SpeedBreakers
import org.orbitmaps.app.geo.LngLat

/** "Speed breaker ahead" on a trip (nav/SpeedBreakerWatch): once per group, above 15 km/h, only with the setting on. */
class SpeedBreakerWatchTest {
    private val city = 40 / 3.6

    private fun bump(at: Double, lat: Double = 28.6 + at / 111_195.0) = RouteFeature(RoadFeature("bump", LngLat(77.2, lat), "", "bump"), at)

    /** Drives [groups] from [from] to [to] m in 10 m fixes at [speed] m/s; the fixes on which the warning is said. */
    private fun drive(
        w: SpeedBreakerWatch,
        groups: List<SpeedBreakers.Cluster>,
        from: Double,
        to: Double,
        speed: Double = city,
        enabled: Boolean = true,
    ): List<Double> {
        val said = ArrayList<Double>()
        var t = from
        while (t <= to) {
            if (w.update(groups, t, speed, enabled).say) said += t
            t += 10.0
        }
        return said
    }

    @Test
    fun aBumpOnTheRouteIsAnnouncedOnce() {
        val groups = SpeedBreakers.clusters(listOf(bump(1_000.0)))
        // Said once as it comes within 200 m; not again on the way to it or past it.
        assertEquals(listOf(800.0), drive(SpeedBreakerWatch(), groups, 0.0, 1_300.0))
    }

    @Test
    fun aBumpOnTheLineIsSaidOneThirtyMetresOffIsNot() {
        // From the pack rows through the route match to the warning.
        val line = listOf(LngLat(77.2, 28.6), LngLat(77.2, 28.609), LngLat(77.2, 28.618))
        val m = RoadFeatures.parse(
            """{"v":1,"items":[["bump",77.2,28.605,"","bump"],["bump",77.200307,28.612,"","bump"]]}""",
        ).matchRoute(line)
        val w = SpeedBreakerWatch()
        var count = 0
        var t = 0.0
        while (t <= 2_000.0) {
            if (w.update(m.bumps, t, city, enabled = true).say) count++
            t += 10.0
        }
        assertEquals(1, count)
        assertEquals(listOf(LngLat(77.2, 28.605)), m.bumps.flatMap { it.rows }.map { it.feature.position })
    }

    @Test
    fun aRowOfBumpsIsOneWarningAndTheSignStaysThroughIt() {
        val groups = SpeedBreakers.clusters(listOf(bump(1_000.0), bump(1_080.0), bump(1_160.0), bump(1_400.0)))
        val w = SpeedBreakerWatch()
        // One warning for the three, one for the bump 240 m after the last of them.
        assertEquals(listOf(800.0, 1_200.0), drive(w, groups, 0.0, 1_500.0))
        val w2 = SpeedBreakerWatch()
        val before = w2.update(groups, 900.0, city, true)
        assertEquals(SpeedBreakerWatch.Sign(100.0, several = true), before.sign)
        assertEquals("Speed breakers ahead", SpeedBreakerWatch.spoken(before.sign!!))
        // Among them: "ahead", 0 m to go.
        assertEquals(SpeedBreakerWatch.Sign(0.0, several = true), w2.update(groups, 1_100.0, city, true).sign)
        // Past the last of the three: the next bump, alone.
        val next = w2.update(groups, 1_250.0, city, true).sign!!
        assertEquals(150.0, next.distanceM, 0.01)
        assertFalse(next.several)
        assertEquals("Speed breaker ahead", SpeedBreakerWatch.spoken(next))
        assertNull(w2.update(groups, 1_400.0, city, true).sign)
    }

    @Test
    fun notSaidWhenCrawlingAndSaidOnceTheCarSpeedsUp() {
        val groups = SpeedBreakers.clusters(listOf(bump(1_000.0)))
        // At 10 km/h the whole way: the sign only.
        val slow = SpeedBreakerWatch()
        assertTrue(drive(slow, groups, 0.0, 1_100.0, speed = 10 / 3.6).isEmpty())
        assertTrue(slow.update(groups, 900.0, 10 / 3.6, true).sign != null)
        // Crawling into range, then 30 km/h 120 m before it: said then.
        val w = SpeedBreakerWatch()
        assertTrue(drive(w, groups, 790.0, 870.0, speed = 10 / 3.6).isEmpty())
        assertEquals(listOf(880.0), drive(w, groups, 880.0, 1_100.0, speed = 30 / 3.6))
    }

    @Test
    fun notSaidWhenTooCloseToBeOfUse() {
        // The route starts 20 m before a bump: the words would end after it.
        val groups = SpeedBreakers.clusters(listOf(bump(20.0)))
        assertTrue(drive(SpeedBreakerWatch(), groups, 0.0, 100.0).isEmpty())
    }

    @Test
    fun theSettingOffShowsAndSaysNothing() {
        val groups = SpeedBreakers.clusters(listOf(bump(1_000.0)))
        val w = SpeedBreakerWatch()
        assertTrue(drive(w, groups, 0.0, 1_100.0, enabled = false).isEmpty())
        assertEquals(SpeedBreakerWatch.Update.NONE, w.update(groups, 900.0, city, enabled = false))
    }

    @Test
    fun afterARerouteAGroupAlreadySaidIsNotSaidAgain() {
        val first = bump(1_000.0)
        val w = SpeedBreakerWatch()
        assertEquals(listOf(800.0), drive(w, SpeedBreakers.clusters(listOf(first)), 0.0, 850.0))
        // Rerouted: the same bump at a new distance on the new route.
        val rerouted = SpeedBreakers.clusters(listOf(RouteFeature(first.feature.copy(), 300.0, offset = 2.0)))
        assertTrue(drive(w, rerouted, 0.0, 400.0).isEmpty())
        // A new trip says it again.
        w.reset()
        assertEquals(listOf(100.0), drive(w, rerouted, 0.0, 400.0))
    }

    @Test
    fun noBumpsNothingShown() {
        assertEquals(SpeedBreakerWatch.Update.NONE, SpeedBreakerWatch().update(emptyList(), 100.0, city, true))
    }

    @Test
    fun theWarningIsAnAlertSoAlertsOnlySaysItAndMuteDoesNot() {
        assertEquals(SoundKind.ALERT, SoundSource.SPEED_BREAKER.kind)
        assertTrue(SoundMode.VOICE.plays(SoundSource.SPEED_BREAKER))
        assertTrue(SoundMode.ALERTS.plays(SoundSource.SPEED_BREAKER))
        assertFalse(SoundMode.MUTE.plays(SoundSource.SPEED_BREAKER))
    }
}
