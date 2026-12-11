package org.orbitmaps.app.trip

import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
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
import org.orbitmaps.app.settings.DiaryPrefs
import org.orbitmaps.app.settings.OrbitSettings
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.TripProgress
import uniffi.ferrostar.TripState
import uniffi.ferrostar.TripSummary
import uniffi.ferrostar.UserLocation
import java.io.File
import java.nio.file.Files
import java.time.Instant

class TripKeeperTest {
    private lateinit var dir: File
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private var n = 0
    private var elapsed = 1_000L
    // The parking tests here are about the rules once the user has turned automatic saving on.
    private val settings = MutableStateFlow(OrbitSettings(autoSaveParking = true))
    private var diaryPrefs = DiaryPrefs(enabled = true)
    private val prefs = MemoryPrefs()

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("keeper").toFile()
    }

    @After
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun keeper() = TripKeeper(
        scope = scope,
        diary = TripDiary(scope, File(dir, "trips/trips.jsonl"), Dispatchers.Unconfined) { "id${n++}" },
        parked = ParkedCarStore(prefs),
        settings = settings,
        diaryPrefs = { diaryPrefs },
        vehicle = { Vehicle(FuelType.PETROL, 8.0, 100.0, symbol = "₹") },
        elapsedMs = { elapsed },
        clockMs = { 5_000L },
    )

    private val dest = LngLat(4.9, 52.37)
    private fun moved(remaining: Double, arrived: Boolean = false) = EngineStep.Moved(dest, remaining, arrived)

    @Test
    fun aTripStartedFromTheCarIsWrittenAndParkedWhenItArrives() {
        val k = keeper()
        k.beginDetached(TravelMode.DRIVE, simulating = false, to = "Office", steps = flowOf(moved(1_000.0), moved(700.0), moved(400.0), moved(100.0), moved(20.0, arrived = true)))
        assertFalse(k.following)
        val t = k.diary.trips.value.single()
        assertEquals("Office", t.to)
        assertEquals("Current location", t.from)
        assertEquals(980.0, t.distanceM, 1e-6)
        val car = k.parked.car.value
        assertNotNull(car)
        assertEquals(52.37, car!!.lat, 1e-9)
        assertFalse(car.manual)
    }

    @Test
    fun aTripWhoseScreenWentAwayIsFinishedByTheApp() {
        val k = keeper()
        // The phone's screen began it and counted 3 km and 10 minutes before it went away.
        k.beginAttended("Current location", "Office")
        val steps = MutableSharedFlow<EngineStep>(extraBufferCapacity = 8)
        k.continueDetached(TravelMode.DRIVE, false, drivenM = 3_000.0, tripTimeS = 600.0, position = dest, remainingM = 2_000.0, steps = steps)
        assertTrue(k.following)
        elapsed += 120_000L
        for (left in listOf(1_700.0, 1_300.0, 900.0, 500.0, 150.0)) steps.tryEmit(moved(left))
        // The notification's Stop near the destination: the route is cleared.
        steps.tryEmit(EngineStep.Ended(arrived = false))
        assertFalse(k.following)
        val t = k.diary.trips.value.single()
        assertEquals(4_850.0, t.distanceM, 1e-6)
        assertEquals(720.0, t.durationS, 1e-6)
        // 150 m from the destination after a real drive: where the car was left.
        assertNotNull(k.parked.car.value)
    }

    @Test
    fun aTripIsWrittenOnceWhoeverEndsIt() {
        val k = keeper()
        k.beginAttended("Current location", "Office")
        // The phone's screen ended it (arrival), then went away: nothing is handed over...
        k.logger.end(TravelMode.DRIVE, false, 5_000.0, 600.0)
        assertFalse(TripHandover.handsOver(active = true, arrived = true))
        // ...and even if it were, the same trip is not written again.
        k.continueDetached(TravelMode.DRIVE, false, 5_000.0, 600.0, dest, 10.0, flowOf(EngineStep.Ended(arrived = true)))
        assertEquals(1, k.diary.trips.value.size)
    }

    @Test
    fun aNewTripEndsTheOneFollowedWithoutAScreen() {
        val k = keeper()
        val steps = MutableSharedFlow<EngineStep>(extraBufferCapacity = 8)
        k.beginDetached(TravelMode.DRIVE, false, "Office", steps)
        steps.tryEmit(moved(9_000.0))
        steps.tryEmit(moved(4_000.0))
        k.beginAttended("Current location", "Home")
        assertFalse(k.following)
        assertEquals("Office", k.diary.trips.value.single().to)
    }

    @Test
    fun privateModeAtAnyMomentKeepsTheTripOut() {
        val k = keeper()
        val steps = MutableSharedFlow<EngineStep>(extraBufferCapacity = 8)
        k.beginDetached(TravelMode.DRIVE, false, "Office", steps)
        steps.tryEmit(moved(9_000.0))
        settings.value = settings.value.copy(privateMode = true)
        steps.tryEmit(moved(5_000.0))
        // Turned off again before the end: the trip still stays out.
        settings.value = settings.value.copy(privateMode = false)
        steps.tryEmit(moved(10.0, arrived = true))
        assertTrue(k.diary.trips.value.isEmpty())
        // The next trip is recorded as usual.
        k.beginAttended("Current location", "Home")
        k.logger.end(TravelMode.DRIVE, false, 2_000.0, 300.0)
        assertEquals("Home", k.diary.trips.value.single().to)
    }

    @Test
    fun privateModeDuringAPhoneTripKeepsItOutToo() {
        val k = keeper()
        k.beginAttended("Current location", "Office")
        k.logger.onFix(LngLat(4.0, 52.0), simulating = false)
        settings.value = settings.value.copy(privateMode = true)
        k.logger.onFix(LngLat(4.01, 52.0), simulating = false)
        settings.value = settings.value.copy(privateMode = false)
        k.logger.end(TravelMode.DRIVE, false, 5_000.0, 600.0)
        assertTrue(k.diary.trips.value.isEmpty())
    }

    @Test
    fun theDiarySwitchAndSimulationAreRespected() {
        diaryPrefs = DiaryPrefs(enabled = false)
        val k = keeper()
        k.beginDetached(TravelMode.DRIVE, false, "Office", flowOf(moved(5_000.0), moved(10.0, arrived = true)))
        assertTrue(k.diary.trips.value.isEmpty())
        // Parking is its own setting: still remembered.
        assertNotNull(k.parked.car.value)

        diaryPrefs = DiaryPrefs(enabled = true)
        k.parked.clear()
        k.beginDetached(TravelMode.DRIVE, simulating = true, to = "Office", steps = flowOf(moved(5_000.0), moved(10.0, arrived = true)))
        assertTrue(k.diary.trips.value.isEmpty())
        assertNull(k.parked.car.value)
    }

    @Test
    fun aTripEndedFarFromTheDestinationParksNothing() {
        val k = keeper()
        k.beginDetached(TravelMode.DRIVE, false, "Office", flowOf(moved(9_000.0), moved(6_000.0), EngineStep.Ended(arrived = false)))
        assertEquals(1, k.diary.trips.value.size)
        assertNull(k.parked.car.value)
    }

    @Test
    fun aRerouteAddsNoDistance() {
        val t = DetachedTrip(TravelMode.DRIVE, false, 0.0, 0.0, 0L)
        t.onStep(moved(5_000.0))
        t.onStep(moved(4_600.0))
        // A reroute: more to go than before.
        t.onStep(moved(4_900.0))
        t.onStep(moved(4_500.0))
        // A jump (a new route a long way shorter) counts as at most one step.
        t.onStep(moved(1_000.0))
        assertEquals(400.0 + 400.0 + 500.0, t.drivenM, 1e-6)
    }

    @Test
    fun theEnginesStatesAsSteps() {
        val here = UserLocation(GeographicCoordinate(52.37, 4.89), 5.0, null, Instant.ofEpochMilli(1_000), null)
        fun navigating(remaining: Double) = TripState.Navigating(
            currentStepGeometryIndex = 0uL,
            userLocation = here,
            snappedUserLocation = here,
            remainingSteps = emptyList(),
            remainingWaypoints = emptyList(),
            progress = TripProgress(distanceToNextManeuver = remaining, distanceRemaining = remaining, durationRemaining = remaining / 10, durationToNextManeuver = remaining / 10),
            summary = TripSummary(0.0, 0.0, java.util.Date(), null),
            deviation = RouteDeviation.NoDeviation,
            visualInstruction = null,
            spokenInstruction = null,
            annotationJson = null,
        )
        assertEquals(EngineStep.Moved(LngLat(4.89, 52.37), 2_000.0, false), EngineStep.of(true, navigating(2_000.0), TravelMode.DRIVE))
        assertEquals(true, (EngineStep.of(true, navigating(TravelMode.DRIVE.arrivalRadiusM), TravelMode.DRIVE) as EngineStep.Moved).arrived)
        assertEquals(EngineStep.Ended(arrived = true), EngineStep.of(true, TripState.Complete(here, TripSummary(0.0, 0.0, java.util.Date(), null)), TravelMode.DRIVE))
        assertEquals(EngineStep.Ended(arrived = false), EngineStep.of(false, navigating(2_000.0), TravelMode.DRIVE))
        assertEquals(EngineStep.Waiting, EngineStep.of(true, TripState.Idle(null), TravelMode.DRIVE))
    }

    @Test
    fun aStopOnATripWithoutItsScreenIsNotTheArrival() {
        val here = UserLocation(GeographicCoordinate(52.37, 4.89), 5.0, null, Instant.ofEpochMilli(1_000), null)
        val complete = TripState.Complete(here, TripSummary(0.0, 0.0, java.util.Date(), null))
        // The engine goes on to the next leg at a stop (nav/NavigationEngine.completesLeg): nothing to note.
        assertEquals(EngineStep.Waiting, EngineStep.of(true, complete, TravelMode.DRIVE) { true })
        assertEquals(EngineStep.Ended(arrived = true), EngineStep.of(true, complete, TravelMode.DRIVE) { false })

        // A trip with two stops whose screen went away (trips QA M1): the Completes at the stops do not end it.
        val stop = LngLat(4.85, 52.30)
        val k = keeper()
        k.beginAttended("Current location", "Office")
        val steps = MutableSharedFlow<EngineStep>(extraBufferCapacity = 16)
        k.continueDetached(TravelMode.DRIVE, false, drivenM = 1_000.0, tripTimeS = 120.0, position = stop, remainingM = 2_000.0, steps = steps)
        steps.tryEmit(EngineStep.Moved(stop, 1_700.0, false))
        steps.tryEmit(EngineStep.of(true, complete, TravelMode.DRIVE) { true })
        assertTrue(k.following)
        assertTrue(k.diary.trips.value.isEmpty())
        assertNull(k.parked.car.value)
        // The next leg, from the first stop, to the second.
        for (left in listOf(1_400.0, 1_100.0)) steps.tryEmit(moved(left))
        steps.tryEmit(EngineStep.of(true, complete, TravelMode.DRIVE) { true })
        assertTrue(k.following)
        // The last leg, then the destination.
        for (left in listOf(800.0, 500.0, 200.0, 30.0)) steps.tryEmit(moved(left))
        steps.tryEmit(EngineStep.of(true, complete, TravelMode.DRIVE) { false })
        assertFalse(k.following)
        val t = k.diary.trips.value.single()
        assertEquals("Office", t.to)
        assertEquals(1_000.0 + 2_000.0 - 30.0, t.distanceM, 1e-6)
        // Parked at the destination, not at a stop.
        assertEquals(52.37, k.parked.car.value!!.lat, 1e-9)
    }

    @Test
    fun theScreenHandsOverOnlyATripOnItsWay() {
        assertTrue(TripHandover.handsOver(active = true, arrived = false))
        assertFalse(TripHandover.handsOver(active = true, arrived = true))
        assertFalse(TripHandover.handsOver(active = false, arrived = false))
    }

    @Test
    fun aTripShownOnTheMapIsNotSavedAsATrackAndGoesWithTheTrip() {
        val k = keeper()
        val trip = TripRecord("t1", 1L, 2L, "A", "B", 5_000.0, 600.0, "DRIVE", line = listOf(LngLat(4.0, 52.0), LngLat(4.1, 52.1)))
        k.diary.add(trip)
        k.showOnMap(trip, "A to B")
        assertTrue(k.isShown("t1"))
        assertEquals(2, k.shownTrip.value!!.points.size)
        k.delete("t1")
        assertNull(k.shownTrip.value)
        assertTrue(k.diary.trips.value.isEmpty())

        k.diary.add(trip)
        k.showOnMap(trip, "A to B")
        k.hideFromMap("other")
        assertTrue(k.isShown("t1"))
        k.clear()
        assertNull(k.shownTrip.value)
        // A trip without a line has nothing to show.
        k.showOnMap(trip.copy(line = null), "A to B")
        assertNull(k.shownTrip.value)
        assertEquals("trip-t1", TripKeeper.legacyTrackId("t1"))
        assertTrue(TripKeeper.isLegacyTrackId("trip-t1"))
        assertFalse(TripKeeper.isLegacyTrackId("abc"))
    }

    @Test
    fun theTripsScreenNoLongerSavesATrackToShowATrip() {
        val src = listOf(File("src/main/java/org/orbitmaps/app/ui/TripsScreen.kt"), File("app/src/main/java/org/orbitmaps/app/ui/TripsScreen.kt"))
            .first { it.isFile }.readText()
        assertFalse(src.contains("addImported"))
        assertTrue(src.contains("vm.trips.showOnMap("))
    }

    /** SharedPreferences in memory (the platform class is a stub on the JVM). */
    private class MemoryPrefs : SharedPreferences {
        val values = HashMap<String, Any?>()

        override fun getAll(): Map<String, *> = HashMap(values)
        override fun getString(key: String, defValue: String?): String? = values[key] as String? ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = (values[key] as Set<String>?)?.toSet() ?: defValues
        override fun getInt(key: String, defValue: Int): Int = values[key] as Int? ?: defValue
        override fun getLong(key: String, defValue: Long): Long = values[key] as Long? ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = values[key] as Float? ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as Boolean? ?: defValue
        override fun contains(key: String): Boolean = key in values
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            val pending = HashMap<String, Any?>()
            val removed = HashSet<String>()
            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: Set<String>?) = apply { pending[key] = values?.toSet() }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { removed += key }
            override fun clear() = apply { removed += values.keys }
            override fun commit(): Boolean {
                removed.forEach { values.remove(it) }
                values.putAll(pending)
                return true
            }
            override fun apply() {
                commit()
            }
        }
    }
}
