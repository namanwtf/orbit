package org.orbitmaps.app.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.geo.LngLat

class FreeAheadTest {
    private val here = LngLat(10.0, 50.0)

    /** [m] metres from [here] along [bearing] (degrees), [side] metres to the right of it. */
    private fun at(m: Double, side: Double = 0.0, bearing: Double = 0.0): LngLat {
        val r = Math.toRadians(bearing)
        val east = m * Math.sin(r) + side * Math.cos(r)
        val north = m * Math.cos(r) - side * Math.sin(r)
        return LngLat(here.lon + east / (111_195.0 * Math.cos(Math.toRadians(here.lat))), here.lat + north / 111_195.0)
    }

    private fun f(kind: String, p: LngLat, label: String = "", extra: String = "") = RoadFeature(kind, p, label, extra)

    private fun pick(list: List<RoadFeature>, heading: Double) = FreeAhead.select(FreeAhead.relevant(list), here, heading)

    @Test
    fun cameraAheadIsFoundWithItsDistance() {
        val got = pick(listOf(f("camera", at(600.0))), 0.0)
        assertEquals(1, got.size)
        assertEquals(600.0, got[0].at, 3.0)
        assertTrue(got[0].offset < 3.0)
    }

    @Test
    fun behindAndTooFarAreLeftOut() {
        val got = pick(listOf(f("camera", at(-300.0)), f("camera", at(2_400.0)), f("toll", at(5.0))), 0.0)
        assertTrue(got.isEmpty())
    }

    @Test
    fun headingTurnsTheCorridor() {
        val cams = listOf(f("camera", at(500.0, bearing = 90.0)))
        assertEquals(1, pick(cams, 90.0).size)
        assertTrue(pick(cams, 0.0).isEmpty())
        assertTrue(pick(cams, 270.0).isEmpty())
    }

    @Test
    fun theOtherCarriagewayAndParallelRoadsAreLeftOut() {
        // 40 m to the side of a camera 300 m ahead: wider than the corridor there (22 + 0.05 * 300 = 37 m).
        assertTrue(pick(listOf(f("camera", at(300.0, side = 40.0))), 0.0).isEmpty())
        assertEquals(1, pick(listOf(f("camera", at(300.0, side = 30.0))), 0.0).size)
    }

    @Test
    fun theCorridorWidensWithDistanceButStaysNarrow() {
        assertEquals(1, pick(listOf(f("camera", at(1_800.0, side = 100.0))), 0.0).size)
        assertTrue(pick(listOf(f("camera", at(1_800.0, side = 150.0))), 0.0).isEmpty())
    }

    @Test
    fun stationsBesideTheRoadHaveAWiderCorridorAndLongerRange() {
        val got = pick(listOf(f("fuel", at(3_500.0, side = 150.0), "Shell"), f("camera", at(3_500.0))), 0.0)
        assertEquals(listOf("fuel"), got.map { it.feature.kind })
        assertTrue(pick(listOf(f("fuel", at(1_000.0, side = 400.0))), 0.0).isEmpty())
    }

    @Test
    fun otherKindsAreNotPartOfFreeDrive() {
        val got = pick(listOf(f("signals", at(200.0)), f("exit", at(300.0)), f("parking", at(100.0))), 0.0)
        assertTrue(got.isEmpty())
    }

    @Test
    fun oneGantryMappedTwiceIsOneCamera() {
        val got = pick(listOf(f("camera", at(500.0)), f("camera", at(530.0, side = 3.0))), 0.0)
        assertEquals(1, got.size)
    }

    @Test
    fun twoZonesWithTheSameExtraAreOneButDifferentZonesAreKept() {
        val a = f("avgspeed_start", at(400.0), "A", "zone=1;maxspeed=80")
        val b = f("avgspeed_start", at(420.0, side = 2.0), "A2", "zone=2;maxspeed=80")
        assertEquals(2, pick(listOf(a, b), 0.0).size)
        assertEquals(1, pick(listOf(a, a.copy(position = at(430.0, side = 2.0))), 0.0).size)
    }

    @Test
    fun nearestFirst() {
        val got = pick(listOf(f("toll", at(900.0)), f("camera", at(200.0)), f("avgspeed_start", at(1_500.0), "z", "zone=9")), 0.0)
        assertEquals(listOf("camera", "toll", "avgspeed_start"), got.map { it.feature.kind })
    }

    @Test
    fun noHeadingNothingAhead() {
        assertTrue(FreeAhead.select(FreeAhead.relevant(listOf(f("camera", at(300.0)))), here, Double.NaN).isEmpty())
    }

    @Test
    fun theTwinServiceAreasOfAMotorwayAreOne() {
        val a = f("services", at(1_500.0, side = 40.0), "Helong")
        val b = f("services", at(1_520.0, side = 110.0), "Helong")
        assertEquals(1, pick(listOf(a, b), 0.0).size)
    }

    @Test
    fun linesAreWordsNearestFirst() {
        val units = Units(UnitSystem.METRIC)
        val ahead = pick(
            listOf(
                f("avgspeed_start", at(500.0), "Zone", "zone=7;maxspeed=80"),
                f("toll", at(1_200.0), "Plaza"),
                f("fuel", at(3_000.0, side = 20.0), "Shell"),
                f("services", at(4_000.0, side = 10.0), "Helong"),
            ),
            0.0,
        )
        val lines = FreeAheadText.lines(ahead, units, max = 4)
        assertEquals(
            listOf("Average-speed zone in 500 m · 80 km/h", "Toll in 1.2 km", "Fuel in 3.0 km · Shell", "Helong in 4.0 km"),
            lines.map { it.text },
        )
        assertEquals(2, FreeAheadText.lines(ahead, units, max = 2).size)
        assertNull(FreeAhead.next(emptyList(), "camera"))
    }
}
