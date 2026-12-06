package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.location.Constellation
import org.orbitmaps.app.location.GnssSnapshot
import org.orbitmaps.app.location.Satellite
import kotlin.math.hypot

/** The pure logic of the satellite positioning panel: systems, table, sky plot, foot and auto-close. */
class SatellitePanelTest {
    private fun sat(c: Constellation, id: Int, cn0: Float, used: Boolean, az: Float = 90f, el: Float = 45f, mhz: Float? = 1575.42f) =
        Satellite(c, id, cn0, el, az, used, mhz)

    @Test
    fun systemsAreNamedNavicFirstAndOnlyWhenPresent() {
        val s = GnssSnapshot(
            listOf(
                sat(Constellation.GLONASS, 1, 30f, true), sat(Constellation.GPS, 2, 30f, true),
                sat(Constellation.NAVIC, 3, 30f, false), sat(Constellation.OTHER, 4, 30f, false),
            ),
        )
        assertEquals(listOf(Constellation.NAVIC, Constellation.GPS, Constellation.GLONASS), Satellites.present(s))
        assertEquals("NavIC · GPS · GLONASS", Satellites.systemsLine(Satellites.present(s).map { it.label }))
        assertEquals(emptyList<Constellation>(), Satellites.present(GnssSnapshot(emptyList())))
    }

    @Test
    fun theTableFillsItsWidthWithEvenGapsAndTheSignalColumnTakesTheRest() {
        // System, ID, Az, Elev, MHz, Fix, Signal at their widest cells (px).
        val natural = intArrayOf(60, 20, 30, 30, 45, 25, 47)
        val all = BooleanArray(7) { true }
        // 257 px of cells in 400 px: 143 spare, gaps of min(10, 143 / 12) = 11 → 10 each, the rest to Signal.
        val (xs, widths) = Satellites.columns(natural, all, 400, 10)
        assertEquals(listOf(0, 70, 100, 140, 180, 235, 270), xs.toList())
        assertEquals(listOf(60, 20, 30, 30, 45, 25, 130), widths.toList())
        // The bars end exactly at the table's right edge.
        assertEquals(400, xs[6] + widths[6])
        // A little spare: half to even gaps, half to the bars.
        val (xs2, widths2) = Satellites.columns(natural, all, 305, 10)
        assertEquals(4, xs2[1] - widths2[0])
        assertEquals(305, xs2[6] + widths2[6])
        assertEquals(47 + 48 - 6 * 4, widths2[6])
    }

    @Test
    fun aHiddenColumnTakesNoRoomAndNoSpareMeansSideBySide() {
        val natural = intArrayOf(60, 20, 30, 30, 45, 25, 47)
        val noMhz = BooleanArray(7) { it != 4 }
        val (xs, widths) = Satellites.columns(natural, noMhz, 212, 10)
        // 212 px exactly fits the six columns: no gaps, natural widths.
        assertEquals(0, widths[4])
        assertEquals(listOf(0, 60, 80, 110, 0, 140, 165), xs.toList())
        assertEquals(47, widths[6])
        // Narrower than the cells: still natural widths (the table clips), never negative gaps.
        val (xs2, widths2) = Satellites.columns(natural, noMhz, 150, 10)
        assertEquals(165, xs2[6])
        assertEquals(47, widths2[6])
    }

    @Test
    fun tableListsUsedFirstThenNavicThenBySignal() {
        val sats = listOf(
            sat(Constellation.GPS, 1, 45f, false),
            sat(Constellation.GPS, 2, 30f, true),
            sat(Constellation.NAVIC, 3, 25f, true),
            sat(Constellation.GALILEO, 4, 40f, true),
            sat(Constellation.NAVIC, 5, 20f, false),
        )
        val rows = Satellites.tableRows(sats, 6)
        assertEquals(listOf(3, 4, 2, 5, 1), rows.map { it.svid })
        assertEquals(listOf(3, 4, 2), Satellites.tableRows(sats, 3).map { it.svid })
        assertEquals(0, Satellites.tableRows(sats, -1).size)
    }

