package org.orbitmaps.app.trip

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.Arrival
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.tracks.Track
import org.orbitmaps.app.tracks.TrackPoint
import uniffi.ferrostar.Route
import uniffi.ferrostar.TripState

/**
 * The trip diary and the parked car for the whole app, not for one screen. A trip the phone's
 * screen guides is followed by that screen (it calls [logger] and parks through [TripSafety], as
 * before); a trip no screen follows is followed here, on the app's scope: one started from the car,
 * or one whose phone screen went away mid-trip (the picture-in-picture window closed, Orbit swiped
 * from Recents). When such a trip ends, at the destination or from Stop, it is written to the
 * diary and the car's spot is remembered, by the same rules (Private mode, the diary switch,
 * simulated drives). Each trip is written once: [logger] keeps that promise whoever ends it.
 *
 * Nothing here polls: it reacts to the positions the navigation engine already reports.
 */
class TripKeeper(
    private val scope: CoroutineScope,
    val diary: TripDiary,
    val parked: ParkedCarStore,
    private val settings: StateFlow<OrbitSettings>,
    diaryPrefs: () -> org.orbitmaps.app.settings.DiaryPrefs,
    vehicle: () -> Vehicle,
    private val elapsedMs: () -> Long,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    val logger = TripLogger(
        diary = diary,
        enabled = { diaryPrefs().enabled },
        privateMode = { settings.value.privateMode },
        keepRoutes = { diaryPrefs().keepRoutes },
        vehicle = vehicle,
        symbol = { FuelCost.homeSymbol(vehicle()) },
        clockMs = clockMs,
    )

    init {
        // With "Remember where I parked" off, a spot saved by itself before is not shown (Parked here stays).
        parked.dropAutomaticUnlessAllowed(settings.value.autoSaveParking)
        // Private mode turned on at any moment of a trip keeps that trip out of the diary.
        scope.launch { settings.collect { if (it.privateMode) logger.markPrivate() } }
    }

    private var watched: DetachedTrip? = null
    private var watchJob: Job? = null

    /** A trip no screen follows is in progress. */
    val following: Boolean get() = watched != null

    /** The phone's screen starts a trip of its own: one followed here ends first, then [TripLogger.begin]. */
    fun beginAttended(from: String, to: String) {
        finishDetached()
        logger.begin(from, to)
    }

    /**
     * A trip started from the car: nobody else follows it, so it is followed here from its first
     * position to its end ([steps], from [engineSteps]).
     */
    fun beginDetached(mode: TravelMode, simulating: Boolean, to: String, steps: Flow<EngineStep>) {
        finishDetached()
        logger.begin("Current location", to)
        follow(DetachedTrip(mode, simulating, 0.0, 0.0, elapsedMs()), steps)
    }

    /**
     * The phone's screen went away during its trip ([TripHandover.handsOver]): the rest of the trip is
     * followed here, carrying on from what the screen had counted ([drivenM], [tripTimeS]).
     */
    fun continueDetached(mode: TravelMode, simulating: Boolean, drivenM: Double, tripTimeS: Double, position: LngLat?, remainingM: Double?, steps: Flow<EngineStep>) {
        if (watched != null) return
        val trip = DetachedTrip(mode, simulating, drivenM, tripTimeS, elapsedMs())
        trip.seed(position, remainingM)
        follow(trip, steps)
    }

    private fun follow(trip: DetachedTrip, steps: Flow<EngineStep>) {
        watched = trip
        watchJob = scope.launch {
            steps.takeWhile { step ->
                // The route line, when the user keeps them (the same rules as on the phone).
                if (step is EngineStep.Moved) logger.onFix(step.position, trip.simulating)
                trip.onStep(step)
            }.collect()
            finish(trip)
        }
    }

    /** Ends the trip followed here now, with what is known of it (a new trip starts). */
    fun finishDetached() {
        watched?.let(::finish)
    }

    private fun finish(trip: DetachedTrip) {
        if (watched !== trip) return
        watched = null
        val job = watchJob
        watchJob = null
        val end = trip.ending(elapsedMs())
        val s = settings.value
        val at = end.position
        if (at != null && ParkingPolicy.shouldSave(end.mode, end.simulating, s.privateMode, s.autoSaveParking, end.arrived, end.remainingM, end.drivenM)) {
            parked.save(ParkedCar(at.lat, at.lon, clockMs(), manual = false))
        }
        logger.end(end.mode, end.simulating, end.drivenM, end.durationS)
        job?.cancel()
    }

    // ---- A trip's line on the map --------------------------------------------------

    private val shown = MutableStateFlow<Track?>(null)

    /**
     * The diary trip drawn on the map ("Show on map" in Trips), kept in memory only: it is not
     * added to Tracks, so deleting the trip leaves no copy of its route behind.
     */
    val shownTrip: StateFlow<Track?> = shown.asStateFlow()

    fun showOnMap(trip: TripRecord, name: String) {
        val line = trip.line?.takeIf { it.size >= 2 } ?: return
        shown.value = Track(SHOWN_PREFIX + trip.id, name, trip.startMs, line.map { TrackPoint(it.lat, it.lon) })
    }

    /** Hides the trip line; with [tripId], only when that trip is the one shown. */
    fun hideFromMap(tripId: String? = null) {
        if (tripId == null || shown.value?.id == SHOWN_PREFIX + tripId) shown.value = null
    }

    fun isShown(tripId: String): Boolean = shown.value?.id == SHOWN_PREFIX + tripId

    /** Deletes one trip, and its line from the map. */
    fun delete(tripId: String) {
        hideFromMap(tripId)
        diary.delete(tripId)
    }

    /** Deletes every trip, and the line on the map. */
    fun clear() {
        hideFromMap()
        diary.clear()
    }

    companion object {
        private const val SHOWN_PREFIX = "trip-"

        /** Id of the track an earlier version saved for "Show on map" of the trip [tripId]; removed with the trip. */
        fun legacyTrackId(tripId: String): String = SHOWN_PREFIX + tripId

        fun isLegacyTrackId(trackId: String): Boolean = trackId.startsWith(SHOWN_PREFIX)

        /**
         * The engine's trip as [EngineStep]s, for a trip in [mode]. [legEnd]: whether a Complete ended a
         * leg at a stop, where the engine goes on to the next leg (nav/NavigationEngine.completesLeg).
         */
        fun engineSteps(
            state: Flow<com.stadiamaps.ferrostar.core.NavigationState>,
            route: Flow<Route?>,
            mode: TravelMode,
            legEnd: (TripState.Complete) -> Boolean = { false },
        ): Flow<EngineStep> =
            combine(state, route) { s, r -> EngineStep.of(r != null, s.tripState, mode, legEnd) }
    }
}

