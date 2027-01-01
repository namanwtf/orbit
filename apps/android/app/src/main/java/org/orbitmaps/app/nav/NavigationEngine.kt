package org.orbitmaps.app.nav

import android.content.Context
import android.location.Location
import android.speech.tts.TextToSpeech
import com.stadiamaps.ferrostar.core.AlternativeRouteProcessor
import com.stadiamaps.ferrostar.core.AndroidTtsObserver
import com.stadiamaps.ferrostar.core.AndroidTtsStatusListener
import com.stadiamaps.ferrostar.core.CorrectiveAction
import com.stadiamaps.ferrostar.core.CustomRouteProvider
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.NavigationState
import com.stadiamaps.ferrostar.core.RouteDeviationHandler
import com.stadiamaps.ferrostar.core.SpokenInstructionObserver
import com.stadiamaps.ferrostar.core.http.OkHttpClientProvider
import com.stadiamaps.ferrostar.core.location.NavigationLocationProviding
import com.stadiamaps.ferrostar.core.location.SimulatedLocationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import okhttp3.OkHttpClient
import java.io.IOException
import org.json.JSONObject
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.guidance.RouteGuidance
import org.orbitmaps.app.location.DeadReckoningProvider
import org.orbitmaps.app.location.GpsLocationProvider
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.routing.OfflineRouteProvider
import org.orbitmaps.app.routing.OfflineRouter
import org.orbitmaps.app.routing.OnlineRouteProvider
import org.orbitmaps.app.routing.RoutingMode
import org.orbitmaps.app.settings.OnlineAccess
import org.orbitmaps.app.routing.ValhallaHttpServer
import org.orbitmaps.app.routing.ValhallaMobileEngine
import org.orbitmaps.app.stops.LegEnd
import org.orbitmaps.app.stops.RerouteWaypoints
import org.orbitmaps.app.stops.StopText
import uniffi.ferrostar.CourseFiltering
import uniffi.ferrostar.CourseOverGround
import uniffi.ferrostar.DeviationKind
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.NavigationControllerConfig
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteDeviationTracking
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.SpokenInstruction
import uniffi.ferrostar.TripState
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointAdvanceMode
import uniffi.ferrostar.WaypointKind
import uniffi.ferrostar.stepAdvanceDistanceEntryAndSnappedExit
import uniffi.ferrostar.stepAdvanceDistanceToEndOfStep
import java.time.Instant
import java.util.Locale
import org.orbitmaps.guidance.UnitSystem as GUnitSystem

/** Routing settings that require a new Ferrostar core when they change. */
data class RoutingConfig(
    val valhallaBaseUrl: String,
    val units: UnitSystem,
    val mode: RoutingMode = RoutingMode.ON_DEVICE,
    val costing: String = "auto",
)

/**
 * Lets one Ferrostar core follow either the GPS or the route simulator: the
 * core subscribes when a session starts, so the delegate is picked just before.
 *
 * Ferrostar always asks for its default interval (1 s); [fixIntervalMs], when
 * set, is asked of the delegate instead: the travel mode's GPS interval (2 s
 * on foot, `TravelMode.navigationFixIntervalMs`), so a walk wakes the GNSS
 * chip half as often.
 */
class SwitchingLocationProvider(
    var delegate: NavigationLocationProviding,
) : NavigationLocationProviding {
    @Volatile
    var fixIntervalMs: Long? = null

    override suspend fun lastLocation(): Location? = delegate.lastLocation()
    override fun locationUpdates(intervalMillis: Long): Flow<Location> =
        delegate.locationUpdates(fixIntervalMs ?: intervalMillis)
}

/**
 * The positions one Ferrostar core follows: [source]'s, only while that core's session is open
 * ([gate], nav/SessionGate), so a fix being processed when the trip ends or a new one replaces it
 * never reaches a destroyed session.
 *
 * [beforeFix] is told of each position just before Ferrostar processes it, on Ferrostar's
 * location coroutine and inside the gate (the reroute gate counts them, nav/RerouteGate; a step
 * the car has passed without Ferrostar noticing is left first, nav/StepCatchUp).
 */
class GatedLocationProvider(
    private val source: NavigationLocationProviding,
    val gate: SessionGate,
    private val beforeFix: (Location) -> Unit = {},
) : NavigationLocationProviding {
    override suspend fun lastLocation(): Location? = source.lastLocation()
    override fun locationUpdates(intervalMillis: Long): Flow<Location> =
        source.locationUpdates(intervalMillis).whileOpen(gate, beforeFix)
}

/**
 * Owns Ferrostar: route requests (on-device Valhalla over the region pack, or a
 * Valhalla HTTP endpoint when the user opts in), the navigation session (step
 * advance, off-route detection and automatic reroute run in Ferrostar's Rust
 * core, and reroutes use the same provider as the first request), spoken
 * instructions through Android TextToSpeech and the screen-off foreground service.
 */
