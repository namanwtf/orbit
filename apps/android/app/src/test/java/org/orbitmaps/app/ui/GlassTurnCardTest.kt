package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.location.Constellation
import org.orbitmaps.app.location.GnssSnapshot
import org.orbitmaps.app.location.Satellite

/** The pure parts of the glass turn card: the distance split and the satellite chip. */
class GlassTurnCardTest {
    private val metric = Units(UnitSystem.METRIC, "IN")
    private val us = Units(UnitSystem.IMPERIAL, "US")

    private fun snap(used: Int, unused: Int) = GnssSnapshot(
        List(used) { Satellite(Constellation.NAVIC, it + 1, 40f, 50f, 90f, true, 1176.45f) } +
            List(unused) { Satellite(Constellation.GPS, it + 30, 25f, 20f, 200f, false, null) },
    )

    @Test
    fun distanceSplitsIntoTheHugeNumberAndTheSmallUnit() {
        val d = metric.distance(800.0)
        assertEquals("800", d.value)
        assertEquals("m", d.unit)
        assertEquals("1.2" to "km", metric.distance(1_230.0).let { it.value to it.unit })
        // The spoken row ("In 800 m, …") keeps both parts with a space.
        assertEquals("800 m", d.toString())
        assertEquals("mi", us.distance(5_000.0).unit)
    }

    @Test
    fun theTurnCardsDescriptionKeepsTheLandmarkOrWalkNote() {
        // The merged row's description replaces its text, so the sub-line must be in it.
        assertEquals("In 300 m, Turn left Main Street. After the HDFC Bank", TurnCardText.description("300 m", "Turn left", "Main Street", "After the HDFC Bank"))
        assertEquals("In 80 m, Turn right. Steps in 40 m", TurnCardText.description("80 m", "Turn right", "", "Steps in 40 m"))
        assertEquals("In 1.2 km, Continue A10", TurnCardText.description("1.2 km", "Continue", "A10", null))
        assertEquals("In 1.2 km, Continue", TurnCardText.description("1.2 km", "Continue", " ", " "))
    }

    @Test
    fun cardSizesFollowThePrototype() {
        // The distance is about twice the instruction's height, the arrow 72–80 dp.
        val ratio = GlassTurnLayout.DISTANCE_SP / GlassTurnLayout.INSTRUCTION_SP
        assertTrue("distance/instruction $ratio", ratio in 2.2f..2.6f)
        assertTrue(GlassTurnLayout.DISTANCE_SP in 52f..56f)
        assertTrue(GlassTurnLayout.INSTRUCTION_SP in 22f..24f)
        assertTrue(GlassTurnLayout.ARROW_DP in 72..80)
        // The unit stays small beside the number.
        assertTrue(GlassTurnLayout.UNIT_SP < GlassTurnLayout.DISTANCE_SP / 2)
        // Large text: the huge number grows less than the words do.
        assertTrue(GlassTurnLayout.DISTANCE_CAP < FontScaleCap.HUD_WORDS)
    }

    @Test
    fun chipCountsTheSatellitesInTheFixAndADashWithoutData() {
        assertEquals("32", SatChipText.count(snap(32, 6), simulating = false))
        assertEquals("0", SatChipText.count(snap(0, 4), simulating = false))
        assertEquals("–", SatChipText.count(null, simulating = false))
        // A simulated drive has no GPS: never a count, even if a stale status is around.
        assertEquals("–", SatChipText.count(snap(12, 0), simulating = true))
    }

    @Test
    fun chipKeepsTheFormerGpsPillDescriptions() {
        assertEquals(
            "GPS fix, accuracy plus or minus 5 metres, 32 satellites in use. Show satellite positioning",
            SatChipText.description(false, 5.4, snap(32, 6), open = false),
        )
        assertEquals("GPS fix, accuracy plus or minus 1 metres. Show satellite positioning", SatChipText.description(false, 0.3, null, open = false))
        assertEquals("Simulated drive, GPS is off. Show satellite positioning", SatChipText.description(true, 4.0, snap(3, 0), open = false))
        assertEquals("No GPS fix yet. Show satellite positioning", SatChipText.description(false, null, snap(0, 3), open = false))
        assertEquals("Finding GPS. Show satellite positioning", SatChipText.description(false, null, null, open = false))
        // Open: a tap closes the panel, and the chip says so.
        assertEquals("Finding GPS. Hide satellite positioning", SatChipText.description(false, null, null, open = true))
    }
}
