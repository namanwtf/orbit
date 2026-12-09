package org.orbitmaps.app.transit

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.transit.TransitMode
import org.orbitmaps.transit.WalkKind

class TransitWalksTest {
    private fun m(east: Double, north: Double) = LngLat(east / 111_320.0, north / 110_574.0)

    private val home = m(0.0, 0.0)
    private val stopA = m(400.0, 0.0)
    private val stopB = m(3000.0, 0.0)
    private val stopC = m(3100.0, 50.0)
    private val stopD = m(6000.0, 0.0)
    private val dest = m(6300.0, 0.0)

    private fun walk(kind: WalkKind, from: LngLat, to: LngLat, start: Long, end: Long, meters: Int, name: String = "") =
        TransitLegUi.Walk(start, end, listOf(from, to), meters, name, kind, walkSec = (end - start).toInt())

    private fun ride(from: LngLat, to: LngLat, start: Long, end: Long, line: String) = TransitLegUi.Ride(
        start, end, listOf(from, to), line, TransitMode.BUS, 0x059669, 0xFFFFFF, "", "From", "To", "", 3, "",
    )

    /** Walk 400 m to A, bus to B, change on foot to C (the next bus leaves 240 s after arriving), bus to D, walk to the destination. */
    private fun journey() = TransitOption(
        startEpochSec = 1000, endEpochSec = 3600, transfers = 1, walkMeters = 500 + 140 + 375,
        legs = listOf(
            walk(WalkKind.ACCESS, home, stopA, 1000, 1385, 500, "A"),
            ride(stopA, stopB, 1500, 2100, "1"),
            walk(WalkKind.TRANSFER, stopB, stopC, 2100, 2208, 140, "C"),
            ride(stopC, stopD, 2340, 3312, "2"),
            walk(WalkKind.EGRESS, stopD, dest, 3312, 3600, 375),
        ),
    )

    private fun straight(from: LngLat, to: LngLat, meters: Int, seconds: Int) = WalkPath(listOf(from, m(1.0, 1.0), to), meters, seconds)

    @Test
    fun theWalkToTheFirstStopLeavesEarlierOrLaterButCatchesTheSameVehicle() {
        val o = journey()
        val out = TransitWalks.apply(o) { w -> if (w.kind == WalkKind.ACCESS) WalkPath(listOf(m(5.0, 5.0), m(200.0, 30.0), m(395.0, 2.0)), 460, 360) else null }
        val w = out.legs[0] as TransitLegUi.Walk
        assertFalse(w.estimated)
        assertEquals(460, w.meters)
        assertEquals(360, w.walkSec)
        assertEquals(1385L, w.endEpochSec)
        assertEquals(1385L - 360, w.startEpochSec)
        assertEquals(w.startEpochSec, out.startEpochSec)
        assertEquals(o.endEpochSec, out.endEpochSec)
        assertEquals(460 + 140 + 375, out.walkMeters)
        // The line runs from the walk's own ends (the start, the stop) along the streets in between.
        assertEquals(listOf(home, m(5.0, 5.0), m(200.0, 30.0), m(395.0, 2.0), stopA), w.line)
        // The others stay estimates.
        assertTrue((out.legs[2] as TransitLegUi.Walk).estimated)
        assertTrue((out.legs[4] as TransitLegUi.Walk).estimated)
    }

    @Test
    fun theWalkFromTheLastStopMovesTheArrival() {
        val out = TransitWalks.apply(journey()) { w -> if (w.kind == WalkKind.EGRESS) straight(stopD, dest, 420, 330) else null }
        val w = out.legs[4] as TransitLegUi.Walk
        assertEquals(3312L, w.startEpochSec)
        assertEquals(3312L + 330, w.endEpochSec)
        assertEquals(w.endEpochSec, out.endEpochSec)
        assertEquals(1000L, out.startEpochSec)
    }