class NavigationEngine(
    private val context: Context,
    private val http: OkHttpClient,
    private val gps: GpsLocationProvider,
) {
    /**
     * The GPS stream Ferrostar follows: real fixes untouched, plus estimated
     * positions along the route through short outages (tunnels), see
     * location/DeadReckoningProvider.
     */
    private val bridged = DeadReckoningProvider(gps, route = { currentRoute.value })

    /**
     * When an off-route position asks for a new route (nav/RerouteGate): not on one stray fix, never on
     * the last trip's position, and also when the car stays off its step (a passed turn not noticed).
     */
    private val rerouteGate = RerouteGate()

    /** Leaves a step the car has passed when Ferrostar's own step advance missed the turn (nav/StepCatchUp). */
    private val catchUp = StepCatchUp()

    /** The fix Ferrostar is processing now (its deviation is about the one before): what [OffRouteJudge] checks. */
    @Volatile
    private var latestFix: StepCatchUp.Probe? = null

    /** True while [beforeFix] passes steps: Ferrostar's state updates from that are no reroute question. */
    @Volatile
    private var catchingUp = false

    private val provider = SwitchingLocationProvider(bridged)
    val simulator = SimulatedLocationProvider(warpFactor = 1u)

    /**
     * The trip's current ETA slowdown factor ([EtaCorrection]): the view model computes it from the
     * car's pace each fix and stores it here, so the notification's arrival time eases toward reality
     * exactly as the on-screen trip bar does. Display only; 1.0 means no change. Reset for each new trip.
     */
    @Volatile
    var etaFactor: Double = 1.0

    // The guidance for the route being driven, for the notice's estimated lanes (none until it is built).
    private val serviceManager = NavigationServiceManager(
        context.applicationContext,
        // Sharp bends before a maneuver (RouteBends), said first by car and scooter: found once per route.
        bends = { currentRoute.value?.takeIf { tripMode.motorised }?.let(RouteBends::of) },
        // "Rerouting…" in place of the old route's turn, as on the turn card.
        reroute = { trip -> RerouteShown.line(reroutingShown(trip), rerouteFailedFlow.value) },
        guidance = { voiceGuidance?.takeIf { it.route === currentRoute.value } },
        etaFactor = { etaFactor },
    )

    private var config: RoutingConfig? = null
    /** Settings that changed during a session; applied when it ends. */
    private var pending: RoutingConfig? = null

    /** The online route provider of the current core (Routing → Always online), null on device. */
    @Volatile
    private var onlineTrip: OnlineTripRoutes? = null
    private val core = MutableStateFlow<FerrostarCore?>(null)

    /** Valhalla on the phone; one engine for the region routed last. */
    val offlineRouter = OfflineRouter(ValhallaMobileEngine)

    /** Border gateways of the installed regions, for trips across regions (routing/CrossRegionRouter). */
    private val gatewayStore = org.orbitmaps.app.routing.GatewayStore()

    /** Installed regions, for picking the routing tiles of a request (set by the view model). */
    @Volatile
    var offlineRegions: () -> List<InstalledRegion> = { emptyList() }

    /**
     * Ferrostar gets an HTTP client that refuses every call: it only uses it for HTTP route
     * providers, and both of ours make their own calls (on-device none, online through
     * [ValhallaHttpServer]), so this is a guard, not a code path.
     */
    private val noNetwork = OkHttpClientProvider(
        http.newBuilder().addInterceptor { throw IOException("Route requests make their own calls") }.build(),
    )

    private val tts: AndroidTtsObserver = AndroidTtsObserver(context.applicationContext, statusObserver = object : AndroidTtsStatusListener {
        override fun onTtsInitialized(tts: TextToSpeech?, status: Int) {
            if (status != TextToSpeech.SUCCESS || tts == null) return
            // Every prompt goes through [output] (audio focus, ordering), so its listener replaces
            // Ferrostar's: that one only gives back the focus Ferrostar itself asks for.
            tts.setOnUtteranceProgressListener(output.listener)
            // Called on the main thread, right after "Directions" (prepareVoice). Choosing the
            // language is a blocking call into the speech engine's process that loads the voice
            // (seconds with some engines), so it runs on the voice set-up thread, never here.
            VoiceLanguage.choose(Locale.getDefault().country, voiceSetup) { tts.setLanguage(it) }
            // Ready once the voice is chosen (queued behind it); a prompt held meanwhile is said then.
            binding.onInitialized(isCurrent = { this@NavigationEngine.tts.tts === tts })
        }

        override fun onTtsShutdownAndRelease() {}
        override fun onTtsSpeakError(utteranceId: String, status: Int) {}
    })

    /**
     * Speaks every prompt as navigation guidance, ducking other audio while it does (nav/VoiceOutput).
     * Only to an engine [binding] knows is ready: Ferrostar's own flag still reads "initialized"
     * after the engine was freed, and a newly bound engine refuses to speak.
     */
    private val output: VoiceOutput = VoiceOutput(context, engine = { tts.tts?.takeIf { binding.isReady } })

    /**
     * The one background thread for every call into the speech engine: the slow set-up calls
     * (language and voice loading) and speak, stop, mute and shutdown, which share the
     * engine's lock and would otherwise wait for a loading voice on the caller's thread.
     */
    private val voiceSetup = SpeechQueue()

    /**
     * Which speech engine the user chose (Settings › Voice & sound): the device's own voice
     * ([VoiceEngineKind.PLATFORM], the default and the fallback) or the offline neural one
     * ([VoiceEngineKind.NEURAL]). Set on the main thread; the app keeps it in its settings
     * (OrbitApp.keepSoundMode). The choice only takes effect at the next voice binding.
     */
    @Volatile
    var voiceEngine: VoiceEngineKind = VoiceEngineKind.DEFAULT

    /** Downloads and keeps the neural voice model (nav/NeuralVoiceStore); the voice model is fetched ahead of time, never while navigating. */
    val neuralVoiceStore = NeuralVoiceStore(java.io.File(context.applicationContext.filesDir, "voices"), http)

    /** The neural voice model this device uses (English first, else the device's language when a model exists). */
    val neuralVoiceModel: NeuralVoiceModel =
        NeuralVoiceModel.forLanguage(Locale.getDefault().toLanguageTag()) ?: NeuralVoiceModel.EN_US

    /**
     * The offline neural voice engine and the routing decision around it (nav/NeuralVoice,
     * nav/VoiceEngineChoice). It speaks only when preferred, loaded and not failed; otherwise the
     * platform voice ([output]) does, so a missing model or a failed load is never silence.
     */
    private val neural = NeuralVoice(context, neuralVoiceStore, neuralVoiceModel, preference = { voiceEngine })

    /** Route a prompt to whichever engine should speak now: the neural voice when active, else the platform voice. */
    private fun speakRouted(text: String, turn: Boolean) {
        if (neural.active()) {
            if (turn) neural.speakTurn(text) else neural.speakNotice(text)
        } else {
            output.speak(text, turn = turn)
        }
    }

    /** Stop both engines (whichever was speaking) and drop their queues. Speech thread. */
    private fun stopOutputs() {
        output.stop()
        neural.stop()
    }

    /**
     * Binding and freeing the speech engine, both on [voiceSetup] in the order asked, and the turn
     * prompt that comes before the engine is ready, said once it is (nav/VoiceBinding).
     *
     * Both engines are prepared: the platform voice always (the guaranteed fallback) and the neural
     * one when it is preferred and its model is installed ([NeuralVoice.prepare]); [speakRouted] then
     * sends each prompt to the one that should speak.
     */
    private val binding = VoiceBinding(
        queue = voiceSetup,
        startEngine = {
            tts.start()
            neural.prepare()
        },
        shutdownEngine = {
            tts.shutdown()
            neural.shutdown()
        },
        speakTurn = { text -> if (soundModeWanted.plays(SoundSource.TURN_PROMPT)) speakRouted(text, turn = true) },
        speakNotice = { text -> speakRouted(text, turn = false) },
    )

    /**
     * guidance-core's guidance for the route being navigated (phrasing, lanes,
     * landmarks from the road features ahead). The view model builds it off the
     * main thread once per route and reroute and hands it over here; the voice
     * only looks it up, so Ferrostar's location pipeline never waits for it.
     * Until it is there (or when it is for another route) Valhalla's text is spoken.
     */
    @Volatile
    var voiceGuidance: RouteGuidance? = null

    private val voiceText = VoiceText(
        units = { RouteGuidance.unitsFor(config?.units == UnitSystem.IMPERIAL, Locale.getDefault().country) },
        provided = { voiceGuidance },
        buildOnDemand = false,
        speedMps = { (core.value?.state?.value?.tripState as? TripState.Navigating)?.userLocation?.speed?.value },
        bends = { r -> if (tripMode.motorised) RouteBends.of(r) else null },
    )

    /**
     * Ferrostar decides when to speak (Valhalla's announcement points); what is said
     * comes from [VoiceText]: guidance-core's English phrasing, else Valhalla's text,
     * and never the same prompt twice.
     *
     * Ferrostar calls this on its own thread (and [stopAndClearQueue] from `stopNavigation`
     * on the caller's, often the main thread): the words are picked here (cheap, and keeps
     * [VoiceText]'s "said recently" state in call order), the speech engine is only called
     * on [voiceSetup].
     */
    private val voice = object : SpokenInstructionObserver by tts {
        override fun onSpokenInstructionTrigger(spokenInstruction: SpokenInstruction) {
            // While rerouting the prompt is for the route the car has left: not said (the card shows "Rerouting…").
            if (reroutingShown(core.value?.state?.value?.tripState as? TripState.Navigating)) return
            val text = voiceText.textFor(currentRoute.value, spokenInstruction) ?: return
            // Alerts only or muted: no turn is said, so the car's music is not ducked for it either.
            if (!soundModeWanted.plays(SoundSource.TURN_PROMPT)) return
            org.orbitmaps.app.car.CarAudio.onSpeak(context, text)
            binding.turnPrompt(text)
        }

        override fun stopAndClearQueue() {
            voiceSetup.execute {
                binding.dropHeld()
                stopOutputs()
            }
        }

        override fun setMuted(isMuted: Boolean) {
            soundMode = if (isMuted) SoundMode.MUTE else if (soundMode == SoundMode.MUTE) SoundMode.VOICE else soundMode
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: Flow<NavigationState> = core.flatMapLatest { it?.state ?: MutableStateFlow(NavigationState()) }
        // Back on the route: a reroute that failed earlier no longer matters ([rerouteFailed]).
        .onEach { s ->
            if (RerouteStatus.backOnRoute(s.tripState)) {
                rerouteFailedFlow.value = false
                rerouteAskedFlag = false
            }
        }
        // Guided again after a leg that ended at a stop ([completesLeg]).
        .onEach { s -> if (s.tripState is TripState.Navigating) legEnd = null }

    private val currentRoute = MutableStateFlow<Route?>(null)
    /** The route being navigated (replaced after a reroute). */
    val route: StateFlow<Route?> = currentRoute.asStateFlow()

    private val simulating = MutableStateFlow(false)
    val isSimulating: StateFlow<Boolean> = simulating.asStateFlow()

    @Volatile
    private var soundModeWanted = SoundMode.VOICE

    /**
     * What may be heard (nav/SoundMode): Voice, Alerts only or Mute. Set on the main thread. Leaving
     * Voice frees the speech engine the trip bound (what it was saying stops); back to Voice while a
     * route is guided binds it again (nav/VoiceLifecycle). Every change is handed to
     * [onSoundModeChange], which keeps it in the settings.
     */
    var soundMode: SoundMode
        get() = soundModeWanted
        set(value) {
            val from = soundModeWanted
            if (value == from) return
            soundModeWanted = value
            soundModeFlow.value = value
            when (VoiceLifecycle.onModeChange(from, value, routeActive = currentRoute.value != null, bound = binding.started)) {
                VoiceLifecycle.Change.BIND -> {
                    stopAlertLinger()
                    binding.prepare()
                }
                VoiceLifecycle.Change.FREE -> {
                    stopAlertLinger()
                    binding.release(before = { stopOutputs() })
                }
                VoiceLifecycle.Change.NONE -> Unit
            }
            onSoundModeChange(value)
        }

    /** Told each new [soundMode] (the app keeps it in its settings, so it lasts across trips). */
    @Volatile
    var onSoundModeChange: (SoundMode) -> Unit = {}

    private val soundModeFlow = MutableStateFlow(SoundMode.VOICE)

    /**
     * [soundMode] as a flow: the phone's speaker button, the car screen and the notification's
     * action all set the one mode, and each shows what the others set.
     */
    val soundModeState: StateFlow<SoundMode> = soundModeFlow.asStateFlow()

    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /** The engine was bound for a notice, not ahead of a trip: freed once idle ([alertLinger]). */
    private var boundForNotice = false

    private val alertLinger: Runnable = object : Runnable {
        override fun run() {
            if (!boundForNotice || !binding.started) return
            when (VoiceLifecycle.afterAlert(soundModeWanted, routeActive = currentRoute.value != null, speaking = !output.idle || !neural.idle)) {
                VoiceLifecycle.AfterAlert.KEEP -> boundForNotice = false
                VoiceLifecycle.AfterAlert.WAIT -> main.postDelayed(this, VoiceLifecycle.ALERT_LINGER_MS)
                VoiceLifecycle.AfterAlert.FREE -> {
                    boundForNotice = false
                    binding.release(before = { stopOutputs() })
                }
            }
        }
    }

    private fun stopAlertLinger() {
        boundForNotice = false
        main.removeCallbacks(alertLinger)
    }

    /** A notice is to be said: bind the engine for it when none is, and (re)start the linger that frees it (main thread). */
    private fun bindForNotice() {
        if (!binding.started) {
            binding.prepare()
            boundForNotice = true
        }
        if (boundForNotice) {
            main.removeCallbacks(alertLinger)
            main.postDelayed(alertLinger, VoiceLifecycle.ALERT_LINGER_MS)
        }
    }

    /**
     * Apply routing settings; a running session keeps its core until it ends, except that online
     * routing stops at once when the new settings no longer allow it (Private mode turned on,
     * Routing set to on device, the server cleared): the trip goes on, routed on the phone.
     */
    fun configure(next: RoutingConfig) {
        if (next == config && core.value != null) return
        val running = core.value
        // A trip being ended ([end]) counts as over, though its last fix may still be finishing.
        if (running != null && running.gate.isOpen && running.state.value.tripState is uniffi.ferrostar.TripState.Navigating) {
            if (OnlineTripRoutes.mustGoOnDevice(config, next)) onlineTrip?.goOnDevice()
            pending = next
            return
        }
        pending = null
        config = next
        // A core replaced after its trip completed still follows the GPS until its session ends.
        running?.takeIf { it.state.value.tripState !is TripState.Idle }?.let(::end)
        core.value = buildCore(next)
    }

    /**
     * A Ferrostar core for [next]'s settings. Every trip gets its own ([start]): a core starts a
     * session from the last position it saw, which an old core keeps from its previous trip or
     * simulation.
     */
    private fun buildCore(next: RoutingConfig): FerrostarCore {
        val adapter = OfflineRouteProvider.valhallaAdapter(next.costing, routeOptions(next.units))
        val isReroute = { explicitRequests.get() == 0 }
        val onDevice = {
            OfflineRouteProvider(
                router = offlineRouter,
                regions = { offlineRegions() },
                adapter = adapter,
                gateways = gatewayStore,
                isReroute = isReroute,
                units = next.units,
            )
        }
        val routes = when (next.mode) {
            RoutingMode.ON_DEVICE -> onDevice()
            // The same request Ferrostar's Valhalla provider sends; a server that never answers ends in an
            // error in the sheet (the call has a time limit), not an endless "Finding routes…". Moved to the
            // phone mid-trip when online routing is turned off ([configure]).
            RoutingMode.ONLINE -> OnlineTripRoutes(
                OnlineRouteProvider(adapter, ValhallaHttpServer(next.valhallaBaseUrl, http, OnlineAccess.NEUTRAL_USER_AGENT), isReroute),
                onDevice,
            )
        }
        onlineTrip = routes as? OnlineTripRoutes
        // This core's own gate: its session is ended only through [end], never while a fix, a
        // passed step or a new route is going into it (nav/SessionGate).
        lateinit var c: FerrostarCore
        val fixes = GatedLocationProvider(provider, SessionGate()) { fix -> beforeFix(c, fix) }
        // The notification service and the voice, which this core's session stops reaching once it is
        // ended, though its end may come a moment later (nav/SessionOutputs).
        val outputs = SessionOutputs(serviceManager, voice)
        c = FerrostarCore(
            // Reroutes in both modes go through the stops still ahead (never one already reached).
            customRouteProvider = TripStopsProvider(
                routes,
                trip = { tripWaypoints },
                explicit = { explicitRequests.get() > 0 },
                onReroute = { failure -> rerouteFailedFlow.value = failure != null },
            ),
            // Only HTTP route providers use Ferrostar's client; both providers here make their own calls.
            httpClient = noNetwork,
            locationProvider = fixes,
            navigationControllerConfig = controllerConfig(),
            foregroundServiceManager = outputs,
        )
        c.spokenInstructionObserver = outputs.voice
        c.deviationHandler = object : RouteDeviationHandler {
            override fun correctiveActionForDeviation(core: FerrostarCore, deviationInfo: DeviationKind, remainingWaypoints: List<Waypoint>): CorrectiveAction {
                if (catchingUp) return CorrectiveAction.DoNothing
                val completely = deviationInfo is DeviationKind.CompletelyOffRoute
                // Off the route by Ferrostar's measure, but the latest fix is inside the corridor: not counted,
                // so a reroute needs fixes off the route in a row (nav/OffRouteJudge, nav/RerouteGate).
                if (completely && !latestOffRoute(core)) return CorrectiveAction.DoNothing
                if (!rerouteGate.shouldReroute(completely)) return CorrectiveAction.DoNothing
                rerouteAskedFlag = true
                return CorrectiveAction.GetNewRoutes(remainingWaypoints)
            }
        }
        // Off-route: Ferrostar fetches new routes; take the first and remember it, so
        // the HUD gets the new steps and annotations, not just the new geometry.
        c.alternativeRouteProcessor = AlternativeRouteProcessor { owner, routes ->
            // Not once the trip has ended (the route would come back after End) or while it ends.
            owner.gate.ifOpen {
                // A reroute asked by a core a newer trip has replaced is not for that trip.
                if (owner !== core.value) return@ifOpen
                val first = routes.firstOrNull() ?: return@ifOpen
                currentRoute.value = first
                rerouteAskedFlag = false
                owner.replaceRoute(first, controllerConfig(tripMode))
            }
        }
        return c
    }

    /** The gate of this core's session ([buildCore], nav/SessionGate). */
    private val FerrostarCore.gate: SessionGate
        get() = (locationProvider as GatedLocationProvider).gate

    /** What this core's session reaches outside itself ([buildCore], nav/SessionOutputs). */
    private val FerrostarCore.outputs: SessionOutputs
        get() = foregroundServiceManager as SessionOutputs

    /**
     * Ends [c]'s session: Ferrostar's `stopNavigation` destroys it without waiting for a fix it is
     * processing, so it is called through the core's gate, after that fix and before any other.
     * The gate never makes this wait: with a fix in progress the session ends right after it, on
     * Ferrostar's thread, so what the end does to the notification service and the voice, which
     * the next trip shares, is done here and now ([SessionOutputs.detach]).
     */
    private fun end(c: FerrostarCore) {
        // Once per session: a second end (a stop, then a new trip, before the first end has run) has nothing left to do.
        if (!c.gate.isOpen) return
        c.outputs.detach()
        c.gate.close { c.stopNavigation() }
    }

    private val rerouteFailedFlow = MutableStateFlow(false)

    @Volatile
    private var rerouteAskedFlag = false

    /**
     * A new route was asked for on the route being followed (the reroute gate let a deviation
     * through) and the car has not been back on it since: the turn card may say "Rerouting…"
     * ([RerouteShown.card]). False again on a new route, back on the route, a new trip or its end.
     */
    val rerouteAsked: Boolean get() = rerouteAskedFlag

    /**
     * Is the car off its route by the app's own judgement, for [trip] (Ferrostar's state after a fix)?
     * Ferrostar's "completely off" with [OffRouteJudge] agreeing on the fix itself; measured only when
     * Ferrostar finds the car off, which is rare, so nothing is computed on an ordinary fix.
     */
    fun judgesOffRoute(trip: TripState.Navigating): Boolean {
        if (!HudState.offRoute(trip.deviation)) return false
        val u = trip.userLocation
        val fix = StepCatchUp.Probe(
            position = LngLat(u.coordinates.lng, u.coordinates.lat),
            accuracyM = u.horizontalAccuracy.takeIf { it.isFinite() && it > 0 },
            courseDeg = u.courseOverGround?.degrees?.toDouble(),
            speedMps = u.speed?.value,
        )
        return OffRouteJudge.isOff(stepLines(trip.remainingSteps), fix, tripMode.offRouteThresholdM)
    }

    /** The new route asked for by [rerouteFrom], while it is being worked out. */
    @Volatile
    private var parallelJob: Job? = null
    private val parallelScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    /** A new route asked for by [rerouteFrom] is on its way: the turn card says "Rerouting…" meanwhile. */
    val parallelRerouting: Boolean get() = parallelJob?.isActive == true

    /** A new route is on its way, Ferrostar's own or one from [rerouteFrom]: no other is asked for. */
    val rerouting: Boolean get() = parallelRerouting || core.value?.isCalculatingNewRoute == true

    /**
     * The turn card's "Rerouting…" ([RerouteShown.card]) for [trip], Ferrostar's latest state: the
     * notification, the car screen and the voice follow it, so none of them gives the old route's turn.
     */
    fun reroutingShown(trip: TripState.Navigating?): Boolean =
        RerouteShown.card(rerouting, rerouteAskedFlag) { trip != null && judgesOffRoute(trip) }

    /**
     * A new route now from [from], heading [bearingDeg], to the trip's stops and destination: the car is
     * on a road beside its route (a service road, the road under a flyover the route takes;
     * nav/ParallelRoads), closer to it than Ferrostar's off-route distance, so Ferrostar would not
     * notice for a long while. [from] lies on that road, so the new route starts on it and not on
     * the route the car left. Asked the way Ferrostar asks for its own reroutes (the same provider,
     * the stops still ahead, [TripStopsProvider]); the answer replaces the route as Ferrostar's do.
     * False when nothing was asked (no trip, or a new route already on its way).
     */
    fun rerouteFrom(from: LngLat, bearingDeg: Double, speedMps: Double?): Boolean {
        val c = core.value ?: return false
        val trip = c.state.value.tripState as? TripState.Navigating ?: return false
        if (rerouting) return false
        val route = currentRoute.value ?: return false
        val start = UserLocation(
            coordinates = GeographicCoordinate(from.lat, from.lon),
            horizontalAccuracy = 5.0,
            courseOverGround = CourseOverGround(((bearingDeg % 360 + 360) % 360).toInt().toUShort(), 10u),
            timestamp = Instant.now(),
            speed = null,
        )
        val waypoints = trip.remainingWaypoints
        rerouteAskedFlag = true
        parallelJob = parallelScope.launch {
            val routes = try {
                withContext(Dispatchers.IO) { c.getRoutes(start, waypoints) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // TripStopsProvider has said so ([rerouteFailed]); Ferrostar's own reroute takes over if the car
                // goes on away from the route.
                return@launch
            }
            // Not once the trip has ended, nor while it ends (nav/SessionGate).
            c.gate.ifOpen {
                // A newer trip, or a route that changed meanwhile (Ferrostar rerouted by itself): this one is stale.
                if (core.value !== c || currentRoute.value !== route) return@ifOpen
                val first = routes.firstOrNull() ?: return@ifOpen
                currentRoute.value = first
                rerouteAskedFlag = false
                c.replaceRoute(first, controllerConfig(tripMode))
            }
        }
        return true
    }

    /**
     * Ferrostar's last reroute of this trip found no route (outside the downloaded regions with no
     * online server, say). It keeps trying on its own schedule; the turn card says so meanwhile
     * instead of an endless "Rerouting…". False again on a new route, a new trip or its end.
     */
    val rerouteFailed: StateFlow<Boolean> = rerouteFailedFlow.asStateFlow()

    /**
     * The stops still to reach on the trip, then its destination (empty outside a trip, or
     * for one without stops). Reroutes on the phone's routing data keep these, so a stop
     * already passed is never added again ([RerouteWaypoints]). Set by the view model.
     */
    @Volatile
    var tripWaypoints: List<LngLat> = emptyList()

    /** Route requests made by the app (not Ferrostar's own reroutes) in flight: they carry their own stops. */
    private val explicitRequests = java.util.concurrent.atomic.AtomicInteger()

    /** Where routes come from with the current settings. */
    val mode: RoutingMode get() = if (onlineTrip?.onPhone == true) RoutingMode.ON_DEVICE else config?.mode ?: RoutingMode.ON_DEVICE

    /**
     * Up to three routes from [origin] to [destination] (Valhalla's best plus alternates).
     *
     * Runs on [Dispatchers.IO] whoever calls it: Ferrostar's `getRoutes` does its
     * work on the caller's thread, and with the online server ([RoutingMode.ONLINE])
     * that is reading the whole HTTP answer and parsing it (megabytes of OSRM JSON
     * for a long route), which must never happen on the main thread. Cancelling
     * the caller cancels the HTTP call.
     *
     * [via] are the stops between the start and the destination, in order (all break
     * waypoints: the route has one leg per stop).
     */
    suspend fun routes(origin: LngLat, courseDeg: Double?, destination: LngLat, via: List<LngLat> = emptyList()): List<Route> = withContext(Dispatchers.IO) {
        val c = core.value ?: error("Routing is not configured")
        val start = UserLocation(
            coordinates = GeographicCoordinate(origin.lat, origin.lon),
            horizontalAccuracy = 10.0,
            courseOverGround = courseDeg?.let { CourseOverGround(((it % 360 + 360) % 360).toInt().toUShort(), 30u) },
            timestamp = Instant.now(),
            speed = null,
        )
        val waypoints = (via + destination).map { Waypoint(GeographicCoordinate(it.lat, it.lon), WaypointKind.BREAK) }
        explicitRequests.incrementAndGet()
        try {
            c.getRoutes(start, waypoints)
        } finally {
            explicitRequests.decrementAndGet()
        }
    }

    /**
     * Bind the text-to-speech engine early (it takes a moment). A turn prompt that comes before it
     * is ready is held and said once it is ([VoiceBinding]), so the first instruction is not lost.
     */
    fun prepareVoice() {
        // Alerts only and Mute bind nothing ahead: an alert binds the engine when it comes (VoiceLifecycle).
        if (!VoiceLifecycle.bindAhead(soundModeWanted)) return
        stopAlertLinger()
        binding.prepare()
    }

    /** The travel mode of the trip being guided: its off-route and end-of-route distances ([controllerConfig]). */
    @Volatile
    private var tripMode: TravelMode = TravelMode.DEFAULT

    /**
     * @param fixIntervalMs the GPS interval for this trip (the travel mode's); the
     *   simulator keeps its own pace.
     * @param mode the trip's travel mode, for Ferrostar's off-route and arrival distances.
     * @param nextLeg the next leg of a trip followed without its screen ([continueUnattended]), which
     *   stays that watch's.
     */
    fun start(
        route: Route,
        simulate: Boolean,
        destinationName: String?,
        fixIntervalMs: Long = GpsLocationProvider.MIN_INTERVAL_MS,
        mode: TravelMode = TravelMode.DEFAULT,
        nextLeg: Boolean = false,
    ) {
        // Settings changed during the trip (or leg) this one replaces are this one's (Private mode turned on meanwhile, say):
        // the next leg of a trip gets a new core too, which must not go back to the online server.
        pending?.let {
            config = it
            pending = null
        }
        val cfg = config ?: return
        val old = core.value ?: return
        // A new trip is nobody's until its starter says so (the car marks its own after this).
        if (!nextLeg) {
            unattended?.cancel()
            unattended = null
            followsStops = false
            org.orbitmaps.app.car.CarTrips.end()
        }
        prepareVoice()
        // A new trip starts with no ETA correction; a next leg keeps what the trip has eased to.
        if (!nextLeg) etaFactor = 1.0
        NavigationServiceManager.destinationName = destinationName
        // The trip (or leg) this one replaces ends first, before its route, its position source or
        // the core change under it: a fix or a reroute of its own in progress is let finish, and none
        // reaches it afterwards (nav/SessionGate).
        if (old.state.value.tripState !is TripState.Idle) end(old)
        if (simulate) {
            simulator.setRoute(route)
            provider.delegate = simulator
            provider.fixIntervalMs = null
        } else {
            provider.delegate = bridged
            provider.fixIntervalMs = fixIntervalMs.coerceAtLeast(GpsLocationProvider.MIN_INTERVAL_MS)
        }
        simulating.value = simulate
        voiceText.reset()
        currentRoute.value = route
        // Ferrostar starts the session from the last position its core saw: with the old core that is
        // the previous trip's end, or how far a simulation got, and the first prompt would be one for
        // there (said at once, then never at its own turn). A fresh core starts at the route's start.
        val c = buildCore(cfg)
        core.value = c
        rerouteFailedFlow.value = false
        rerouteAskedFlag = false
        parallelJob?.cancel()
        rerouteGate.startSession()
        catchUp.reset()
        latestFix = null
        tripMode = mode
        c.startNavigation(route, controllerConfig(mode))
    }

    /**
     * A fix is about to be processed by Ferrostar (on its location coroutine, so nothing else
     * changes its state meanwhile): count it for the reroute gate, keep it for [OffRouteJudge],
     * and leave the steps the car has already passed ([StepCatchUp]) so Ferrostar measures the
     * fix against the step it is on.
     */
    private fun beforeFix(c: FerrostarCore, location: Location) {
        rerouteGate.onFix()
        val fix = StepCatchUp.Probe(
            position = LngLat(location.longitude, location.latitude),
            accuracyM = if (location.hasAccuracy()) location.accuracy.toDouble() else null,
            courseDeg = if (location.hasBearing()) location.bearing.toDouble() else null,
            speedMps = if (location.hasSpeed()) location.speed.toDouble() else null,
        )
        latestFix = fix
        val trip = c.state.value.tripState as? TripState.Navigating ?: return
        val n = catchUp.onFix(stepLines(trip.remainingSteps, CATCH_UP_STEPS), fix)
        if (n <= 0) return
        catchingUp = true
        try {
            repeat(n) { c.advanceToNextStep() }
        } finally {
            catchingUp = false
        }
    }

    /** Is the fix Ferrostar is processing outside the corridor of the route still ahead ([OffRouteJudge])? */
    private fun latestOffRoute(c: FerrostarCore): Boolean {
        val fix = latestFix ?: return true
        val trip = c.state.value.tripState as? TripState.Navigating ?: return true
        return OffRouteJudge.isOff(stepLines(trip.remainingSteps), fix, tripMode.offRouteThresholdM)
    }

    /** Was Ferrostar's user location stamped [time] dead-reckoned through a GPS outage (not measured)? */
    fun isEstimated(time: Instant): Boolean = bridged.isEstimated(time.toEpochMilli())

    fun setSimulationSpeed(warp: Int) {
        simulator.warpFactor = warp.coerceIn(1, 8).toUInt()
    }

    /**
     * One-off spoken notice (a speed camera ahead, a stop, an average-speed check, a reminder, free
     * drive), when the sound mode lets [source] be heard (nav/SoundMode). Spoken as guidance like the
     * turn prompts (other audio ducks, nothing is said into a call), and queued behind them: a turn
     * prompt that comes while a notice is being said goes first (nav/PromptQueue). With no engine
     * bound (Alerts only binds none ahead) one is bound for it and the notice is said once it is ready.
     */
    fun say(text: String, source: SoundSource) {
        if (!soundModeWanted.plays(source)) return
        org.orbitmaps.app.car.CarAudio.onSpeak(context, text)
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) bindForNotice() else main.post { bindForNotice() }
        // A call into the speech engine: on the voice set-up thread, never on the main thread.
        voiceSetup.execute {
            if (soundModeWanted.plays(source)) binding.notice(text)
        }
    }

    /** One tone ([SoundSource.OVER_LIMIT_TONE], [SoundSource.ARRIVAL_CHIME]) when the sound mode lets it be heard. */
    fun tone(source: SoundSource) {
        if (!soundModeWanted.plays(source)) return
        if (source == SoundSource.ARRIVAL_CHIME) Chime.arrive(context) else Chime.play(context)
    }

    fun stop() {
        // First, so nothing of the trip (a fix, a passed step, a reroute's new route) reaches its session
        // or the route below once this has cleared them (nav/SessionGate).
        core.value?.let(::end)
        // However the trip ended, it is no longer the car's to end.
        org.orbitmaps.app.car.CarTrips.end()
        currentRoute.value = null
        tripWaypoints = emptyList()
        legEnd = null
        voiceText.reset()
        rerouteFailedFlow.value = false
        rerouteAskedFlag = false
        parallelJob?.cancel()
        simulating.value = false
        provider.delegate = bridged
        provider.fixIntervalMs = null
        pending?.let(::configure)
    }

    /**
     * Stop asked from outside the phone's screen (the notification's Stop, the car's Stop or the car host).
     * A trip the phone's screen guides ends through Ferrostar, whose Idle the screen turns into its own
     * End; a trip no phone screen guides (started from the car, or its screen went away) has nobody to do
     * that, so it ends here: route cleared, the car's trip and the speech engine freed.
     */
    fun requestStop() {
        if (!org.orbitmaps.app.car.CarTrips.owned && unattended == null) {
            // Ferrostar's stop, through the session's gate (nav/SessionGate); nothing when no trip runs.
            core.value?.takeIf { it.state.value.tripState !is TripState.Idle }?.let(::end)
            return
        }
        voiceGuidance = null
        stop()
    }

    /** Watches a trip whose screen went away ([continueUnattended]); null when there is none. */
    private var unattended: Job? = null
    private val unattendedScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    /**
     * The phone's screen went away during its trip (the picture-in-picture window closed, Orbit swiped
     * from Recents): guidance goes on with the voice and the notification, as a trip started from the car
     * screen does, and the engine ends it itself, at the destination in [mode] (saying the arrival) or from
     * the notification's Stop ([requestStop]). Once it has ended the speech engine and the router are freed,
     * a little later so the arrival is heard ([shutdown]). A new trip ([start]) takes over.
     *
     * At a stop, where Ferrostar completes the leg ([completesLeg]), the trip goes on through the stops
     * still ahead, as on the phone's screen; with no route on from there it ends, and says so.
     */
    fun continueUnattended(mode: TravelMode) {
        if (currentRoute.value == null) {
            shutdown()
            return
        }
        if (unattended != null) return
        followsStops = true
        unattended = unattendedScope.launch {
            var step: Unattended
            do {
                step = combine(state, currentRoute) { s, r -> unattendedStep(r != null, s.tripState, mode, ::completesLeg) }
                    .first { it != Unattended.GOES_ON }
            } while (step == Unattended.LEG_END && nextLeg(mode))
            when (step) {
                Unattended.ARRIVED -> {
                    stop()
                    say(Arrival.SPOKEN, SoundSource.ARRIVAL)
                }
                // No route on from the stop (a Stop meanwhile has ended the trip already).
                Unattended.LEG_END -> if (currentRoute.value != null) {
                    stop()
                    say(StopText.LEG_FAILED_SPOKEN, SoundSource.LEG_FAILED)
                }
                else -> Unit
            }
            followsStops = false
            delay(VOICE_RELEASE_AFTER_END_MS)
            unattended = null
            // Nothing new started meanwhile (a trip, or a free drive that speaks its warnings).
            if (currentRoute.value == null && org.orbitmaps.app.drive.DriveNotices.free.value == null) shutdown()
        }
    }

    /**
     * Free the text-to-speech binding when a trip is not running (the app went to the
     * background outside navigation). The bound speech-engine service and its process
     * otherwise stay resident for the whole app session once the first trip has bound them.
     * The next [prepareVoice]/[start] re-binds a fresh engine ahead of the first spoken step,
     * so no instruction is lost. Never call this while navigating: the voice must keep
     * working backgrounded and with the screen off.
     *
     * The engine shuts down on the speech thread, after any speech still queued (the same
     * ordering as [shutdown]); the queue stays open, so a later [prepareVoice] can use it.
     */
    fun releaseVoice() {
        stopAlertLinger()
        binding.release(before = { stopOutputs() })
    }

    /**
     * The screen that owns the engine went away (the phone's view model was cleared): end the
     * trip, free the speech engine and close the on-device router. The engine is the app's
     * (`OrbitApp.navigation`) and outlives the screen, so it stays usable: the speech queue is
     * left open (the next [prepareVoice] binds a fresh speech engine; closing the queue would
     * silence every later trip in this process) and the router reopens on the next request.
     */
    fun shutdown() {
        stop()
        releaseVoice()
        // Non-blocking, and safe against a request in flight: the open engine is closed once that
        // request has finished, and one opened by a later request is left open (OfflineRouter.close).
        offlineRouter.close()
    }

    /** Where Ferrostar completed a leg at a stop of a trip without its screen, and the waypoints on from there. */
    private class LegEndAt(val from: LngLat, val onward: List<LngLat>)

    /** Set from the Complete that ended a leg at a stop until the next leg is guided, the trip stops or a new one starts. */
    @Volatile
    private var legEnd: LegEndAt? = null

    /** A trip without its screen is followed here ([continueUnattended]): it goes on at its stops by itself. */
    @Volatile
    private var followsStops = false

    /**
     * Is [complete] Ferrostar's Complete at a stop of a trip followed without its screen
     * ([continueUnattended])? Then the trip goes on to its next leg instead of ending
     * ([LegEnd.onward]). Decided once and kept until the next leg is guided, so this engine and
     * the diary ([org.orbitmaps.app.trip.TripKeeper]) agree whichever asks first.
     */
    fun completesLeg(complete: TripState.Complete): Boolean {
        if (legEnd != null) return true
        if (!followsStops) return false
        val here = LngLat(complete.userLocation.coordinates.lng, complete.userLocation.coordinates.lat)
        val onward = LegEnd.onward(tripWaypoints, here) ?: return false
        legEnd = LegEndAt(here, onward)
        return true
    }

    /**
     * The next leg of a trip followed without its screen, from the stop Ferrostar completed at ([legEnd]),
     * found as the phone's screen finds it (the stops still ahead, then the end). False when there is
     * no route on (asked twice), or the trip was stopped meanwhile.
     */
    private suspend fun nextLeg(mode: TravelMode): Boolean {
        val at = legEnd ?: return false
        var route: Route? = null
        for (attempt in 0 until 2) {
            if (attempt > 0) delay(LEG_RETRY_MS)
            route = try {
                routes(at.from, null, at.onward.last(), at.onward.dropLast(1)).firstOrNull()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (route != null || currentRoute.value == null) break
        }
        if (route == null || currentRoute.value == null) return false
        tripWaypoints = RerouteWaypoints.trip(at.onward.dropLast(1), at.onward.last(), null)
        start(route, simulating.value, NavigationServiceManager.destinationName, provider.fixIntervalMs ?: GpsLocationProvider.MIN_INTERVAL_MS, mode, nextLeg = true)
        say(StopText.REACHED_SPOKEN, SoundSource.STOP_REACHED)
        return true
    }

    /** Where a trip without a screen stands ([continueUnattended]): [LEG_END] is a leg ended at a stop ([completesLeg]). */
    enum class Unattended { GOES_ON, ARRIVED, LEG_END, ENDED }

    companion object {
        /** The steps [StepCatchUp] looks at: the current one and the next few. */
        private const val CATCH_UP_STEPS = 9

        /** The geometry of the first [limit] of [steps]. */
        fun stepLines(steps: List<RouteStep>, limit: Int = Int.MAX_VALUE): List<List<LngLat>> =
            steps.asSequence().take(limit).map { s -> s.geometry.map { LngLat(it.lng, it.lat) } }.toList()

        /** A leg that ended at a stop with no route on is asked once more after this. */
        const val LEG_RETRY_MS = 3_000L

        /**
         * A trip without a screen: [routeSet] false once something stopped it (the notification's Stop);
         * arrived within [mode]'s radius with no turn left, or completed by Ferrostar at the destination;
         * completed at a stop ([legEnd]) it goes on to the next leg; else it goes on.
         */
        fun unattendedStep(routeSet: Boolean, trip: TripState, mode: TravelMode, legEnd: (TripState.Complete) -> Boolean = { false }): Unattended = when {
            !routeSet -> Unattended.ENDED
            trip is TripState.Complete -> if (legEnd(trip)) Unattended.LEG_END else Unattended.ARRIVED
            trip is TripState.Navigating && Arrival.arrived(mode, trip.progress.distanceRemaining, trip.remainingSteps) -> Unattended.ARRIVED
            else -> Unattended.GOES_ON
        }

        /**
         * Whether to free the speech engine now: only when the app is backgrounded and no trip
         * is running. While navigating the engine must stay bound (voice continues backgrounded
         * and screen-off); in the foreground it is kept ready for the next trip.
         */
        fun shouldReleaseVoice(backgrounded: Boolean, navigating: Boolean): Boolean = backgrounded && !navigating

        /**
         * Whether a drive may still speak, so the speech engine must stay bound ([shouldReleaseVoice]'s
         * `navigating`): a trip on the phone that has not arrived, any trip the engine runs (one started
         * from the car screen too, which the phone's trip state does not show), or a free drive on the
         * phone or the car (its camera warnings are spoken). A trip on its arrival screen speaks no more.
         */
        fun voiceInUse(phoneTrip: Boolean, arrived: Boolean, engineTrip: Boolean, freeDrive: Boolean): Boolean =
            (phoneTrip && !arrived) || engineTrip || freeDrive

        /**
         * A trip or free drive that ended while Orbit was not on screen frees the speech engine this
         * long after, so the last words (the arrival) are not cut off.
         */
        const val VOICE_RELEASE_AFTER_END_MS = 30_000L

        /** Off the route once a fix with at most 25 m accuracy lies farther than the mode's distance from it. */
        fun deviationTracking(mode: TravelMode): RouteDeviationTracking =
            RouteDeviationTracking.StaticThreshold(25u, mode.offRouteThresholdM)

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

        /**
         * Ferrostar's settings for a trip in [mode]: the off-route distance and the end of the
         * route follow the mode ([TravelMode.offRouteThresholdM], [TravelMode.endOfRouteAdvanceM];
         * a car's are 50 m and 25 m). The accuracy limits (25 m, 32 m) are the same for every mode:
         * dead-reckoned positions stay above them (location/fusion/DeadReckoner).
         *
         * A step is left once a fix has come within 30 m of its maneuver point and the fix,
         * snapped onto this step and the next, lies 5 m past it: a fix beside the road before
         * the turn (GPS noise sideways) never moves guidance on early. A turn no fix came close
         * to is left by [StepCatchUp].
         */
        fun controllerConfig(mode: TravelMode = TravelMode.DEFAULT) = NavigationControllerConfig(
            waypointAdvance = WaypointAdvanceMode.WaypointWithinRange(100.0),
            stepAdvanceCondition = stepAdvanceDistanceEntryAndSnappedExit(30u, 5u, 32u),
            arrivalStepAdvanceCondition = stepAdvanceDistanceToEndOfStep(mode.endOfRouteAdvanceM.toUShort(), 32u),
            routeDeviationTracking = deviationTracking(mode),
            snappedLocationCourseFiltering = CourseFiltering.SNAP_TO_ROUTE,
        )
    }
}

/**
 * Wraps the on-device route provider: a request Ferrostar makes by itself (a reroute) goes
 * through the stops still to reach on the trip ([trip]: stops, then the destination) instead
 * of the waypoints Ferrostar passes, so a stop already reached is never asked for again and
 * the ones ahead are never lost. Requests made by the app ([explicit]) pass through unchanged.
 *
 * Ferrostar only logs a reroute that fails, so [onReroute] hears how each of its own requests
 * ended: null for routes, else the error (rethrown, so Ferrostar handles it as before). The app's
 * requests report their errors themselves.
 */
class TripStopsProvider(
    private val inner: CustomRouteProvider,
    private val trip: () -> List<LngLat>,
    private val explicit: () -> Boolean,
    private val onReroute: (Throwable?) -> Unit = {},
) : CustomRouteProvider {
    override suspend fun getRoutes(userLocation: UserLocation, waypoints: List<Waypoint>): List<Route> {
        val asked = waypoints.map { LngLat(it.coordinate.lng, it.coordinate.lat) }
        val isExplicit = explicit()
        val chosen = RerouteWaypoints.choose(asked, trip(), isExplicit)
        val request = if (chosen === asked) waypoints else chosen.map { Waypoint(GeographicCoordinate(it.lat, it.lon), WaypointKind.BREAK) }
        if (isExplicit) return inner.getRoutes(userLocation, request)
        val routes = try {
            inner.getRoutes(userLocation, request)
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            onReroute(e)
            throw e
        }
        onReroute(if (routes.isEmpty()) NoRouteFound else null)
        return routes
    }

    /** A reroute that came back with no route at all. */
    object NoRouteFound : Exception("No route found")
}

/**
 * The words for Ferrostar's spoken prompts. Ferrostar still decides when to
 * speak (Valhalla's announcement points, unchanged); this picks what is said:
 *
 *  - guidance-core's English phrase for the maneuver the prompt belongs to
 *    ([RouteGuidance.instruction]: the driver's units, lane advice matching
 *    the lane strip, "Then …" for close maneuvers, landmarks from the road
 *    features along the route), at the prompt's trigger distance, except the
 *    last prompt before a maneuver (or one a few seconds away at the current
 *    speed), which is the at-the-maneuver form with no distance: "In 500
 *    metres, bear right … Bear right" ([atManeuver]);
 *  - Valhalla's own text when guidance-core has no phrase (the prompt is not
 *    on the route's steps, or building the guidance failed), without its
 *    "Then You will arrive" tail ([tidyRouterText]);
 *  - a sharp bend of the road still ahead of the prompt ([RouteBends]) said first, on the
 *    same prompt: "Follow the road right, then in 200 metres, turn left" ([BendCue.spoken]);
 *  - nothing when the same words for the same maneuver were spoken within
 *    the last [REPEAT_WINDOW_MS] (two of Valhalla's prompts that read the
 *    same once rephrased, or the first prompt after a reroute repeating the
 *    last one before it).
 *
 * In the app the guidance comes ready-made from the view model ([provided]);
 * a prompt is then a lookup and a few string operations. Thread-safe:
 * Ferrostar calls from its own coroutine.
 */
class VoiceText(
    private val units: () -> GUnitSystem,
    private val features: () -> List<RouteFeature> = { emptyList() },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /** Guidance built elsewhere (off the caller's thread); used when it is for the same route. */
    private val provided: () -> RouteGuidance? = { null },
    /** Build the guidance here when none is provided. Off in the app: building is too slow for Ferrostar's callback. */
    private val buildOnDemand: Boolean = true,
    /** The current speed (m/s), null when unknown: a prompt a few seconds from the maneuver drops the distance. */
    private val speedMps: () -> Double? = { null },
    /** The route's sharp bends, null when they are not said (on foot, by bike). */
    private val bends: (Route) -> RouteBends? = { RouteBends.of(it) },
) {
    private var builtFor: Route? = null
    private var builtFeatures: List<RouteFeature>? = null
    private var builtUnits: GUnitSystem? = null
    private var guidance: RouteGuidance? = null
    private val recent = ArrayDeque<Pair<String, Long>>()

    /** Forget what was spoken and the cached guidance (a new trip). */
    @Synchronized
    fun reset() {
        recent.clear()
        guidance = null
        builtFor = null
        builtFeatures = null
        builtUnits = null
    }

    /** The text to speak for [instruction] on [route], or null when it was just said. */
    @Synchronized
    fun textFor(route: Route?, instruction: SpokenInstruction): String? {
        val (key, text) = phrase(route, instruction)
        val now = clock()
        recent.removeAll { now - it.second > REPEAT_WINDOW_MS }
        if (recent.any { it.first == key }) return null
        recent.addLast(key to now)
        while (recent.size > RECENT_MAX) recent.removeFirst()
        return text
    }

    /** The words for [instruction] and a key naming the maneuver they are for. */
    @Synchronized
    fun phrase(route: Route?, instruction: SpokenInstruction): Pair<String, String> {
        val fallback = tidyRouterText(instruction.text)
        val i = route?.steps?.indexOfFirst { s -> s.spokenInstructions.any { it.utteranceId == instruction.utteranceId } } ?: -1
        if (route == null || i < 0) return "?|$fallback" to fallback
        val step = route.steps[i]
        val end = step.geometry.lastOrNull()
        val where = if (end != null) String.format(Locale.ROOT, "%.4f,%.4f", end.lat, end.lng) else "#$i"
        val spoken = guidanceFor(route)?.let { g ->
            runCatching {
                val distance = instruction.triggerDistanceBeforeManeuver
                // The banner showing at that distance: its lanes are the strip on screen.
                val visual = step.visualInstructions.lastOrNull { it.triggerDistanceBeforeManeuver >= distance }
                    ?: step.visualInstructions.firstOrNull()
                val lanes = (visual?.subContent?.laneInfo ?: visual?.primaryContent?.laneInfo).orEmpty()
                    .map { Lane(it.directions, it.active, it.activeDirection) }
                val said = if (atManeuver(step, instruction, speedMps())) null else distance
                g.instruction(i, said, g.lanes(i, g.closedLanes(i, lanes)), route.steps.getOrNull(i + 1)?.distance)?.spoken
            }.getOrNull()
        }?.takeIf { it.isNotBlank() } ?: fallback
        // Said while a sharp bend is still between the prompt and the maneuver: the bend first.
        val bend = runCatching { bends(route)?.ahead(i, instruction.triggerDistanceBeforeManeuver) }.getOrNull()
        val said = if (bend != null) BendCue.spoken(bend, spoken) else spoken
        return "$where|$said" to said
    }

    private fun guidanceFor(route: Route): RouteGuidance? {
        provided()?.takeIf { it.route === route }?.let { return it }
        if (!buildOnDemand) return null
        val f = features()
        val u = units()
        if (route !== builtFor || f !== builtFeatures || u != builtUnits) {
            guidance = runCatching { RouteGuidance.build(route, u, features = f.map { it.feature }) }.getOrNull()
            builtFor = route
            builtFeatures = f
            builtUnits = u
        }
        return guidance
    }

    companion object {
        /** The same words for the same maneuver are not said again within this time. */
        const val REPEAT_WINDOW_MS = 120_000L
        private const val RECENT_MAX = 8

        /** A prompt this close in time to the maneuver says what to do now, with no distance. */
        const val NOW_SECONDS = 8.0

        /**
         * Whether [instruction] is said in the at-the-maneuver form ("Bear right", no distance).
         *
         * Valhalla's last prompt before a maneuver comes 100–200 m out (earlier on fast roads);
         * read as "In 100 metres, bear right" it sounds like one more early warning, and the
         * driver hears no "now". So the step's last prompt (the lowest trigger distance) is the
         * at-the-maneuver form, as Valhalla words it itself, unless the router's own words for it
         * carry a distance ("In 1 kilometer, …", "Continue for 2 kilometers": a step with one far
         * prompt only). Any prompt within [NOW_SECONDS] at [speedMps] is said that way too.
         */
        fun atManeuver(step: RouteStep, instruction: SpokenInstruction, speedMps: Double?): Boolean {
            val d = instruction.triggerDistanceBeforeManeuver
            if (speedMps != null && speedMps > MIN_MOVING_MPS && d / speedMps < NOW_SECONDS) return true
            val last = step.spokenInstructions.minByOrNull { it.triggerDistanceBeforeManeuver } ?: return false
            if (last.utteranceId != instruction.utteranceId) return false
            return !routerSaysDistance(instruction.text)
        }

        /** Below this the car is standing or creeping: the time rule says nothing. */
        private const val MIN_MOVING_MPS = 2.0

        private val DISTANCE_LEAD = Regex("""^\s*(In\s[^,]{1,30},|Continue for\s)""", RegexOption.IGNORE_CASE)

        /** Valhalla's English text that starts with a distance ("In 500 meters, …", "Continue for 2 kilometers."). */
        fun routerSaysDistance(text: String): Boolean = DISTANCE_LEAD.containsMatchIn(text)

        private val THEN_ARRIVE = Regex("""\s*\bThen,?\s+(You will arrive|You have arrived|You are arriving|Your destination)[^.]*\.?""")
        private val THEN_WORD = Regex("""\bThen ([A-Z])(?=[a-z])""")

        /**
         * Valhalla's text as spoken when guidance-core has none: its "Then You will arrive at your
         * destination" tail is dropped (the arrival has its own prompt), and the clause after "Then"
         * starts in lower case ("Then turn left", not "Then Turn left").
         */
        fun tidyRouterText(text: String): String {
            val trimmed = THEN_ARRIVE.replace(text, "").trim()
            return THEN_WORD.replace(trimmed) { "Then " + it.groupValues[1].lowercase() }.ifBlank { text }
        }
    }
}
