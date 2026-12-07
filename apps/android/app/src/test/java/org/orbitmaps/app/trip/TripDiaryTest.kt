package org.orbitmaps.app.trip

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.TravelMode
import java.io.File
import java.nio.file.Files

class TripDiaryTest {
    private lateinit var dir: File
    private lateinit var file: File
    private var n = 0

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("trips").toFile()
        file = File(dir, "trips/trips.jsonl")
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun diary() = TripDiary(CoroutineScope(Dispatchers.Unconfined), file, Dispatchers.Unconfined) { "id${n++}" }

    private fun rec(id: String, start: Long) = TripRecord(id, start, start + 1000, "A", "B", 5000.0, 600.0, "DRIVE")

    @Test
    fun tripsAreAppendedAndReadBackNewestFirst() {
        val d = diary()
        d.add(rec("a", 1L))
        d.add(rec("b", 2L))
        assertEquals(listOf("b", "a"), d.trips.value.map { it.id })
        assertEquals(2, file.readLines().size)
        assertEquals(listOf("b", "a"), diary().trips.value.map { it.id })
    }

    @Test
    fun deleteOneAndDeleteAll() {
        val d = diary()
        d.add(rec("a", 1L))
        d.add(rec("b", 2L))
        d.delete("a")
        assertEquals(listOf("b"), d.trips.value.map { it.id })
        assertEquals(listOf("b"), diary().trips.value.map { it.id })
        d.clear()
        assertTrue(d.trips.value.isEmpty())
        assertFalse(file.exists())
    }

    @Test
    fun aDamagedFileKeepsTheGoodLines() {
        file.parentFile!!.mkdirs()
        file.writeText(TripLog.encode(rec("a", 1L)) + "\ngarbage\n" + TripLog.encode(rec("b", 2L)) + "\n")
        assertEquals(listOf("b", "a"), diary().trips.value.map { it.id })
    }

    @Test
    fun theDiaryIsCappedAtItsMaximum() {
        file.parentFile!!.mkdirs()
        file.writeText((0 until TripLog.MAX_TRIPS).joinToString("") { TripLog.encode(rec("t$it", it.toLong())) + "\n" })
        val d = diary()
        d.add(rec("new", 99_999L))
        assertEquals(TripLog.MAX_TRIPS, d.trips.value.size)
        assertEquals("new", d.trips.value.first().id)
        assertFalse(d.trips.value.any { it.id == "t0" })
        assertEquals(TripLog.MAX_TRIPS, file.readLines().size)
    }

    @Test
    fun aTripAddedAfterATornLastLineIsKept() {
        // The app stopped mid-write: the last line has no line end.
        file.parentFile!!.mkdirs()
        file.writeText(TripLog.encode(rec("a", 1L)) + "\n" + TripLog.encode(rec("b", 2L)).take(30))
        val d = diary()
        d.add(rec("c", 3L))
        assertEquals(listOf("c", "a"), d.trips.value.map { it.id })
        // Read back at the next start: the new trip is a line of its own, not glued to the torn one.
        assertEquals(listOf("c", "a"), diary().trips.value.map { it.id })
    }

    @Test
    fun aDeleteThatCannotBeWrittenLeavesTheListAsOnDisk() {
        val d = diary()
        d.add(rec("a", 1L))
        d.add(rec("b", 2L))
        // The temporary file cannot be written (a folder stands in its place).
        val tmp = File(file.parentFile, file.name + ".tmp")
        assertTrue(tmp.mkdirs())
        d.delete("a")
        // Still listed, as it still is in the file (before: gone from the list, back at the next start).
        assertEquals(listOf("b", "a"), d.trips.value.map { it.id })
        assertEquals(listOf("b", "a"), diary().trips.value.map { it.id })
        // Once it can be written, the delete goes through and leaves no temporary file.
        tmp.delete()
        d.delete("a")
        assertEquals(listOf("b"), d.trips.value.map { it.id })
        assertEquals(listOf("b"), diary().trips.value.map { it.id })
        assertFalse(tmp.exists())
    }

    // ---- The logger ------------------------------------------------------------

    private fun logger(
        d: TripDiary,
        enabled: Boolean = true,
        private: Boolean = false,
        keep: Boolean = false,
        vehicle: Vehicle = Vehicle(FuelType.PETROL, 8.0, 100.0),
    ) = TripLogger(d, { enabled }, { private }, { keep }, { vehicle }, { "₹" }, { 5_000L })