/** What the navigation engine reports, as far as the diary and the parked car need it. */
sealed class EngineStep {
    /** A position on the way: [remainingM] to go; [arrived] within the mode's arrival radius with no turn left. */
    data class Moved(val position: LngLat, val remainingM: Double, val arrived: Boolean) : EngineStep()

    /** The trip is over: [arrived] at the destination (Ferrostar completed it there), or ended (route cleared). */
    data class Ended(val arrived: Boolean) : EngineStep()

    /** Nothing to note (the engine idle before its first position, or going on from a stop to the next leg). */
    data object Waiting : EngineStep()

    companion object {
        /** [legEnd]: a Complete that ended a leg at a stop is not the arrival; the trip goes on. */
        fun of(routeSet: Boolean, trip: TripState, mode: TravelMode, legEnd: (TripState.Complete) -> Boolean = { false }): EngineStep = when {
            !routeSet -> Ended(arrived = false)
            trip is TripState.Complete -> if (legEnd(trip)) Waiting else Ended(arrived = true)
            trip is TripState.Navigating -> Moved(
                LngLat(trip.userLocation.coordinates.lng, trip.userLocation.coordinates.lat),
                trip.progress.distanceRemaining,
                Arrival.arrived(mode, trip.progress.distanceRemaining, trip.remainingSteps),
            )
            else -> Waiting
        }
    }
}

/**
 * One trip followed without a screen: the distance driven is the forward progress along the route
 * (a reroute that makes the remaining distance grow adds nothing), as the phone's screen counts it.
 * Pure, so it is tested without a phone.
 */
class DetachedTrip(
    val mode: TravelMode,
    val simulating: Boolean,
    drivenM: Double,
    private val baseS: Double,
    private val startedElapsedMs: Long,
) {
    var drivenM: Double = drivenM
        private set
    var position: LngLat? = null
        private set
    var remainingM: Double? = null
        private set
    var arrived: Boolean = false
        private set

    /** Where the screen left the trip. */
    fun seed(position: LngLat?, remainingM: Double?) {
        this.position = position
        this.remainingM = remainingM
    }

    /** Notes [step]; false once the trip is over. */
    fun onStep(step: EngineStep): Boolean = when (step) {
        is EngineStep.Moved -> {
            val before = remainingM
            if (before != null) drivenM += (before - step.remainingM).coerceIn(0.0, MAX_STEP_M)
            remainingM = step.remainingM
            position = step.position
            if (step.arrived) arrived = true
            !step.arrived
        }
        is EngineStep.Ended -> {
            if (step.arrived) arrived = true
            false
        }
        EngineStep.Waiting -> true
    }

    fun ending(nowElapsedMs: Long): Ending =
        Ending(mode, simulating, arrived, remainingM, drivenM, baseS + (nowElapsedMs - startedElapsedMs).coerceAtLeast(0L) / 1000.0, position)

    data class Ending(
        val mode: TravelMode,
        val simulating: Boolean,
        val arrived: Boolean,
        val remainingM: Double?,
        val drivenM: Double,
        val durationS: Double,
        val position: LngLat?,
    )

    private companion object {
        /** More progress than this between two positions is a jump (a new route), not driving. */
        const val MAX_STEP_M = 500.0
    }
}

/** When the phone's screen hands its trip over as it goes away. */
object TripHandover {
    /**
     * A trip still on its way ([active], not [arrived]) is followed on without the screen. One
     * that arrived was written when it arrived; with none there is nothing to follow.
     */
    fun handsOver(active: Boolean, arrived: Boolean): Boolean = active && !arrived
}
