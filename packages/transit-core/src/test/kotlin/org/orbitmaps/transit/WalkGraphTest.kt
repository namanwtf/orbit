package org.orbitmaps.transit

import org.orbitmaps.transit.Fixture.at
import org.orbitmaps.transit.Fixture.coord
import org.orbitmaps.transit.Fixture.offset
import org.orbitmaps.transit.Fixture.stop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Walking over a pedestrian graph (the region pack's foot network) instead of
 * straight-line estimates, proved against the fixture timetable with small
 * synthetic graphs: first/last-mile and transfers beat the padded straight-line
 * estimate, and step-free queries avoid stepped edges.
 */
class WalkGraphTest {
    private val pack = Fixture.pack

    private fun transferLeg(its: List<Itinerary>): WalkLeg =
        its.first { it.rides.size == 2 }.legs.filterIsInstance<WalkLeg>().single { it.kind == WalkKind.TRANSFER }

    // --- first-mile: a direct footpath catches a departure the detour-padded estimate says is missed ---

    @Test
    fun `first-mile over the graph beats the straight-line estimate`() {
        // 230 m west of Alpha by the road; the estimate pads it 25 % and "misses" the 08:10 metro.
        val origin = offset(coord("A"), 0.0, -230.0)
        val destination = offset(coord("F"), -55.0, 0.0)
        val depart = at(2026, 3, 2, 8, 6, 40)

        val a = coord("A")
        val graph = OsmWalkGraph.Builder().run {
            val n0 = node(origin.lat, origin.lon)
            val n1 = node(a.lat, a.lon)
            straightEdge(n0, n1) // a direct, step-free path: its real length, no detour padding
            build()
        }

        val onGraph = TransitRouter(pack, graph).plan(origin, destination, depart).first()
        val straight = TransitRouter(pack).plan(origin, destination, depart).first()

        assertEquals("M1", onGraph.rides.first().lineName)
        assertEquals(at(2026, 3, 2, 8, 10), onGraph.rides.first().startEpochSec, "the graph walk catches the 08:10 metro")
        assertTrue(
            straight.rides.first().startEpochSec >= at(2026, 3, 2, 8, 20),
            "the straight-line estimate over-walks and only makes the 08:20: ${straight.rides.first().startEpochSec}",
        )

        val onGraphWalk = onGraph.legs.first() as WalkLeg
        val straightWalk = straight.legs.first() as WalkLeg
        assertEquals(WalkKind.ACCESS, onGraphWalk.kind)
        assertEquals(WalkKind.ACCESS, straightWalk.kind)
        assertTrue(onGraphWalk.distanceMeters in 210..250, "real graph length: ${onGraphWalk.distanceMeters}")
        assertTrue(onGraphWalk.distanceMeters < straightWalk.distanceMeters, "graph ${onGraphWalk.distanceMeters} < estimate ${straightWalk.distanceMeters}")
        assertTrue(onGraphWalk.durationSec < straightWalk.durationSec, "graph walk is quicker than the padded estimate")
        assertNull(onGraphWalk.stepFree, "not a step-free query, so step-free status is unknown")
    }

    // --- transfer: the graph replaces the straight-line transfer distance, and step-free avoids steps ---

    private fun centralChangeGraph(): OsmWalkGraph {
        val c1 = coord("C1")
        val c2 = coord("C2")
        val mid = offset(c1, 0.0, 20.0)
        return OsmWalkGraph.Builder().run {
            val nC1 = node(c1.lat, c1.lon)
            val nC2 = node(c2.lat, c2.lon)
            val nMid = node(mid.lat, mid.lon)
            straightEdge(nC1, nC2, stepFree = false) // the short way between platforms has steps
            edge(nC1, nMid, 60.0, stepFree = true) // a longer step-free way around
            edge(nMid, nC2, 60.0, stepFree = true)
            build()
        }
    }

    @Test
    fun `a transfer is walked over the graph, step-free when asked`() {
        val router = TransitRouter(pack, centralChangeGraph())

        val plain = transferLeg(router.plan(coord("A"), coord("E"), at(2026, 3, 2, 8, 1)))
        assertEquals(stop("C1"), plain.from.stop)
        assertEquals(stop("C2"), plain.to.stop)
        assertTrue(plain.distanceMeters in 50..65, "the short (stepped) graph path: ${plain.distanceMeters}")
        assertNull(plain.stepFree)

        val stepFree = transferLeg(router.plan(coord("A"), coord("E"), at(2026, 3, 2, 8, 1), RouterOptions(stepFree = true)))
        assertEquals(stop("C1"), stepFree.from.stop)
        assertEquals(stop("C2"), stepFree.to.stop)
        assertTrue(stepFree.distanceMeters in 110..130, "the longer step-free graph path: ${stepFree.distanceMeters}")
        assertEquals(true, stepFree.stepFree)
        assertEquals("1", stepFree.from.platform)
        assertEquals("2", stepFree.to.platform)

        // The straight-line estimate pads the ~56 m platform change to ~70 m; the graph's real path is shorter.
        val estimate = transferLeg(TransitRouter(pack).plan(coord("A"), coord("E"), at(2026, 3, 2, 8, 1)))
        assertTrue(plain.distanceMeters < estimate.distanceMeters, "graph ${plain.distanceMeters} < estimate ${estimate.distanceMeters}")
    }

    // --- the graph itself: Dijkstra, step-free filtering, snapping and the distance cap ---

    @Test
    fun `the graph routes, filters steps, snaps and caps`() {
        val both = centralChangeGraph()
        val c1 = stop("C1")
        val c2 = stop("C2")
        val far = stop("F")
        val cap = 1000.0

        assertTrue(both.transferMeters(pack, c1, c2, cap, stepFree = false) in 50.0..65.0, "shortest path uses the steps")
        assertTrue(both.transferMeters(pack, c1, c2, cap, stepFree = true) in 110.0..130.0, "step-free path goes around")

        // A graph with only the stepped edge: reachable on foot, but not step-free.
        val steppedOnly = OsmWalkGraph.Builder().run {
            val a = node(coord("C1").lat, coord("C1").lon)
            val b = node(coord("C2").lat, coord("C2").lon)
            straightEdge(a, b, stepFree = false)
            build()
        }
        assertTrue(steppedOnly.transferMeters(pack, c1, c2, cap, stepFree = false).isFinite())
        assertFalse(steppedOnly.transferMeters(pack, c1, c2, cap, stepFree = true).isFinite(), "no step-free route")

        // A stop with no node near it does not snap, so it is unreachable.
        assertFalse(both.transferMeters(pack, c1, far, cap, stepFree = false).isFinite())
        // A cap shorter than the only path rejects it.
        assertFalse(both.transferMeters(pack, c1, c2, 40.0, stepFree = false).isFinite())
    }

    @Test
    fun `access over the graph reports distances per stop and drops the unreachable`() {
        val graph = centralChangeGraph()
        val onC1 = coord("C1")
        val stops = intArrayOf(stop("C1"), stop("F"))
        val m = graph.accessMeters(pack, onC1.lat, onC1.lon, stops, 1000.0, stepFree = false)
        assertTrue(m[0] < 5.0, "standing on C1: ~0 m") // snaps onto C1's node
        assertFalse(m[1].isFinite(), "F is not covered by this graph")
    }

    // --- the result model now carries a stop's station attributes (platform/station/step-free) ---

    @Test
    fun `ride legs carry station attributes`() {
        val journey = TransitRouter(pack).plan(coord("A"), coord("E"), at(2026, 3, 2, 8, 1)).first { it.rides.size == 2 }
        val central = journey.rides.first().to // the metro alights at Central, platform 1
        assertEquals("1", central.platform)
        assertEquals("Central", central.stationName)
        assertEquals("gtfs-mini:CEN", central.stationId)
        assertEquals(1, central.wheelchair, "Central is step-free")
    }
}
