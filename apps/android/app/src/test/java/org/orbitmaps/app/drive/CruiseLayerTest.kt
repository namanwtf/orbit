package org.orbitmaps.app.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat

class CruiseLayerTest {
    private val origin = LngLat(10.0, 50.0)

    /** [m] metres east of [origin] (heading 90°). */
    private fun east(m: Double) = LngLat(origin.lon + m / (111_195.0 * Math.cos(Math.toRadians(origin.lat))), origin.lat)

    private fun exit(m: Double, label: String, ref: String) = RoadFeature("exit", east(m), label, ref)
    private fun ess(kind: String, at: Double, label: String = "") = RouteFeature(RoadFeature(kind, east(at), label, ""), at)

    private val candidates = listOf(exit(800.0, "Mill Road", "12"))
    private val ahead = listOf(ess("fuel", 500.0, "BP"), ess("charging", 900.0, "Ionity"), ess("services", 1_500.0, "Helong"))

    @Test
    fun aDormantLayerShowsNothing() {
        val layer = CruiseLayer()
        assertFalse(layer.isActive)
        val ui = layer.onFix(candidates, ahead, origin, 90.0, held = false, timeMs = 0L, batterySaver = false)
        assertFalse(ui.active)
        assertNull(ui.whatAhead)
        assertTrue(ui.essentials.isEmpty())
    }

    @Test
    fun enteringFillsTheLayerOnTheNextFix() {
        val layer = CruiseLayer()
        layer.enter()
        assertTrue(layer.isActive)
        val ui = layer.onFix(candidates, ahead, origin, 90.0, held = false, timeMs = 0L, batterySaver = false)
        assertTrue(ui.active)
        assertEquals("Exit 12 · Mill Road", ui.whatAhead!!.label)
        assertEquals(800.0, ui.whatAhead!!.distanceM, 5.0)
        assertEquals(3, ui.essentials.size)
        assertEquals(CruiseEssentials.Kind.FUEL, ui.essentials[0].kind)
    }

    @Test
    fun leavingEmptiesTheLayerAndIsReversible() {
        val layer = CruiseLayer()
        layer.enter()
        layer.onFix(candidates, ahead, origin, 90.0, held = false, timeMs = 0L, batterySaver = false)
        layer.leave()
        assertFalse(layer.isActive)
        val off = layer.onFix(candidates, ahead, origin, 90.0, held = false, timeMs = 1_000L, batterySaver = false)
        assertFalse(off.active)
        // Re-entering starts afresh and fills again — nothing lost.
        layer.enter()
        val on = layer.onFix(candidates, ahead, origin, 90.0, held = false, timeMs = 2_000L, batterySaver = false)
        assertTrue(on.active)
        assertEquals("12", on.whatAhead!!.ref)
    }

    @Test
    fun distancesShrinkWithTheCarBetweenRecomputes() {
        var recompute = true
        val layer = CruiseLayer(cadence = { _, _, _ -> recompute })
        layer.enter()
        val first = layer.onFix(candidates, ahead, origin, 90.0, held = false, timeMs = 0L, batterySaver = false)
        assertEquals(800.0, first.whatAhead!!.distanceM, 5.0)
        assertEquals(500.0, first.essentials[0].distanceM, 5.0)
        // No recompute now: the car has driven 200 m on, so the numbers drop by ~200 m without a re-scan.
        recompute = false
        val moved = layer.onFix(candidates, ahead, east(200.0), 90.0, held = false, timeMs = 1_000L, batterySaver = false)
        assertEquals(600.0, moved.whatAhead!!.distanceM, 6.0)
        assertEquals(300.0, moved.essentials[0].distanceM, 6.0)
    }

    @Test
    fun whatIsAheadDropsOnceTheCarHasPassedIt() {
        var recompute = true
        val layer = CruiseLayer(cadence = { _, _, _ -> recompute })
        layer.enter()
        layer.onFix(candidates, ahead, origin, 90.0, held = false, timeMs = 0L, batterySaver = false)
        recompute = false
        // Driven past the 800 m exit: it is behind now, so nothing is shown ahead.
        val past = layer.onFix(candidates, ahead, east(900.0), 90.0, held = false, timeMs = 1_000L, batterySaver = false)
        assertNull(past.whatAhead)
    }

    @Test
    fun aHeldFixDoesNotRecomputeAndKeepsWhatWasShown() {
        val seen = ArrayList<Boolean>()
        val layer = CruiseLayer(cadence = { _, _, _ -> seen.add(true); true })
        layer.enter()
        layer.onFix(candidates, ahead, origin, 90.0, held = false, timeMs = 0L, batterySaver = false)
        val before = seen.size
        val held = layer.onFix(candidates, ahead, origin, 90.0, held = true, timeMs = 1_000L, batterySaver = false)
        assertEquals("the cadence is not even consulted while held", before, seen.size)
        assertEquals("12", held.whatAhead!!.ref)
    }

    @Test
    fun batterySaverHoldsToASingleEssential() {
        val layer = CruiseLayer()
        layer.enter()
        val ui = layer.onFix(candidates, ahead, origin, 90.0, held = false, timeMs = 0L, batterySaver = true)
        assertEquals(1, ui.essentials.size)
        assertEquals(CruiseEssentials.Kind.FUEL, ui.essentials[0].kind)
    }

    @Test
    fun theRealCadenceKeepsRecomputesRareWhileDriving() {
        var recomputes = 0
        // The real rule, wrapped only to count how often it fires the heavy re-scan.
        val layer = CruiseLayer(cadence = { l, n, t -> CruiseCadence.due(l, n, t).also { if (it) recomputes++ } })
        layer.enter()
        // One fix a second at 20 m/s for a minute (~1.2 km): the HUD distance keeps falling every fix
        // (shifted with the car), but the scan of the index runs only now and then.
        for (i in 0..60) {
            layer.onFix(candidates, ahead, east(i * 20.0), 90.0, held = false, timeMs = i * 1_000L, batterySaver = false)
        }
        // Over ~1.2 km with an 80 m / 2 s normal cadence, far fewer than the 61 fixes triggered a re-scan.
        assertTrue("recomputes=$recomputes", recomputes in 1..20)
    }
}