    @Test
    fun shortScreensShowThreeRows() {
        assertEquals(6, Satellites.rowLimit(914))
        assertEquals(6, Satellites.rowLimit(720))
        assertEquals(3, Satellites.rowLimit(640))
    }

    @Test
    fun cellsSayTheRealValuesAndADashForWhatIsNotReported() {
        val s = sat(Constellation.NAVIC, 5, 42f, true, az = 81.6f, el = 56.2f, mhz = 1176.45f)
        assertEquals(listOf("5", "82°", "56°", "1176.5", "Yes"), Satellites.cells(s))
        assertEquals(listOf("9", "223°", "53°", "—", "—"), Satellites.cells(sat(Constellation.GPS, 9, 20f, false, az = 223f, el = 53f, mhz = null)))
        assertEquals("NavIC 5, azimuth 82°, elevation 56°, 1176.5 MHz, in the fix, signal 42 dB-Hz", Satellites.rowDescription(s))
        assertEquals(
            "GPS 9, azimuth 223°, elevation 53°, not in the fix, signal 20 dB-Hz",
            Satellites.rowDescription(sat(Constellation.GPS, 9, 20f, false, az = 223f, el = 53f, mhz = null)),
        )
    }

    @Test
    fun signalBarRunsFromAStubToFull() {
        assertEquals(0.05f, Satellites.signalFraction(5f), 0.0001f)
        assertEquals(0.5f, Satellites.signalFraction(29f), 0.0001f)
        assertEquals(1f, Satellites.signalFraction(55f), 0.0001f)
    }

    @Test
    fun skyPlotPutsTheZenithInTheMiddleNorthUpEastRight() {
        val top = Satellites.skyPoint(0f, 90f)
        assertEquals(0f, hypot(top.x, top.y), 0.0001f)
        val north = Satellites.skyPoint(0f, 0f)
        assertEquals(0f, north.x, 0.0001f)
        assertEquals(-1f, north.y, 0.0001f)
        val east = Satellites.skyPoint(90f, 0f)
        assertEquals(1f, east.x, 0.0001f)
        assertEquals(0f, east.y, 0.0001f)
        // 30° up sits two thirds of the way out, on the 60° ring's outside.
        assertEquals(2f / 3f, hypot(Satellites.skyPoint(200f, 30f).x, Satellites.skyPoint(200f, 30f).y), 0.0001f)
        // Below the horizon is held on the ring.
        assertEquals(1f, hypot(Satellites.skyPoint(45f, -5f).x, Satellites.skyPoint(45f, -5f).y), 0.0001f)
    }

    @Test
    fun footCountsTheFixPerSystem() {
        val s = GnssSnapshot(
            List(6) { sat(Constellation.NAVIC, it, 40f, true) } + List(8) { sat(Constellation.GPS, 20 + it, 35f, true) } +
                List(3) { sat(Constellation.GPS, 40 + it, 20f, false) },
        )
        assertEquals(6, Satellites.usedOf(s, Constellation.NAVIC))
        assertEquals(8, Satellites.usedOf(s, Constellation.GPS))
        assertEquals("Using 14 of 17 satellites · 6 NavIC", Satellites.usingSummary(s.used, s.inView, Satellites.usedOf(s, Constellation.NAVIC)))
        assertEquals("In the fix: NavIC 6, GPS 8", Satellites.legendDescription(s))
    }

    @Test
    fun closeCountsDownAndRestarts() {
        assertEquals("Close (10s)", CloseCountdown.label(CloseCountdown.SECONDS))
        assertEquals("Close (6s)", CloseCountdown.label(6))
        assertEquals("Close", CloseCountdown.label(0))
        assertEquals("Close", CloseCountdown.label(null))
        var n = CloseCountdown.SECONDS
        var ticks = 0
        while (n > 0) {
            n = CloseCountdown.next(n)
            ticks++
        }
        assertEquals(10, ticks)
        assertEquals(0, CloseCountdown.next(0))
        assertTrue(CloseCountdown.SECONDS > 0)
    }
}
