package org.orbitmaps.app.stops

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.Place
import org.orbitmaps.app.features.HighwayStop
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.ServiceInfo
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative

/** "Add as stop" from the highway sheet: insertion order, refusals, side of the road, detour words and Undo. */
class AheadStopTest {
    private fun place(name: String, lon: Double, lat: Double = 28.5) = Place(name, null, LngLat(lon, lat))

    private val early = place("Early", 77.30)
    private val late = place("Late", 77.50)
    private val cng = place("CNG station", 77.40)
    private val dest = place("Home", 77.90)
    private val metric = Units(UnitSystem.METRIC, "IN")

    @Test
    fun withAStopFurtherOnTheNewStopIsTheNext() {
        val plan = AheadStop.plan(listOf(late), listOf(20_000.0), cng, 10_000.0, 5_000.0, dest)
        assertEquals(AheadStop.Insert(listOf(cng, late), 0), plan)
    }

    @Test
    fun withAStopBeforeItTheNewStopComesAfterThatOne() {
        val plan = AheadStop.plan(listOf(early, late), listOf(7_000.0, 20_000.0), cng, 10_000.0, 5_000.0, dest)
        assertEquals(AheadStop.Insert(listOf(early, cng, late), 1), plan)
        // Every stop before it: the last stop before the destination.
        val last = AheadStop.plan(listOf(early), listOf(7_000.0), cng, 10_000.0, 5_000.0, dest)
        assertEquals(AheadStop.Insert(listOf(early, cng), 1), last)
    }

    @Test
    fun noStopsYetMakesItTheOnlyOne() {
        assertEquals(AheadStop.Insert(listOf(cng), 0), AheadStop.plan(emptyList(), emptyList(), cng, 10_000.0, 5_000.0, dest))
        // Positions that do not match the stops: the next stop, as the along-route list does.
        assertEquals(AheadStop.Insert(listOf(cng, early), 0), AheadStop.plan(listOf(early), emptyList(), cng, 10_000.0, 5_000.0, dest))
    }

    @Test
    fun aPlacePassedOrTooCloseIsRefused() {
        val behind = AheadStop.plan(emptyList(), emptyList(), cng, 4_900.0, 5_000.0, dest)
        assertEquals(AheadStop.Refused("CNG station is too close or already behind you."), behind)
        val tooClose = AheadStop.plan(emptyList(), emptyList(), cng, 5_100.0, 5_000.0, dest)
        assertTrue(tooClose is AheadStop.Refused)
        assertTrue(AheadStop.plan(emptyList(), emptyList(), cng, 5_000.0 + AheadStop.PASSED_M, 5_000.0, dest) is AheadStop.Insert)
    }

    @Test
    fun aDuplicateTapAddsNothing() {
        // Already a stop (the first tap went through).
        val again = AheadStop.plan(listOf(cng), listOf(10_000.0), place("CNG again", 77.40001), 10_000.0, 5_000.0, dest)
        assertEquals(AheadStop.Refused("CNG again is already a stop."), again)
        // The first tap still being planned.
        val pending = AheadStop.plan(emptyList(), emptyList(), cng, 10_000.0, 5_000.0, dest, pending = cng)
        assertEquals(AheadStop.Refused("CNG station is being added."), pending)
        // The destination itself.
        assertTrue(AheadStop.plan(emptyList(), emptyList(), place("Home", 77.90), 10_000.0, 5_000.0, dest) is AheadStop.Refused)
    }

    @Test
    fun aFullTripIsRefused() {
        val seven = (1..StopPlan.MAX_STOPS).map { place("S$it", 77.6 + it * 0.01) }
        val plan = AheadStop.plan(seven, seven.indices.map { 20_000.0 + it }, cng, 10_000.0, 5_000.0, dest)
        assertTrue(plan is AheadStop.Refused)
    }

    @Test
    fun stopsAlongComeFromTheLegsElseTheLine() {
        // Legs: stop reached (0), next stop at 12 km, then 30 km, destination at 50 km (route metres = line metres ×2 here).
        val legs = listOf(5_000.0, 12_000.0, 30_000.0, 50_000.0)
        assertEquals(listOf(6_000.0, 15_000.0), AheadStop.stopsAlong(legs, 1, 2, { it / 2 }, { error("legs known") }))
        // Legs that do not cover the stops: the projection, never going back.
        assertEquals(listOf(9_000.0, 9_000.0), AheadStop.stopsAlong(listOf(50_000.0), 0, 2, { it }, { i -> if (i == 0) 9_000.0 else 8_000.0 }))
        assertEquals(emptyList<Double>(), AheadStop.stopsAlong(legs, 0, 0, { it }, { 0.0 }))
    }