    @Test
    fun aFinishedDriveIsWrittenOnceWithItsCost() {
        val d = diary()
        val l = logger(d)
        l.begin("Current location", "Office")
        l.end(TravelMode.DRIVE, simulating = false, drivenM = 25_000.0, durationS = 1800.0)
        l.end(TravelMode.DRIVE, simulating = false, drivenM = 25_000.0, durationS = 1800.0)
        val t = d.trips.value.single()
        assertEquals("Office", t.to)
        assertEquals("Current location", t.from)
        // 25 km at 8 l/100 km = 2 l at 100.
        assertEquals(200.0, t.cost!!, 1e-6)
        assertEquals("₹", t.symbol)
        assertNull(t.line)
    }

    @Test
    fun walksHaveNoFuelCost() {
        val d = diary()
        val l = logger(d)
        l.begin("Map centre", "Cafe")
        l.end(TravelMode.WALK, simulating = false, drivenM = 1_200.0, durationS = 900.0)
        assertNull(d.trips.value.single().cost)
    }

    @Test
    fun simulatedPrivateAndDisabledTripsAreNotRecorded() {
        val d = diary()
        val disabled = logger(d, enabled = false)
        disabled.begin("A", "B")
        disabled.end(TravelMode.DRIVE, false, 5_000.0, 600.0)
        val private = logger(d, private = true)
        private.begin("A", "B")
        private.end(TravelMode.DRIVE, false, 5_000.0, 600.0)
        val simulated = logger(d)
        simulated.begin("A", "B")
        simulated.end(TravelMode.DRIVE, true, 5_000.0, 600.0)
        assertTrue(d.trips.value.isEmpty())
        assertFalse(file.exists())
    }

    @Test
    fun theRouteIsKeptOnlyWhenAskedAndIsSimplified() {
        val on = diary()
        val l = logger(on, keep = true)
        l.begin("A", "B")
        for (i in 0..200) l.onFix(LngLat(0.0, i * 0.001), simulating = false)
        l.end(TravelMode.DRIVE, false, 22_000.0, 1200.0)
        val line = on.trips.value.single().line
        assertNotNull(line)
        assertEquals(2, line!!.size) // a straight line collapses to its ends

        file.delete()
        val off = diary()
        val l2 = logger(off, keep = false)
        l2.begin("A", "B")
        for (i in 0..200) l2.onFix(LngLat(0.0, i * 0.001), simulating = false)
        l2.end(TravelMode.DRIVE, false, 22_000.0, 1200.0)
        assertNull(off.trips.value.single().line)
    }

    @Test
    fun goingThereInsteadChangesTheDestinationOnly() {
        val d = diary()
        val l = logger(d)
        l.begin("A", "First")
        l.changeDestination("Second")
        l.end(TravelMode.DRIVE, false, 3_000.0, 300.0)
        assertEquals("Second", d.trips.value.single().to)
    }

    @Test
    fun privateModeAtAnyMomentOfTheTripKeepsItOut() {
        // Before: only Private mode at the end was checked.
        var private = false
        val d = diary()
        val l = TripLogger(d, { true }, { private }, { true }, { Vehicle() }, { "" }, { 5_000L })
        l.begin("A", "B")
        l.onFix(LngLat(0.0, 0.0), simulating = false)
        private = true
        l.onFix(LngLat(0.0, 0.01), simulating = false)
        private = false
        l.end(TravelMode.DRIVE, false, 3_000.0, 300.0)
        assertTrue(d.trips.value.isEmpty())

        // Turned on and off between two positions: told directly (TripKeeper follows the setting).
        l.begin("A", "C")
        l.markPrivate()
        l.end(TravelMode.DRIVE, false, 3_000.0, 300.0)
        assertTrue(d.trips.value.isEmpty())

        // The next trip, without Private mode, is kept.
        l.begin("A", "D")
        l.end(TravelMode.DRIVE, false, 3_000.0, 300.0)
        assertEquals("D", d.trips.value.single().to)
    }

    @Test
    fun aTripBegunInPrivateModeStaysOutAfterItIsTurnedOff() {
        var private = true
        val d = diary()
        val l = TripLogger(d, { true }, { private }, { false }, { Vehicle() }, { "" }, { 5_000L })
        l.begin("A", "B")
        private = false
        l.end(TravelMode.DRIVE, false, 3_000.0, 300.0)
        assertTrue(d.trips.value.isEmpty())
    }
}
