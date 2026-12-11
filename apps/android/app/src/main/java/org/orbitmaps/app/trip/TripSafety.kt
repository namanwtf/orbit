package org.orbitmaps.app.trip

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.search.categories.CategoryPlaces
import org.orbitmaps.app.search.categories.NearbyPlace
import org.orbitmaps.app.search.categories.SearchCategory
import org.orbitmaps.app.settings.OrbitSettings

/** Where the car was left, in one small slot in the app's private preferences (never synced or sent). */
class ParkedCarStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    private val state = MutableStateFlow(ParkedCar.decode(prefs.getString(KEY, null)))
    val car: StateFlow<ParkedCar?> = state.asStateFlow()

    fun save(car: ParkedCar) {
        prefs.edit().putString(KEY, car.encode()).apply()
        state.value = car
    }

    fun clear() {
        prefs.edit().remove(KEY).apply()
        state.value = null
    }

    /** Forgets a spot saved at the end of a drive when [ParkingPolicy.keepOnStart] says so; "Parked here" stays. */
    fun dropAutomaticUnlessAllowed(autoSave: Boolean) {
        if (!ParkingPolicy.keepOnStart(state.value, autoSave)) clear()
    }

    private companion object {
        const val FILE = "orbit_parked"
        const val KEY = "car"
    }
}

/** The nearest hospital, police station and petrol station from the region pack, for the emergency card. */
data class EmergencyServices(
    val hospital: Entry,
    val police: Entry,
    val fuel: Entry,
    /** A named place close by ("Shell fuel station"), for "near ...". */
    val near: String?,
    /** False while there is no measured position to measure from ([WAITING]). */
    val located: Boolean = true,
) {
    /** [place] is null when none is within range; [available] is false when this pack was built without that data. */
    data class Entry(val category: SearchCategory, val place: NearbyPlace?, val available: Boolean)

    companion object {
        val NONE = EmergencyServices(
            Entry(SearchCategory.HOSPITAL, null, false),
            Entry(SearchCategory.POLICE, null, false),
            Entry(SearchCategory.FUEL, null, false),
            null,
        )

        /** No measured position yet: the card waits for one rather than guessing (trip/HelpOrigin). */
        val WAITING = NONE.copy(located = false)
    }
}

/**
 * The trip and safety features that sit beside navigation: where the car was
 * parked, the break prompt on a long drive, and the nearest help for the
 * emergency card. Everything is on the phone; nothing here uses the network.
 *
 * The view model hands it what it already knows through small lambdas and
 * calls [onTripStart], [onFix] and [onTripEnd] at the moments it already has.
 * The break prompt is one scheduled wake-up at the boundary (no polling).
 */