    @Test
    fun sideOfTheRoad() {
        // A road due north along 77.0 E.
        val line = listOf(LngLat(77.0, 28.0), LngLat(77.0, 28.1))
        val cum = cumulative(line)
        assertEquals(AheadStop.Side.RIGHT, AheadStop.side(line, cum, 5_000.0, LngLat(77.001, 28.045), 98.0))
        assertEquals(AheadStop.Side.LEFT, AheadStop.side(line, cum, 5_000.0, LngLat(76.999, 28.045), 98.0))
        // On the road: not told.
        assertNull(AheadStop.side(line, cum, 5_000.0, LngLat(77.00001, 28.045), 1.0))
        assertNull(AheadStop.side(emptyList(), DoubleArray(0), 0.0, LngLat(77.0, 28.0), 50.0))
    }

    @Test
    fun whereAndDetourWords() {
        assertEquals("4.8 km ahead · on your left", AheadStop.where(4_800.0, AheadStop.Side.LEFT, metric))
        assertEquals("12.0 km ahead", AheadStop.where(12_000.0, null, metric))
        assertEquals("+3 min, +1.2 km", AheadStop.detour(185.0, 1_200.0, metric))
        assertEquals("+1 min, +400 m", AheadStop.detour(20.0, 400.0, metric))
        assertEquals("Almost no detour", AheadStop.detour(12.0, 30.0, metric))
        // The new route a little shorter than the old one (a better line): never a minus.
        assertEquals("Almost no detour", AheadStop.detour(-40.0, -300.0, metric))
        assertEquals("+1 h 05 min, +80 km", AheadStop.detour(3_900.0, 80_000.0, metric))
        assertEquals("+2 min, +0.6 mi", AheadStop.detour(130.0, 1_000.0, Units(UnitSystem.IMPERIAL, "US")))
    }

    @Test
    fun undoTakesOutOnlyTheAddedStop() {
        assertEquals(listOf(early, late), AheadStop.undo(listOf(early, cng, late), cng))
        // A stop reached meanwhile stays reached; the rest is as before.
        assertEquals(listOf(late), AheadStop.undo(listOf(cng, late), cng))
        // Reached or skipped already: nothing to undo.
        assertNull(AheadStop.undo(listOf(late), cng))
    }

    // ---- The flow (AheadStops) with a fake router and replanner ----

    private class Replan(val stops: List<Place>, val searching: String?, val changed: String?, val spoken: String?, val failed: String?, val onDone: () -> Unit, val onFailed: () -> Unit)

    private fun stop(at: Double) = HighwayStop(RoadFeature("fuel", cng.position, "CNG station", ""), at, ServiceInfo.UNKNOWN)

    private fun flow(trip: () -> AheadTrip?, onDevice: Boolean = true, route: Pair<Double, Double>? = 1_400.0 to 21_200.0, clock: () -> Long = { 0L }): Triple<AheadStops, MutableList<Replan>, MutableList<String>> {
        val replans = ArrayList<Replan>()
        val messages = ArrayList<String>()
        val f = AheadStops(
            scope = CoroutineScope(Dispatchers.Unconfined),
            now = clock,
            trip = trip,
            onDevice = { onDevice },
            route = { route },
            replan = { s, a, b, c, d, done, failed -> replans += Replan(s, a, b, c, d, done, failed) },
            message = { messages += it },
        )
        return Triple(f, replans, messages)
    }

    private fun trip(remaining: List<Place> = emptyList(), at: List<Double> = emptyList()) =
        AheadTrip(remaining, at, dest, 5_000.0, 1_200.0, 20_000.0, emptyList(), DoubleArray(0))

    @Test
    fun aTapWorksOutTheDetourOnceAndAddPlansTheTrip() {
        var routed = 0
        val replans = ArrayList<Replan>()
        val f = AheadStops(
            CoroutineScope(Dispatchers.Unconfined), { 1_000L }, { trip() }, { true },
            { routed++; 1_400.0 to 21_200.0 },
            { s, a, b, c, d, done, failed -> replans += Replan(s, a, b, c, d, done, failed) },
            {},
        )
        f.open(stop(9_800.0), "CNG station", fromCard = false)
        assertEquals(1, routed)
        val c = f.choice.value!!
        assertEquals(AheadDetour.Ready(200.0, 1_200.0), c.detour)
        assertEquals(4_800.0, c.aheadM, 1e-9)
        assertTrue(c.canAdd)
        f.add()
        assertNull(f.choice.value)
        assertEquals(1, routed)
        val r = replans.single()
        assertEquals(listOf("CNG station"), r.stops.map { it.name })
        assertEquals("Adding stop: CNG station...", r.searching)
        assertEquals("Stop added: CNG station.", r.spoken)
        assertEquals("No route through CNG station. Your trip is unchanged.", r.failed)
        assertNull(f.undo.value)
        r.onDone()
        assertEquals("Stop added: CNG station", f.undo.value!!.text)
        assertEquals(1_000L, f.undo.value!!.atMs)
    }

