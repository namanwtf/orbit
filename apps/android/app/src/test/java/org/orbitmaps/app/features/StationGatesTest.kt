package org.orbitmaps.app.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.transit.TransitGates
import org.orbitmaps.app.transit.TransitLegUi
import org.orbitmaps.app.transit.TransitOption
import org.orbitmaps.transit.TransitMode
import org.orbitmaps.transit.WalkKind
import kotlin.math.roundToInt
import kotlin.math.roundToLong

class StationGatesTest {
    // A station at the origin; roughly 0.0001 deg = 11 m north-south, 10 m east-west at this latitude.
    private val station = LngLat(77.2000, 28.6300)
    private val rows = listOf(
        RoadFeature("gate", LngLat(77.2012, 28.6300), "Rajiv Chowk Gate 3", "ref=3"), // ~117 m east
        RoadFeature("gate", LngLat(77.1990, 28.6300), "", "ref=1"), // ~98 m west
        RoadFeature("gate", LngLat(77.2000, 28.6310), "", "ref=4;exit"), // ~111 m north, exit only
        RoadFeature("gate", LngLat(77.2000, 28.6290), "Gate 2", ""), // no ref, name says gate
        RoadFeature("gate", LngLat(77.3000, 28.6300), "", "ref=9"), // another station, ~9.8 km away
        RoadFeature("landmark", LngLat(77.2, 28.63), "HDFC Bank", "bank;b"),
    )
    private val gates = StationGates.parse(rows)

    @Test
    fun parsesGateRowsOnly() {
        assertEquals(5, gates.size)
        val three = gates.first { it.ref == "3" }
        assertEquals("Gate 3", three.label)
        assertFalse(three.exitOnly)
        assertTrue(gates.first { it.ref == "4" }.exitOnly)
        assertEquals("Gate 2", gates.first { it.ref.isEmpty() }.label)
        assertEquals("Entrance", StationGate("", "", station, false).label)
    }

    @Test
    fun gatesOfAStationAreThoseWithinRadiusInGateOrder() {
        val near = StationGates.near(gates, station)
        assertEquals(listOf("1", "3", "4", ""), near.map { it.ref })
        assertEquals("Gates 1, 3, 4 (4 exit only)", StationGates.summary(near.filter { it.ref.isNotEmpty() }))
    }

    @Test
    fun stationNameKeepsNeighbouringStationsApart() {
        val twin = gates + StationGate("7", "Janpath Gate 7", LngLat(77.2003, 28.6301), false)
        val named = StationGates.near(twin, station, "Rajiv Chowk")
        assertEquals(listOf("3"), named.map { it.ref })
        // A name no gate carries falls back to every gate in range.
        assertEquals(5, StationGates.near(twin, station, "Somewhere Else").size)
    }

    @Test
    fun entranceNearestToWhereYouComeFrom() {
        val fromWest = LngLat(77.1960, 28.6300)
        assertEquals("1", StationGates.choose(gates, station, fromWest, entering = true)?.ref)
        val fromEast = LngLat(77.2050, 28.6300)
        assertEquals("3", StationGates.choose(gates, station, fromEast, entering = true)?.ref)
        assertEquals("Take Gate 3", StationGates.take(StationGates.choose(gates, station, fromEast, entering = true)!!))
    }

    @Test
    fun exitOnlyGatesAreNotUsedToEnter() {
        val fromNorth = LngLat(77.2000, 28.6400)
        assertEquals("1", StationGates.choose(gates, station, fromNorth, entering = true)?.ref)
        assertEquals("4", StationGates.choose(gates, station, fromNorth, entering = false)?.ref)
        assertEquals("Leave by Gate 4", StationGates.leave(StationGates.choose(gates, station, fromNorth, entering = false)!!))
        // Only an exit-only gate in range: nothing to enter by.
        val onlyExit = listOf(StationGate("4", "", LngLat(77.2000, 28.6310), true))
        assertNull(StationGates.choose(onlyExit, station, fromNorth, entering = true))
    }

    @Test
    fun noGatesNoChoice() {
        assertNull(StationGates.choose(emptyList(), station, station, entering = true))
        assertNull(StationGates.summary(emptyList()))
    }

    // ---- in a journey ----

    private fun ride(from: LngLat, to: LngLat, fromName: String, toName: String, mode: TransitMode = TransitMode.SUBWAY) = TransitLegUi.Ride(
        startEpochSec = 1000, endEpochSec = 2000, line = listOf(from, to), lineName = "Blue", mode = mode, color = 0x2563EB, textColor = 0xFFFFFF,
        headsign = "", fromName = fromName, toName = toName, platform = "", stopsBetween = 3, agency = "",
    )