    @Test
    fun aChangeKeepsTheTimetableTimesAndSaysWhenItIsTight() {
        val ok = TransitWalks.apply(journey()) { w -> if (w.kind == WalkKind.TRANSFER) straight(stopB, stopC, 180, 140) else null }
        val w = ok.legs[2] as TransitLegUi.Walk
        assertEquals(2100L, w.startEpochSec)
        assertEquals(2208L, w.endEpochSec)
        assertEquals(140, w.walkSec)
        assertEquals(180, w.meters)
        assertFalse(w.tight) // 140 s of the 240 s between the buses
        val tight = TransitWalks.apply(journey()) { x -> if (x.kind == WalkKind.TRANSFER) straight(stopB, stopC, 400, 300) else null }
        assertTrue((tight.legs[2] as TransitLegUi.Walk).tight)
        assertEquals(240L, TransitWalks.window(journey().legs, 2))
        assertEquals(null, TransitWalks.window(journey().legs, 0))
    }

    @Test
    fun aWalkOnlyOptionArrivesWhenTheWalkEnds() {
        val o = TransitOption(0, 1500, 0, 1900, listOf(walk(WalkKind.DIRECT, home, dest, 0, 1500, 1900)))
        val out = TransitWalks.apply(o) { straight(home, dest, 1700, 1250) }
        assertEquals(1250L, out.endEpochSec)
        assertEquals(1700, out.walkMeters)
    }

    @Test
    fun nothingRoutedNothingChanged() {
        val o = journey()
        assertSame(o, TransitWalks.apply(o) { null })
        assertSame(o, runBlocking { TransitWalks.refine(listOf(o)) { _, _ -> null } }.single())
        // A router that fails (no routing data, an engine error) is the same as no route.
        assertSame(o, runBlocking { TransitWalks.refine(listOf(o)) { _, _ -> error("no tiles") } }.single())
    }

    @Test
    fun aRoutedDetourFarLongerThanTheWalkIsNotBelieved() {
        assertTrue(TransitWalks.plausible(home, stopA, straight(home, stopA, 900, 700)))
        assertFalse(TransitWalks.plausible(home, stopA, straight(home, stopA, 3000, 2300)))
        assertFalse(TransitWalks.plausible(home, stopA, WalkPath(listOf(home), 400, 300)))
        val o = journey()
        val out = runBlocking { TransitWalks.refine(listOf(o)) { a, b -> straight(a, b, 5000, 4000) } }.single()
        assertSame(o, out)
    }

    @Test
    fun eachDistinctWalkIsRoutedOnceAcrossOptions() = runBlocking {
        val calls = ArrayList<Pair<LngLat, LngLat>>()
        val a = journey()
        // A later departure with the same walks.
        val b = a.copy(legs = a.legs.map { if (it is TransitLegUi.Ride) it.copy(startEpochSec = it.startEpochSec + 600, endEpochSec = it.endEpochSec + 600) else it })
        val out = TransitWalks.refine(listOf(a, b)) { from, to ->
            calls.add(from to to)
            WalkPath(listOf(from, to), (org.orbitmaps.app.geo.haversine(from, to) * 1.1).toInt(), 300)
        }
        assertEquals(3, calls.size)
        assertTrue(out.all { o -> o.legs.filterIsInstance<TransitLegUi.Walk>().none { it.estimated } })
    }

    @Test
    fun atMostAFewWalksAreRoutedPerSearch() = runBlocking {
        var calls = 0
        val many = (0 until 20).map { i ->
            val from = m(i * 50.0, 0.0)
            TransitOption(0, 600, 0, 300, listOf(walk(WalkKind.DIRECT, from, m(i * 50.0 + 300, 0.0), 0, 600, 300)))
        }
        val out = TransitWalks.refine(many) { from, to ->
            calls++
            WalkPath(listOf(from, to), 320, 250)
        }
        assertEquals(TransitWalks.MAX_ROUTED, calls)
        assertEquals(TransitWalks.MAX_ROUTED, out.count { o -> !(o.legs.single() as TransitLegUi.Walk).estimated })
    }
}