    @Test
    fun aSecondTapWhileAddingAddsNothing() {
        val (f, replans, messages) = flow({ trip() })
        f.open(stop(9_800.0), "CNG station", fromCard = true)
        f.add()
        f.open(stop(9_800.0), "CNG station", fromCard = true)
        assertEquals(AheadDetour.Refused("CNG station is being added."), f.choice.value!!.detour)
        assertFalse(f.choice.value!!.canAdd)
        f.add()
        assertEquals(1, replans.size)
        assertEquals(listOf("CNG station is being added."), messages)
    }

    @Test
    fun noRouteKeepsTheCurrentRouteAndOffersNoAdd() {
        val (f, replans, _) = flow({ trip() }, route = null)
        f.open(stop(9_800.0), "CNG station", fromCard = false)
        assertEquals(AheadDetour.NoRoute, f.choice.value!!.detour)
        assertFalse(f.choice.value!!.canAdd)
        assertTrue(replans.isEmpty())
    }

    @Test
    fun onlineRoutingWorksOutNothing() {
        var routed = 0
        val f = AheadStops(CoroutineScope(Dispatchers.Unconfined), { 0L }, { trip() }, { false }, { routed++; null }, { _, _, _, _, _, _, _ -> }, {})
        f.open(stop(9_800.0), "CNG station", fromCard = false)
        assertEquals(AheadDetour.Online, f.choice.value!!.detour)
        assertEquals(0, routed)
        assertTrue(f.choice.value!!.canAdd)
    }

    @Test
    fun undoPlansTheTripWithoutTheStopAndAsksNothing() {
        var now = 0L
        var remaining = listOf(late)
        val (f, replans, _) = flow({ trip(remaining, remaining.map { if (it == late) 20_000.0 else 9_800.0 }) }, clock = { now })
        f.open(stop(9_800.0), "CNG station", fromCard = false)
        f.add()
        assertEquals(listOf("CNG station", "Late"), replans.single().stops.map { it.name })
        replans.single().onDone()
        remaining = replans.single().stops
        now = 3_000L
        f.undoAdd()
        assertNull(f.undo.value)
        val back = replans[1]
        assertEquals(listOf(late), back.stops)
        assertEquals("Stop removed: CNG station. Back to your route.", back.changed)
        assertEquals("No route without CNG station from here. CNG station stays a stop.", back.failed)
    }

    @Test
    fun undoAfterItsTimeOrOfAStopGoneDoesNothing() {
        var now = 0L
        var remaining = emptyList<Place>()
        val (f, replans, messages) = flow({ trip(remaining, remaining.map { 9_800.0 }) }, clock = { now })
        f.open(stop(9_800.0), "CNG station", fromCard = false)
        f.add()
        replans.single().onDone()
        val u = f.undo.value!!
        // Its time is up (the chip's timer): gone, and Undo does nothing.
        f.dismissUndo(u)
        assertNull(f.undo.value)
        f.undoAdd()
        assertEquals(1, replans.size)
        // Again, in time, but the stop was reached meanwhile.
        now = 10L
        f.open(stop(9_800.0), "CNG station", fromCard = false)
        f.add()
        replans.last().onDone()
        // The first confirmation's timer ends late: the newer one stays.
        val u2 = f.undo.value!!
        assertTrue(u2 != u)
        f.dismissUndo(u)
        assertEquals(u2, f.undo.value)
        f.undoAdd()
        assertEquals(2, replans.size)
        assertEquals(listOf("CNG station is no longer a stop on this trip."), messages)
        assertNull(f.undo.value)
    }

    @Test
    fun resetForgetsEverything() {
        val (f, replans, _) = flow({ trip() })
        f.open(stop(9_800.0), "CNG station", fromCard = false)
        f.add()
        replans.single().onDone()
        f.open(stop(9_800.0), "CNG station", fromCard = false)
        f.reset()
        assertNull(f.choice.value)
        assertNull(f.undo.value)
    }
}
