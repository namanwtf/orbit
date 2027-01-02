package org.orbitmaps.app.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.geo.LngLat

class CruiseAheadTest {
    private val here = LngLat(10.0, 50.0)

    /** [m] metres from [here] along [bearing] (degrees), [side] metres to the right of it. */
    private fun at(m: Double, side: Double = 0.0, bearing: Double = 0.0): LngLat {
        val r = Math.toRadians(bearing)
        val east = m * Math.sin(r) + side * Math.cos(r)
        val north = m * Math.cos(r) - side * Math.sin(r)
        return LngLat(here.lon + east / (111_195.0 * Math.cos(Math.toRadians(here.lat))), here.lat + north / 111_195.0)
    }

    private fun exit(p: LngLat, label: String = "", ref: String = "") = RoadFeature("exit", p, label, ref)

    private fun next(list: List<RoadFeature>, heading: Double, range: Double = CruiseAhead.RANGE_M) =
        CruiseAhead.next(CruiseAhead.relevant(list), here, heading, range)

    @Test
    fun onlyExitRowsAreRelevant() {
        val rows = listOf(
            RoadFeature("camera", at(100.0), "", ""),
            RoadFeature("fuel", at(100.0), "Shell", ""),
            exit(at(100.0), "Junction 4", "4"),
        )
        assertEquals(listOf("exit"), CruiseAhead.relevant(rows).map { it.kind })
    }

    @Test
    fun theNextExitAheadIsFoundWithItsDistance() {
        val got = next(listOf(exit(at(800.0), "Mill Road", "12")), 0.0)
        assertTrue(got != null)
        assertEquals(800.0, got!!.distanceM, 4.0)
        assertEquals("Exit 12 · Mill Road", got.label)
        assertEquals("12", got.ref)
    }

    @Test
    fun behindAndBeyondRangeAreLeftOut() {
        assertNull(next(listOf(exit(at(-300.0), "Back", "1")), 0.0))
        assertNull(next(listOf(exit(at(4_000.0), "Far", "2")), 0.0))
    }

    @Test
    fun theNearestOfSeveralAheadIsChosen() {
        val got = next(listOf(exit(at(1_500.0), "Far", "9"), exit(at(400.0), "Near", "3"), exit(at(900.0), "Mid", "6")), 0.0)
        assertEquals("3", got!!.ref)
        assertEquals(400.0, got.distanceM, 4.0)
    }

    @Test
    fun theHeadingTurnsTheCorridor() {
        val east = listOf(exit(at(600.0, bearing = 90.0), "E", "1"))
        assertTrue(next(east, 90.0) != null)
        assertNull(next(east, 0.0))
    }

    @Test
    fun theParallelCarriagewaysExitIsLeftOutByTheTightCorridor() {
        // 70 m to the side of an exit 500 m ahead: wider than the tight corridor there (20 + 0.04*500 = 40 m).
        assertNull(next(listOf(exit(at(500.0, side = 70.0), "Other", "5")), 0.0))
        assertTrue(next(listOf(exit(at(500.0, side = 30.0), "Mine", "5")), 0.0) != null)
    }

    @Test
    fun theRangeCanBeTightenedForBatterySaver() {
        val rows = listOf(exit(at(2_500.0), "Distant", "7"))
        assertTrue(next(rows, 0.0, CruiseAhead.RANGE_M) != null)
        assertNull(next(rows, 0.0, CruiseTuning.SAVER.exitRangeM))
    }

    private fun label(labelText: String, ref: String): String =
        next(listOf(exit(at(300.0), labelText, ref)), 0.0)!!.label

    @Test
    fun labelPrefersNameFallsBackToRefThenAWord() {
        assertEquals("Exit 3 · Mill Road", label("Mill Road", "3"))
        assertEquals("Mill Road", label("Mill Road", ""))
        assertEquals("Exit 3", label("", "3"))
        assertEquals("Junction ahead", label("", ""))
        // A name that already carries the ref is not doubled up.
        assertEquals("Exit 3", label("Exit 3", "3"))
    }

    @Test
    fun noHeadingOrNoRowsMeansNothingAhead() {
        assertNull(next(listOf(exit(at(300.0), "X", "1")), Double.NaN))
        assertNull(CruiseAhead.next(emptyList(), here, 0.0))
    }
}
