package org.orbitmaps.app.trip

import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.settings.DiaryPrefs
import org.orbitmaps.app.settings.OrbitSettings
import java.io.File
import java.nio.file.Files

/**
 * The phone cannot tell the user's car from a taxi, so the end of a drive saves the parking spot
 * only when the user turned that on; a spot saved that way earlier is forgotten at start while it
 * is off, and one the user saved with "Parked here" always stays.
 */
class AutoParkingTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val dir: File = Files.createTempDirectory("autopark").toFile()
    private val prefs = MemoryPrefs()
    private var settings = OrbitSettings()
    private val at = LngLat(4.9, 52.37)

    @After
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun safety(store: ParkedCarStore = ParkedCarStore(prefs)) = TripSafety(
        scope = scope,
        store = store,
        settings = { settings },
        units = { Units(UnitSystem.METRIC) },
        speak = {},
        notice = {},
        routeFeatures = { emptyList() },
        travelled = { null },
        places = { null },
        elapsedMs = { 0L },
        clockMs = { 1_700_000_000_000L },
    )

    private fun keeper(s: OrbitSettings) = TripKeeper(
        scope = scope,
        diary = TripDiary(scope, File(dir, "trips/trips.jsonl"), Dispatchers.Unconfined) { "id" },
        parked = ParkedCarStore(prefs),
        settings = MutableStateFlow(s),
        diaryPrefs = { DiaryPrefs(enabled = false) },
        vehicle = { Vehicle(FuelType.PETROL, 8.0, 100.0, symbol = "₹") },
        elapsedMs = { 0L },
        clockMs = { 1_700_000_000_000L },
    )

    private fun arrive(s: TripSafety) =
        s.onTripEnd(TravelMode.DRIVE, simulating = false, arrived = true, remainingM = 5.0, drivenM = 4_000.0, position = at)

    @Test
    fun automaticSavingIsOffByDefault() = assertFalse(OrbitSettings().autoSaveParking)

    @Test
    fun theEndOfADriveSavesNothingWhileOff() {
        val s = safety()
        s.onTripStart(simulating = false, mode = TravelMode.DRIVE)
        arrive(s)
        assertNull(s.parked.value)
        // Nor ended by the user near the destination.
        s.onTripEnd(TravelMode.DRIVE, simulating = false, arrived = false, remainingM = 100.0, drivenM = 4_000.0, position = at)
        assertNull(s.parked.value)
    }

    @Test
    fun theEndOfADriveStillSavesOnceTheUserTurnsItOn() {
        settings = OrbitSettings(autoSaveParking = true)
        val s = safety()
        s.onTripStart(simulating = false, mode = TravelMode.DRIVE)
        arrive(s)
        val car = s.parked.value
        assertNotNull(car)
        assertFalse(car!!.manual)
        assertEquals(52.37, car.lat, 1e-9)
    }

    @Test
    fun parkedHereWorksWithAutomaticSavingOff() {
        val s = safety()
        s.parkAt(at)
        assertTrue(s.parked.value!!.manual)
        // The end of a drive leaves it alone.
        s.onTripStart(simulating = false, mode = TravelMode.DRIVE)
        arrive(s)
        assertTrue(s.parked.value!!.manual)
    }

    @Test
    fun onlyAnAutomaticSpotGoesAtStartAndOnlyWhileOff() {
        val auto = ParkedCar(52.0, 4.0, 1_000L, manual = false)
        val manual = auto.copy(manual = true)
        assertFalse(ParkingPolicy.keepOnStart(auto, autoSave = false))
        assertTrue(ParkingPolicy.keepOnStart(auto, autoSave = true))
        assertTrue(ParkingPolicy.keepOnStart(manual, autoSave = false))
        assertTrue(ParkingPolicy.keepOnStart(manual, autoSave = true))
        assertTrue(ParkingPolicy.keepOnStart(null, autoSave = false))
    }

    @Test
    fun anAutomaticSpotSavedBeforeIsForgottenAtStartWhileOff() {
        ParkedCarStore(prefs).save(ParkedCar(52.0, 4.0, 1_000L, manual = false))
        val k = keeper(OrbitSettings())
        assertNull(k.parked.car.value)
        // Gone from the phone too, not only from this start.
        assertNull(ParkedCarStore(prefs).car.value)
    }

    @Test
    fun aParkedHereSpotIsKeptAtStartWhileOff() {
        val manual = ParkedCar(52.0, 4.0, 1_000L, manual = true)
        ParkedCarStore(prefs).save(manual)
        assertEquals(manual, keeper(OrbitSettings()).parked.car.value)
    }

    @Test
    fun anAutomaticSpotIsKeptAtStartWhenTheUserTurnedSavingOn() {
        val auto = ParkedCar(52.0, 4.0, 1_000L, manual = false)
        ParkedCarStore(prefs).save(auto)
        assertEquals(auto, keeper(OrbitSettings(autoSaveParking = true)).parked.car.value)
    }

    @Test
    fun aTripFromTheCarParksNothingWhileOff() {
        val k = keeper(OrbitSettings())
        k.beginDetached(
            TravelMode.DRIVE,
            false,
            "Office",
            flowOf(
                EngineStep.Moved(at, 5_000.0, false),
                EngineStep.Moved(at, 10.0, true),
            ),
        )
        assertNull(k.parked.car.value)
    }

    /** SharedPreferences in memory (the platform class is a stub on the JVM). */
    private class MemoryPrefs : SharedPreferences {
        val values = HashMap<String, Any?>()

        override fun getAll(): Map<String, *> = HashMap(values)
        override fun getString(key: String, defValue: String?): String? = values[key] as String? ?: defValue
        override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = defValues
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
            override fun putStringSet(key: String, values: Set<String>?) = this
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
