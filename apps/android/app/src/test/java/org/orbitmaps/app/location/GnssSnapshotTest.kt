package org.orbitmaps.app.location

import org.junit.Assert.assertEquals
import org.junit.Test

class GnssSnapshotTest {
    private fun sat(c: Constellation, id: Int, cn0: Float, used: Boolean) = Satellite(c, id, cn0, 40f, 90f, used, 1575.42f)

    @Test
    fun constellationTypesCoverEverySystem() {
        // Platform constants (android.location.GnssStatus).
        assertEquals(Constellation.GPS, Constellation.fromType(1))
        assertEquals(Constellation.SBAS, Constellation.fromType(2))
        assertEquals(Constellation.GLONASS, Constellation.fromType(3))
        assertEquals(Constellation.QZSS, Constellation.fromType(4))
        assertEquals(Constellation.BEIDOU, Constellation.fromType(5))
        assertEquals(Constellation.GALILEO, Constellation.fromType(6))
        assertEquals(Constellation.NAVIC, Constellation.fromType(7))
        assertEquals(Constellation.OTHER, Constellation.fromType(0))
    }

    @Test
    fun constellationsOrderedBySatellitesInViewNotByCountry() {
        val delhi = GnssSnapshot(
            listOf(
                sat(Constellation.NAVIC, 1, 30f, true), sat(Constellation.NAVIC, 2, 28f, true), sat(Constellation.NAVIC, 3, 25f, false),
                sat(Constellation.GPS, 4, 40f, true), sat(Constellation.GPS, 5, 38f, true),
                sat(Constellation.GALILEO, 6, 35f, true),
            ),
        )
        assertEquals(listOf(Constellation.NAVIC, Constellation.GPS, Constellation.GALILEO), delhi.constellations.map { it.constellation })
        val amsterdam = GnssSnapshot(
            listOf(
                sat(Constellation.GALILEO, 1, 30f, true), sat(Constellation.GALILEO, 2, 30f, true),
                sat(Constellation.GPS, 3, 30f, true), sat(Constellation.GPS, 4, 30f, false),
                sat(Constellation.NAVIC, 5, 12f, false),
            ),
        )
        // Same count in view: more in use first.
        assertEquals(listOf(Constellation.GALILEO, Constellation.GPS, Constellation.NAVIC), amsterdam.constellations.map { it.constellation })
        assertEquals(3, amsterdam.used)
        assertEquals(5, amsterdam.inView)
    }

    @Test
    fun strongestListsSatellitesInUseFirst() {
        val s = GnssSnapshot(listOf(sat(Constellation.GPS, 1, 45f, false), sat(Constellation.BEIDOU, 2, 30f, true), sat(Constellation.QZSS, 3, 35f, true)))
        assertEquals(listOf(3, 2, 1), s.strongest(5).map { it.svid })
        assertEquals(listOf(3), s.strongest(1).map { it.svid })
    }

    @Test
    fun signalLevelIsZeroWithNoFix() {
        // Satellites in view but none used in the fix: no bars.
        assertEquals(0, GnssSnapshot(listOf(sat(Constellation.GPS, 1, 44f, false), sat(Constellation.GPS, 2, 40f, false))).signalLevel())
        assertEquals(0, GnssSnapshot(emptyList()).signalLevel())
    }

    @Test
    fun signalLevelBucketsByCn0OfUsedSatellites() {
        fun fix(cn0: Float) = GnssSnapshot(List(6) { sat(Constellation.GPS, it, cn0, used = true) })
        // Thresholds: <22 -> 1, [22,30) -> 2, [30,38) -> 3, >=38 -> 4 (enough satellites not to be capped).
        assertEquals(1, fix(18f).signalLevel())
        assertEquals(2, fix(24f).signalLevel())
        assertEquals(3, fix(34f).signalLevel())
        assertEquals(4, fix(42f).signalLevel())
    }

    @Test
    fun signalLevelIsCappedByFewSatellitesHoweverStrong() {
        fun strongFix(n: Int) = GnssSnapshot(List(n) { sat(Constellation.GPS, it, 48f, used = true) })
        // One blazing satellite is still a fragile fix: at most 1 bar; four used -> 3; five+ -> 4.
        assertEquals(1, strongFix(1).signalLevel())
        assertEquals(2, strongFix(3).signalLevel())
        assertEquals(3, strongFix(4).signalLevel())
        assertEquals(4, strongFix(5).signalLevel())
    }
}