    private fun walk(kind: WalkKind, from: LngLat, to: LngLat, name: String = "") = TransitLegUi.Walk(
        startEpochSec = 0, endEpochSec = 600, line = listOf(from, to), meters = 500, toName = name, kind = kind,
    )

    private fun option(vararg legs: TransitLegUi) = TransitOption(0, 5000, 0, 800, legs.toList())

    @Test
    fun accessWalkEndsAtTheGateNearestTheStart() {
        val home = LngLat(77.2050, 28.6300) // east of the station
        val far = LngLat(77.4000, 28.6300)
        val o = option(walk(WalkKind.ACCESS, home, station, "Rajiv Chowk"), ride(station, far, "Metro", "Elsewhere"))
        val out = TransitGates.apply(o, gates)
        val w = out.legs[0] as TransitLegUi.Walk
        assertEquals("Use Rajiv Chowk Gate 3", w.toGate)
        assertEquals("Rajiv Chowk Gate 3", w.toEntrance)
        assertNull(w.fromGate)
        assertEquals(LngLat(77.2012, 28.6300), w.line.last())
        assertEquals(home, w.line.first())
    }

    @Test
    fun aWalkMovedToAGateChangesItsDistanceAndTime() {
        val home = LngLat(77.2050, 28.6300)
        val gate3 = LngLat(77.2012, 28.6300)
        val far = LngLat(77.4000, 28.6300)
        val o = option(walk(WalkKind.ACCESS, home, station, "Rajiv Chowk"), ride(station, far, "Metro", "Elsewhere"))
        val out = TransitGates.apply(o, gates)
        val w = out.legs[0] as TransitLegUi.Walk
        // The gate is nearer home than the platform: a shorter walk that can leave later, still in time for the train.
        val delta = haversine(home, gate3) - haversine(home, station)
        assertTrue(delta < -100)
        assertEquals((500 + delta * 1.25).roundToInt(), w.meters)
        assertEquals(600L, w.endEpochSec)
        assertEquals(600L - (600 + (delta * 1.25 / 1.3).roundToLong()), w.startEpochSec)
        assertEquals(w.startEpochSec, out.startEpochSec)
        assertEquals(w.meters, out.walkMeters)

        // Leaving by a gate: the walk after the train arrives later or sooner, the journey's arrival with it.
        val dest = LngLat(77.1960, 28.6300)
        val gate1 = LngLat(77.1990, 28.6300)
        val e = TransitGates.apply(option(ride(far, station, "Elsewhere", "Metro"), walk(WalkKind.EGRESS, station, dest)), gates)
        val ew = e.legs[1] as TransitLegUi.Walk
        val d2 = haversine(gate1, dest) - haversine(station, dest)
        assertEquals(0L, ew.startEpochSec)
        assertEquals(600L + (d2 * 1.25 / 1.3).roundToLong(), ew.endEpochSec)
        assertEquals(ew.endEpochSec, e.endEpochSec)
    }

    @Test
    fun egressWalkLeavesByTheGateNearestTheDestination() {
        val start = LngLat(77.4000, 28.6300)
        val dest = LngLat(77.1960, 28.6300) // west of the station
        val o = option(ride(start, station, "Elsewhere", "Metro"), walk(WalkKind.EGRESS, station, dest))
        val w = TransitGates.apply(o, gates).legs[1] as TransitLegUi.Walk
        assertEquals("Leave by Gate 1", w.fromGate)
        assertEquals(LngLat(77.1990, 28.6300), w.line.first())
        assertEquals(dest, w.line.last())
    }

    @Test
    fun busesAndOldPacksAreLeftAlone() {
        val home = LngLat(77.2050, 28.6300)
        val far = LngLat(77.4000, 28.6300)
        val bus = option(walk(WalkKind.ACCESS, home, station), ride(station, far, "Stop", "Stop 2", TransitMode.BUS))
        assertEquals(bus, TransitGates.apply(bus, gates))
        val metro = option(walk(WalkKind.ACCESS, home, station), ride(station, far, "A", "B"))
        assertEquals(metro, TransitGates.apply(metro, emptyList()))
    }

    @Test
    fun aShortInterchangeWalkKeepsItsLine() {
        val a = LngLat(77.2000, 28.6300)
        val b = LngLat(77.2005, 28.6300) // 50 m: inside the station complex
        val o = option(ride(LngLat(77.1, 28.6), a, "X", "Rajiv Chowk"), walk(WalkKind.TRANSFER, a, b), ride(b, LngLat(77.4, 28.6), "Rajiv Chowk", "Y"))
        assertEquals(o, TransitGates.apply(o, gates))
    }
}
