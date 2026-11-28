package org.orbitmaps.app.nav

import android.content.Context
import android.location.Location
import android.speech.tts.TextToSpeech
import com.stadiamaps.ferrostar.core.AlternativeRouteProcessor
import com.stadiamaps.ferrostar.core.AndroidTtsObserver
import com.stadiamaps.ferrostar.core.AndroidTtsStatusListener
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.NavigationState
import com.stadiamaps.ferrostar.core.http.OkHttpClientProvider
import com.stadiamaps.ferrostar.core.location.NavigationLocationProviding
import com.stadiamaps.ferrostar.core.location.SimulatedLocationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.location.GpsLocationProvider
import uniffi.ferrostar.CourseFiltering
import uniffi.ferrostar.CourseOverGround
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.NavigationControllerConfig
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteDeviationTracking
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointAdvanceMode
import uniffi.ferrostar.WaypointKind
import uniffi.ferrostar.WellKnownRouteProvider
import uniffi.ferrostar.stepAdvanceDistanceEntryAndExit
import uniffi.ferrostar.stepAdvanceDistanceToEndOfStep
import java.time.Instant
import java.util.Locale

/** Routing settings that require a new Ferrostar core when they change. */
data class RoutingConfig(val valhallaBaseUrl: String, val units: UnitSystem, val costing: String = "auto")

/**
 * Lets one Ferrostar core follow either the GPS or the route simulator: the
 * core subscribes when a session starts, so the delegate is picked just before.
 */
class SwitchingLocationProvider(var delegate: NavigationLocationProviding) : NavigationLocationProviding {
    override suspend fun lastLocation(): Location? = delegate.lastLocation()
    override fun locationUpdates(intervalMillis: Long): Flow<Location> = delegate.locationUpdates(intervalMillis)
}

/**
 * Owns Ferrostar: route requests against a Valhalla HTTP endpoint, the
 * navigation session (step advance, off-route detection and automatic
 * reroute run in Ferrostar's Rust core), spoken instructions through Android
 * TextToSpeech and the screen-off foreground service.
 */
