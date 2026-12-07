package org.orbitmaps.app.nav

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.trip.BreakTimer
import org.orbitmaps.app.trip.FuelType
import org.orbitmaps.app.trip.TripDiary
import org.orbitmaps.app.trip.TripLogger
import org.orbitmaps.app.trip.Vehicle
import java.io.File
import java.nio.file.Files

class TripLifecycleTest {
    private lateinit var dir: File
    private var n = 0

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("lifecycle").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    /**
     * The view model's wiring around the engine, cut down: stopping the engine reports Idle inside
     * the stop call (as Ferrostar's state flow does on the main thread), and an Idle that
     * [EngineIdle.endsTrip] lets through ends the trip: the diary entry and the break timer.
     */
    private inner class Trip {
        // Not 0: the diary takes a start time of 0 for "no trip".
        var nowMs = 1_000L
        val diary = TripDiary(CoroutineScope(Dispatchers.Unconfined), File(dir, "trips/trips.jsonl"), Dispatchers.Unconfined) { "id${n++}" }
        val logger = TripLogger(diary, { true }, { false }, { false }, { Vehicle(FuelType.PETROL, 8.0, 100.0) }, { "₹" }, { nowMs })
        val breaks = BreakTimer()
        val replanning = Replanning()
        var active = false
        var startedAt = 0L
        var drivenM = 0.0

        fun start() {
            if (!active) {
                logger.begin("Current location", "Office")
                breaks.start(nowMs)
            }
            active = true
            startedAt = nowMs
        }

        /** The engine's stop: Ferrostar's Idle reaches the state handler before the stop returns. */
        fun engineStop() {
            if (!active) return
            if (EngineIdle.endsTrip(arrived = false, replanning = replanning.active, msSinceStart = nowMs - startedAt)) {
                logger.end(TravelMode.DRIVE, simulating = false, drivenM = drivenM, durationS = (nowMs - startedAt) / 1000.0)
                breaks.stop()
                active = false
            }
        }

        /** A stop added or skipped, "Go there instead": the engine stopped and started again for the same trip. */
        fun replan() = replanning.during {
            engineStop()
            start()
        }
    }

    @Test
    fun aReplanMidTripNeitherEndsTheTripNorWritesTheDiaryNorStopsTheBreakTimer() {
        val t = Trip()
        t.start()
        t.nowMs = 20 * 60_000L
        t.drivenM = 15_000.0
        t.replan()
        assertTrue(t.active)
        assertTrue(t.diary.trips.value.isEmpty())
        // Still counting from the start of the drive, not from the replan.
        assertEquals(1_000L + 2 * 3_600_000L, t.breaks.dueAt(2 * 3_600_000L))
        // The rest of the drive, then the notification's End: one entry, for the whole trip.
        t.nowMs = 50 * 60_000L
        t.drivenM = 40_000.0
        t.engineStop()
        assertFalse(t.active)
        assertEquals(40_000.0, t.diary.trips.value.single().distanceM, 0.0)
        assertNull(t.breaks.dueAt(2 * 3_600_000L))
    }

    @Test
    fun withoutTheReplanMarkTheSameStopEndsTheTrip() {
        // How the restart went before: the Idle comes more than 2 s into the session.
        val t = Trip()
        t.start()
        t.nowMs = 20 * 60_000L
        t.drivenM = 15_000.0
        t.engineStop()
        assertFalse(t.active)
        assertEquals(15_000.0, t.diary.trips.value.single().distanceM, 0.0)
    }

    @Test
    fun theNotificationsEndEndsTheTrip() {
        assertTrue(EngineIdle.endsTrip(arrived = false, replanning = false, msSinceStart = 60_000L))
    }

    @Test
    fun theIdleOfASessionStartingIsIgnored() {
        assertFalse(EngineIdle.endsTrip(arrived = false, replanning = false, msSinceStart = 0L))
        assertFalse(EngineIdle.endsTrip(arrived = false, replanning = false, msSinceStart = EngineIdle.START_GRACE_MS))
    }

    @Test
    fun afterTheArrivalIdleChangesNothing() {
        assertFalse(EngineIdle.endsTrip(arrived = true, replanning = false, msSinceStart = 60_000L))
    }

    @Test
    fun replanningIsActiveOnlyInsideItsBlockEvenWhenItFails() {
        val r = Replanning()
        assertFalse(r.active)
        val inside = r.during {
            r.during { assertTrue(r.active) }
            r.active
        }
        assertTrue(inside)
        assertFalse(r.active)
        try {
            r.during { error("no route") }
        } catch (_: IllegalStateException) {
        }
        assertFalse(r.active)
    }
}
