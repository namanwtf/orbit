package org.orbitmaps.app.car

import android.location.Location
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.location.GpsLocationProvider
import org.orbitmaps.app.map.MapPuck
import org.orbitmaps.app.map.TurnArrowRoute
import org.orbitmaps.app.map.TurnArrows
import org.orbitmaps.app.nav.NavigationServiceManager
import org.orbitmaps.app.nav.RouteInfo
import org.orbitmaps.app.nav.RoutePrep
import uniffi.ferrostar.Route
import uniffi.ferrostar.TripState

/** Where the car is, as the car map and screens need it. */
data class CarFix(
    val position: LngLat,
    val heading: Double?,
    val speedMps: Double,
    /** While a trip runs: the distance left along the route, in Ferrostar's metres (where the turn arrow is). */
    val remainingM: Double? = null,
)

/** What the car map is for right now. */
sealed interface CarMapMode {
    /** No trip: the map follows the car north-up. */
    data object Browse : CarMapMode

    /** Routes to [destination] are on the map for the driver to choose from. */
    data class Preview(val routes: List<RouteInfo>, val selected: Int, val destination: LngLat) : CarMapMode

    /** Guidance is running: the map follows the car heading-up along the route. */
    data object Navigate : CarMapMode

    /** Free drive: no route, the map follows the car. */
    data object FreeDrive : CarMapMode
}

/**
 * Everything one connection to a car shares: the map surface, the position, what the map shows. The
 * map's jobs run only while the car screen is in front ([onStart], [onStop]): the GPS listener, the map
 * and the style clock stop with it, so a car that is connected but not showing Orbit draws nothing. What
 * keeps a running trip right runs for the whole connection, in front or not: the arrival of a trip the
 * car started (it must end at the destination while another app fills the car's screen) and the car's
 * view of the guidance ([guidance]).
 *
 * Guidance itself is not here: the trip, its voice and its position come from the app's one
 * navigation engine ([NavigationServiceManager.guidance], `OrbitApp.navigation`), the same state the
 * phone's screen and notification use.
 */
class CarEnv(val car: CarContext, val app: OrbitApp, val scope: CoroutineScope) {
    val services = CarServices(app, scope)
    val surface = CarMapSurface(car)
    private val engine = app.navigation

    val fix = MutableStateFlow<CarFix?>(null)
    val mode = MutableStateFlow<CarMapMode>(CarMapMode.Browse)
    val following = MutableStateFlow(true)
    val sound = MutableStateFlow(engine.soundMode)
    private val navRoute = MutableStateFlow<RouteInfo?>(null)
    private val freeDrive = MutableStateFlow(false)
    private var lastBearing = 0.0
    private var routeCache: Pair<Route, RouteInfo>? = null

    private var jobs = emptyList<Job>()
    private var gpsJob: Job? = null
    private var started = false

    val navigating: Boolean get() = NavigationServiceManager.guidance.value != null