class TripSafety(
    private val scope: CoroutineScope,
    private val store: ParkedCarStore,
    private val settings: () -> OrbitSettings,
    private val units: () -> Units,
    /** Spoken (silent when muted) and shown for a few seconds in the turn card. */
    private val speak: (String) -> Unit,
    private val notice: (String) -> Unit,
    private val routeFeatures: () -> List<RouteFeature>,
    private val travelled: () -> Double?,
    private val places: suspend () -> CategoryPlaces?,
    private val elapsedMs: () -> Long = android.os.SystemClock::elapsedRealtime,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    val parked: StateFlow<ParkedCar?> = store.car

    private val timer = BreakTimer()
    private var breakJob: Job? = null
    private var savedThisTrip = false

    // ---- Where I parked ----------------------------------------------------

    /** "Parked here" from a dropped pin or the current position. */
    fun parkAt(position: LngLat) {
        store.save(ParkedCar(position.lat, position.lon, clockMs(), manual = true))
    }

    fun clearParked() = store.clear()

    // ---- Trip events -------------------------------------------------------

    fun onTripStart(simulating: Boolean, mode: TravelMode = TravelMode.DEFAULT) {
        savedThisTrip = false
        breakJob?.cancel()
        // A simulated drive runs on a made-up clock: no break prompt, no parking spot.
        // A walk or a ride gets none either: the prompt speaks of driving and a fuel stop.
        if (!remindsBreaks(mode, simulating)) {
            timer.stop()
            return
        }
        timer.start(elapsedMs())
        scheduleBreak()
    }

    /** A position fix during the trip (the navigation callback; no extra work or wake-ups). */
    fun onFix(speedMps: Double, simulating: Boolean) {
        if (simulating) return
        if (timer.onMotion(elapsedMs(), speedMps >= BreakTimer.MOVING_MPS)) scheduleBreak()
    }

    /**
     * The trip is over (arrived, or ended by the user): remember the car's last
     * position when [ParkingPolicy] says so. Called again for the same trip
     * (arrival, then Done) it keeps the first, the moment the car stopped.
     */
    fun onTripEnd(
        mode: TravelMode,
        simulating: Boolean,
        arrived: Boolean,
        remainingM: Double?,
        drivenM: Double,
        position: LngLat?,
    ) {
        breakJob?.cancel()
        timer.stop()
        if (savedThisTrip || position == null) return
        val s = settings()
        if (ParkingPolicy.shouldSave(mode, simulating, s.privateMode, s.autoSaveParking, arrived, remainingM, drivenM)) {
            savedThisTrip = true
            store.save(ParkedCar(position.lat, position.lon, clockMs(), manual = false))
        }
    }

    // ---- Break reminder ----------------------------------------------------

    /** One wake-up at the boundary: re-planned only when the trip starts, a long stop restarts the count, or the setting changes. */
    fun scheduleBreak() {
        breakJob?.cancel()
        val limit = settings().breakReminder.afterMs
        // Nothing to wait for when the boundary passed during a long stop: the next moving fix plans again.
        val due = timer.wakeAt(elapsedMs(), limit) ?: return
        breakJob = scope.launch {
            delay((due - elapsedMs()).coerceAtLeast(0))
            fireBreak()
        }
    }

    private fun fireBreak() {
        val s = settings()
        val limit = s.breakReminder.afterMs
        if (!timer.shouldPrompt(elapsedMs(), limit)) {
            // The setting moved the boundary: wait for the new one. In a long stop nothing is planned
            // until the car moves again (BreakTimer.wakeAt), so this never spins.
            scheduleBreak()
            return
        }
        timer.markPrompted()
        val at = travelled()
        val next = at?.let { t ->
            routeFeatures().firstOrNull { it.at > t && it.feature.kind in BreakText.STOP_KINDS }?.let { it to (it.at - t) }
        }
        val text = BreakText.message(
            s.breakReminder.hours,
            next?.let { BreakText.stopKind(it.first.feature.kind) },
            next?.let { units().roadDistance(it.second).toString() },
        )
        speak(text)
        notice(text)
    }

    // ---- Emergency card ----------------------------------------------------

    private val emergency = MutableStateFlow(false)
    val emergencyOpen: StateFlow<Boolean> = emergency.asStateFlow()

    fun openEmergency() {
        emergency.value = true
    }

    fun closeEmergency() {
        emergency.value = false
    }

    /**
     * The nearest hospital, police station and petrol station to [from], the measured position (never
     * the map centre), from the region pack; [EmergencyServices.WAITING] while there is none. The scan
     * runs off the main thread.
     */
    suspend fun nearestHelp(from: LngLat?): EmergencyServices {
        if (from == null) return EmergencyServices.WAITING
        val all = places() ?: return EmergencyServices.NONE
        return withContext(Dispatchers.Default) {
            fun entry(c: SearchCategory) = EmergencyServices.Entry(c, if (all.available(c)) all.nearest(c, from, 1, HELP_RANGE_M).firstOrNull() else null, all.available(c))
            val near = NEAR_CATEGORIES.mapNotNull { c -> all.nearest(c, from, 1, NEAR_RANGE_M).firstOrNull() }
                .minByOrNull { it.distanceM }?.place?.let { it.name.takeIf { n -> n.isNotBlank() } }
            EmergencyServices(entry(SearchCategory.HOSPITAL), entry(SearchCategory.POLICE), entry(SearchCategory.FUEL), near)
        }
    }

    companion object {
        private const val HELP_RANGE_M = 100_000.0
        private const val NEAR_RANGE_M = 1_500.0
        private val NEAR_CATEGORIES = listOf(SearchCategory.FUEL, SearchCategory.FOOD, SearchCategory.COFFEE, SearchCategory.SUPERMARKET, SearchCategory.HOSPITAL, SearchCategory.PHARMACY)

        /** The break prompt ("You've been driving …", a fuel stop ahead) is for real trips in a motor vehicle only. */
        fun remindsBreaks(mode: TravelMode, simulating: Boolean): Boolean = mode.motorised && !simulating
    }
}