class NavigationEngine(
    private val context: Context,
    private val http: OkHttpClient,
    private val gps: GpsLocationProvider,
) {
    private val provider = SwitchingLocationProvider(gps)
    val simulator = SimulatedLocationProvider(warpFactor = 1u)
    private val serviceManager = NavigationServiceManager(context.applicationContext)

    private var config: RoutingConfig? = null
    private val core = MutableStateFlow<FerrostarCore?>(null)

    private val tts = AndroidTtsObserver(context.applicationContext, statusObserver = object : AndroidTtsStatusListener {
        override fun onTtsInitialized(tts: TextToSpeech?, status: Int) {
            if (status == TextToSpeech.SUCCESS) {
                // Valhalla instructions are English for now: speak them with an English
                // voice in the user's regional accent when the device has one.
                val regional = Locale.forLanguageTag("en-${Locale.getDefault().country}")
                val result = tts?.setLanguage(regional)
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) tts?.setLanguage(Locale.US)
            }
        }

        override fun onTtsShutdownAndRelease() {}
        override fun onTtsSpeakError(utteranceId: String, status: Int) {}
    })
    private var ttsStarted = false

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: Flow<NavigationState> = core.flatMapLatest { it?.state ?: MutableStateFlow(NavigationState()) }

    private val currentRoute = MutableStateFlow<Route?>(null)
    /** The route being navigated (replaced after a reroute). */
    val route: StateFlow<Route?> = currentRoute.asStateFlow()

    private val simulating = MutableStateFlow(false)
    val isSimulating: StateFlow<Boolean> = simulating.asStateFlow()

    var muted: Boolean
        get() = tts.isMuted
        set(value) = tts.setMuted(value)

    /** Apply routing settings; a running session keeps its core until it ends. */
    fun configure(next: RoutingConfig) {
        if (next == config && core.value != null) return
        val running = core.value
        if (running != null && running.state.value.tripState is uniffi.ferrostar.TripState.Navigating) return
        config = next
        val c = FerrostarCore(
            wellKnownRouteProvider = WellKnownRouteProvider.Valhalla(routeEndpoint(next.valhallaBaseUrl), next.costing, routeOptions(next.units)),
            httpClient = OkHttpClientProvider(http),
            locationProvider = provider,
            navigationControllerConfig = controllerConfig(),
            foregroundServiceManager = serviceManager,
        )
        c.spokenInstructionObserver = tts
        // Off-route: Ferrostar fetches new routes; take the first and remember it, so
        // the HUD gets the new steps and annotations, not just the new geometry.
        c.alternativeRouteProcessor = AlternativeRouteProcessor { owner, routes ->
            val first = routes.firstOrNull() ?: return@AlternativeRouteProcessor
            currentRoute.value = first
            owner.replaceRoute(first, controllerConfig())
        }
        core.value = c
    }

    /** Up to three routes from [origin] to [destination] (Valhalla's best plus alternates). */
    suspend fun routes(origin: LngLat, courseDeg: Double?, destination: LngLat): List<Route> {
        val c = core.value ?: error("Routing is not configured")
        val start = UserLocation(
            coordinates = GeographicCoordinate(origin.lat, origin.lon),
            horizontalAccuracy = 10.0,
            courseOverGround = courseDeg?.let { CourseOverGround(((it % 360 + 360) % 360).toInt().toUShort(), 30u) },
            timestamp = Instant.now(),
            speed = null,
        )
        val waypoints = listOf(Waypoint(GeographicCoordinate(destination.lat, destination.lon), WaypointKind.BREAK))
        return c.getRoutes(start, waypoints)
    }

    /** Bind the text-to-speech engine early (it takes a moment), so the first instruction is not lost. */
    fun prepareVoice() {
        if (!ttsStarted) {
            tts.start()
            ttsStarted = true
        }
    }

    fun start(route: Route, simulate: Boolean, destinationName: String?) {
        val c = core.value ?: return
        prepareVoice()
        NavigationServiceManager.destinationName = destinationName
        if (simulate) {
            simulator.setRoute(route)
            provider.delegate = simulator
        } else {
            provider.delegate = gps
        }
        simulating.value = simulate
        currentRoute.value = route
        c.startNavigation(route, controllerConfig())
    }

    fun setSimulationSpeed(warp: Int) {
        simulator.warpFactor = warp.coerceIn(1, 8).toUInt()
    }

    /** One-off spoken notice (e.g. a speed camera ahead), unless muted. */
    fun say(text: String) {
        if (tts.isMuted) return
        tts.tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "orbit-${text.hashCode()}")
    }

    fun stop() {
        currentRoute.value = null
        core.value?.stopNavigation()
        simulating.value = false
        provider.delegate = gps
    }

    fun shutdown() {
        stop()
        if (ttsStarted) tts.shutdown()
        ttsStarted = false
    }

    companion object {
        /** "https://host" → "https://host/route"; a URL already ending in /route is kept. */
        fun routeEndpoint(base: String): String {
            val b = base.trim().trimEnd('/')
            return if (b.endsWith("/route")) b else "$b/route"
        }

        /** Extra Valhalla request options (merged into Ferrostar's OSRM-format request). */
        fun routeOptions(units: UnitSystem): String = JSONObject()
            .put("alternates", 2)
            .put("units", if (units == UnitSystem.IMPERIAL) "miles" else "kilometers")
            .put("language", "en-US")
            .toString()

        fun controllerConfig() = NavigationControllerConfig(
            waypointAdvance = WaypointAdvanceMode.WaypointWithinRange(100.0),
            stepAdvanceCondition = stepAdvanceDistanceEntryAndExit(30u, 5u, 32u),
            arrivalStepAdvanceCondition = stepAdvanceDistanceToEndOfStep(25u, 32u),
            routeDeviationTracking = RouteDeviationTracking.StaticThreshold(25u, 50.0),
            snappedLocationCourseFiltering = CourseFiltering.SNAP_TO_ROUTE,
        )
    }
}
