package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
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