    /**
     * The guidance as the car's templates show it, for the whole connection: the navigation screen draws
     * it, and the session hands it to the host for the car's cluster ([OrbitCarSession]).
     */
    val guidance: StateFlow<CarGuidance?> = NavigationServiceManager.guidance
        .map { n -> n?.let { CarGuidanceMapper.from(it, app.units(), System.currentTimeMillis(), NavigationServiceManager.destinationName) } }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        surface.onUserMoved = { following.value = false }
        // The trip's position and the arrival of the car's trip, for the whole connection.
        scope.launch {
            engine.state.collect { s ->
                val trip = s.tripState as? TripState.Navigating
                if (trip != null) {
                    val loc = trip.snappedUserLocation
                    fix.value = CarFix(
                        LngLat(loc.coordinates.lng, loc.coordinates.lat),
                        loc.courseOverGround?.degrees?.toDouble(),
                        loc.speed?.value ?: 0.0,
                        trip.progress.distanceRemaining,
                    )
                    if (CarTrips.arrived(trip.progress.distanceRemaining, trip.remainingSteps)) arrive()
                } else if (s.tripState is TripState.Complete && CarTrips.owned) {
                    arrive()
                }
            }
        }
    }

    fun onStart() {
        started = true
        // Private mode turned on (or the online map's address changed) while the car screen was in the
        // background: the online map leaves the style before the map starts again, so it neither draws the
        // old style nor asks for its tiles. The full style follows from the settings collector below.
        CarStyleRules.withoutStaleOnline(surface.currentStyle, services.allowedTiles())?.let(surface::setStyle)
        surface.setStarted(true)
        gpsJob = browseGps()
        jobs = listOf(
            // Sound mode changed on the phone or its notification: the voice button shows it.
            scope.launch { engine.soundModeState.collect { sound.value = it } },
            scope.launch {
                engine.route.collect { route ->
                    navRoute.value = if (route == null) null else routeInfo(route)
                }
            },
            scope.launch {
                combine(mode, fix, navRoute, following, freeDrive) { m, f, r, follow, free -> scene(m, f, r, follow, free) }
                    .collect { (scene, lower) -> surface.setScene(scene, lower) }
            },
            scope.launch {
                // The style at start; again at once when Private mode, the online map, the first-run screen,
                // the theme or the glyphs change on the phone; at the next sunrise or sunset (Auto theme);
                // and when the car's day/night changes ([restyle]).
                services.styleInputs.collectLatest {
                    while (true) delay(applyStyle())
                }
            },
        )
    }

    fun onStop() {
        started = false
        gpsJob?.cancel()
        gpsJob = null
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        surface.setStarted(false)
    }

    /**
     * Position while no trip is running: the phone's GPS provider, the same one the phone's map uses.
     * Off while guidance runs (the trip's own stream moves the map) and on again when it ends; a few
     * metres of jitter while parked are not passed on ([CarBrowseFixes]).
     */
    private fun browseGps(): Job = scope.launch {
        NavigationServiceManager.guidance.map { it == null }.distinctUntilChanged().collectLatest { browsing ->
            if (!browsing) return@collectLatest
            val gps = app.gps
            var last: CarFix? = null
            fun offer(next: CarFix) {
                if (navigating || !CarBrowseFixes.keep(last, next)) return
                last = next
                fix.value = next
            }
            gps.lastKnown()?.let { offer(it.toFix()) }
            if (gps.hasPermission()) {
                gps.locationUpdates(BROWSE_INTERVAL_MS).collect { offer(it.toFix()) }
            }
        }
    }

    /** Location was just allowed from the car: the map's GPS starts now, not at the next start. */
    fun onLocationGranted() {
        if (!started) return
        gpsJob?.cancel()
        gpsJob = browseGps()
    }

    fun onDestroy() {
        onStop()
        surface.release()
        scope.coroutineContext[Job]?.cancel()
    }

    /** The car's day/night changed: draw the map in the other style. */
    fun restyle() {
        scope.launch { applyStyle() }
    }

    /** Choose and set the map's style now; returns how long until it is chosen again on its own. */
    private suspend fun applyStyle(): Long {
        val near = fix.value?.position
        surface.setStyle(services.style(car.isDarkMode, near))
        return services.nextRestyleMs(near)
    }

    fun setMode(next: CarMapMode) {
        mode.value = next
        if (next is CarMapMode.Browse || next is CarMapMode.Navigate || next is CarMapMode.FreeDrive) following.value = true
    }

    fun setFreeDrive(on: Boolean) {
        freeDrive.value = on
    }

    fun recenter() {
        surface.panning = false
        following.value = true
    }

    fun toast(text: String) {
        runCatching { car.getCarService(AppManager::class.java).showToast(text, CarToast.LENGTH_LONG) }
    }

    /** Stop the trip that is running, whoever started it. */
    fun stopTrip() {
        if (CarTrips.owned) services.stopTrip() else engine.requestStop()
    }

    private fun arrive() {
        services.stopTrip()
        // Said after the guidance stopped (stopping cuts the engine's own arrival prompt), as on the phone.
        engine.say(org.orbitmaps.app.nav.Arrival.SPOKEN, org.orbitmaps.app.nav.SoundSource.ARRIVAL)
        toast("You have arrived")
    }

    private suspend fun routeInfo(route: Route): RouteInfo {
        routeCache?.takeIf { it.first === route }?.let { return it.second }
        val info = withContext(Dispatchers.Default) { RoutePrep.single(route, 0, org.orbitmaps.app.routing.TravelRouting.current.mode) }
        routeCache = route to info
        return info
    }

    private fun scene(m: CarMapMode, f: CarFix?, route: RouteInfo?, follow: Boolean, free: Boolean): Pair<CarScene, Boolean> {
        val puck = f?.let { MapPuck(it.position, it.heading, dimmed = false) }
        return when {
            m is CarMapMode.Preview -> {
                val line = m.routes.getOrNull(m.selected)?.line.orEmpty()
                CarScene(m.routes, m.selected, m.destination, puck, null, line.ifEmpty { listOfNotNull(f?.position, m.destination) }) to false
            }
            m is CarMapMode.Navigate || m is CarMapMode.FreeDrive || free -> {
                val pose = if (follow && f != null) {
                    CarCamera.pose(f.position, f.heading, f.speedMps, navigating = true, lastBearing = lastBearing).also { lastBearing = it.bearing }
                } else {
                    null
                }
                val routes = if (m is CarMapMode.Navigate) listOfNotNull(route) else emptyList()
                // The turn arrow at the next turn, as on the phone (map/TurnArrows).
                val arrowPlan = routes.firstOrNull()?.let(TurnArrowRoute::of)
                val left = f?.remainingM
                val at = if (route != null && arrowPlan != null && left != null) route.toLineMetres((route.length - left).coerceIn(0.0, route.length)) else null
                val arrowAt = if (at != null && arrowPlan != null) arrowPlan.target(at) else -1
                val arrowFrom = if (at != null && arrowPlan != null) TurnArrows.cut(arrowPlan, arrowAt, at) else -1.0
                CarScene(routes, 0, routes.firstOrNull()?.line?.lastOrNull(), puck, pose, arrowPlan = arrowPlan, arrowAt = arrowAt, arrowFrom = arrowFrom) to true
            }
            else -> CarScene(puck = puck, pose = if (follow && f != null) CarCamera.pose(f.position, null, f.speedMps, navigating = false, lastBearing = lastBearing) else null) to false
        }
    }

    private fun Location.toFix() = CarFix(LngLat(longitude, latitude), if (hasBearing() && hasSpeed() && speed > 1.5f) bearing.toDouble() else null, if (hasSpeed()) speed.toDouble() else 0.0)

    private companion object {
        const val BROWSE_INTERVAL_MS = 3 * GpsLocationProvider.MIN_INTERVAL_MS
    }
}
