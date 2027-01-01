package org.orbitmaps.app

import android.app.Application
import android.location.Location
import android.os.PowerManager
import android.os.SystemClock
import android.telephony.TelephonyManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.stadiamaps.ferrostar.core.NavigationState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.orbitmaps.app.drive.DriveNotices
import org.orbitmaps.app.drive.FreeDriveController
import org.orbitmaps.app.drive.LaunchAction
import org.orbitmaps.app.drive.LaunchPlan
import org.orbitmaps.app.drive.LaunchRouting
import org.orbitmaps.app.drive.NotificationCards
import org.orbitmaps.app.drive.RoadHere
import org.orbitmaps.app.features.RoadFeatures
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.inBbox
import org.orbitmaps.app.guidance.CountryLocator
import org.orbitmaps.app.guidance.RouteGuidance
import org.orbitmaps.app.location.CompassLifecycle
import org.orbitmaps.app.location.GnssMonitor
import org.orbitmaps.app.location.GpsLocationProvider
import org.orbitmaps.app.location.RotationHeadingSensor
import org.orbitmaps.app.location.fusion.Fix
import org.orbitmaps.app.location.fusion.Positioned
import org.orbitmaps.app.location.fusion.Positioner
import org.orbitmaps.app.location.fusion.RouteLine
import org.orbitmaps.app.location.toFix
import org.orbitmaps.app.map.Basemap
import org.orbitmaps.app.map.BasemapChoice
import org.orbitmaps.app.map.Buildings
import org.orbitmaps.app.map.Car3d
import org.orbitmaps.app.map.MapTheme
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.NavigationEngine
import org.orbitmaps.app.nav.RouteInfo
import org.orbitmaps.app.nav.RoutePrep
import org.orbitmaps.app.nav.RouteSetup
import org.orbitmaps.app.nav.RoutingConfig
import org.orbitmaps.app.nav.ShownHud
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.packs.AssetFiles
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.DownloadEvent
import org.orbitmaps.app.packs.PackManifest
import org.orbitmaps.app.packs.RegionDownloads
import org.orbitmaps.app.packs.RegionBorders
import org.orbitmaps.app.packs.RegionIndex
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.packs.TownHit
import org.orbitmaps.app.packs.TownLookup
import org.orbitmaps.app.packs.TownRegions
import org.orbitmaps.app.packs.WorldBase
import org.orbitmaps.app.packs.WorldBorders
import org.orbitmaps.app.packs.WorldRegionBorders
import org.orbitmaps.app.places.LinkTarget
import org.orbitmaps.app.places.PlaceDetails
import org.orbitmaps.app.places.PlacesBook
import org.orbitmaps.app.places.PlacesRecovery
import org.orbitmaps.app.places.SearchBoxInput
import org.orbitmaps.app.places.PlacesTransfer
import org.orbitmaps.app.places.NamedPoint
import org.orbitmaps.app.places.PendingShortLink
import org.orbitmaps.app.places.SharedText
import org.orbitmaps.app.places.toPlace
import org.orbitmaps.app.places.ShortLinkFlow
import org.orbitmaps.app.places.ShortLinks
import org.orbitmaps.app.routing.OnlineRouting
import org.orbitmaps.app.routing.ValhallaHttpServer
import org.orbitmaps.app.routing.RouteOption
import org.orbitmaps.app.routing.TravelChoice
import org.orbitmaps.app.routing.TravelRouting
import org.orbitmaps.app.routing.RoutingMode
import org.orbitmaps.app.routing.RoutingPrefs
import org.orbitmaps.app.search.PlaceHit
import org.orbitmaps.app.search.OnlineSearch
import org.orbitmaps.app.search.OnlineNearness
import org.orbitmaps.app.search.OnlineSearchPolicy
import org.orbitmaps.app.search.PlaceIndex
import org.orbitmaps.app.search.AllPacksSearch
import org.orbitmaps.app.search.PlaceSearch
import org.orbitmaps.app.search.PinDescription
import org.orbitmaps.app.search.SearchMerge
import org.orbitmaps.app.search.WorldSearch
import org.orbitmaps.app.search.categories.CategoryCandidates
import org.orbitmaps.app.search.categories.CategoryPlaces
import org.orbitmaps.app.search.categories.CategorySearch
import org.orbitmaps.app.search.categories.DestinationChange
import org.orbitmaps.app.search.categories.RouteAhead
import org.orbitmaps.app.search.categories.SearchOrigin
import org.orbitmaps.app.settings.OnlineAccess
import org.orbitmaps.app.stops.LegAdvance
import org.orbitmaps.app.stops.LegEnd
import org.orbitmaps.app.stops.StopOrder
import org.orbitmaps.app.stops.StopPlan
import org.orbitmaps.app.stops.StopText
import org.orbitmaps.app.stops.TripStops
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.settings.TravelPrefs
import org.orbitmaps.app.transit.TransitController
import org.orbitmaps.app.transit.TransitPacks
import org.orbitmaps.app.theme.ThemeResolver
import org.orbitmaps.app.ui.BackAction
import org.orbitmaps.app.ui.BackPolicy
import org.orbitmaps.app.ui.ModeTags
import org.orbitmaps.app.ui.RoadSigns
import org.orbitmaps.app.ui.RouteStats
import uniffi.ferrostar.TripState

/**
 * A place over the map: its name, kind (an OSM category string, or a category's
 * place label) and position. [details] carries the optional OSM contact tags
 * (phone, website, opening hours, descriptive chips) when the map has them, for
 * the place card's Call / Website / Opening-hours actions; it is absent for a
 * plain search hit or a dropped pin, and the card then shows nothing for them.
 */
data class Place(val name: String, val kind: String?, val position: LngLat, val details: PlaceDetails? = null)

data class PacksUi(
    val manifest: PackManifest? = null,
    /** When [manifest] was read (SystemClock.elapsedRealtime), so an old list is read again (packs/ManifestAge). */
    val manifestAtMs: Long = 0,
    val loading: Boolean = false,
    val error: String? = null,
    val installed: List<InstalledRegion> = emptyList(),
    /** First downloads that stopped before every file was verified: offered to continue or remove, never used. */
    val incomplete: List<InstalledRegion> = emptyList(),
    /** The last refresh of a list already loaded failed (offline): [manifest] is the one read at [manifestAtMs]. */
    val listOffline: Boolean = false,
    /** Regions whose Retry or Update waits for the region list to be read again (a few seconds at most). */
    val rereading: Set<String> = emptySet(),
) {
    /**
     * After a failed refresh: with a list already loaded it stays in use and only a quiet note
     * says it was not refreshed ([listOffline]); without one, the error says what went wrong.
     */
    fun refreshFailed(): PacksUi =
        if (manifest != null) copy(loading = false, error = null, listOffline = true)
        else copy(loading = false, error = LIST_ERROR, listOffline = false)

    companion object {
        const val LIST_ERROR = "Could not load the region list. Check your internet connection and try again."
    }
}

/**
 * The region list the Offline regions catalogue, "Near you" and the "Download
 * this region?" banner resolve against: the live manifest's regions when one
 * is loaded, else the regions of the bundled offline index (packs/RegionIndex)
 * so discovery works with no network. [offline] is true when the bundled index
 * is standing in for a manifest that is not loaded yet — the UI then shows a
 * quiet "offline, list may be out of date" note and a Retry.
 */
data class RegionList(val regions: List<RegionPack>, val offline: Boolean) {
    val isEmpty: Boolean get() = regions.isEmpty()

    companion object {
        val NONE = RegionList(emptyList(), false)

        /**
         * The regions to resolve against: the live [manifest]'s when it is
         * loaded (authoritative — it wins whenever present), else the
         * [bundled] offline index's, marked [offline] so the UI shows the
         * "offline, may be out of date" note. [bundled] null means the index
         * has not been read yet.
         */
        fun of(manifest: PackManifest?, bundled: List<RegionPack>?): RegionList {
            val live = manifest?.regions
            return if (live != null) RegionList(live, offline = false)
            else RegionList(bundled.orEmpty(), offline = !bundled.isNullOrEmpty())
        }
    }
}

data class RoutingUi(
    val destination: Place? = null,
    /** Stops between the start and the destination, in order (stops/); while navigating, those still to reach. */
    val stops: List<Place> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val routes: List<RouteInfo> = emptyList(),
    /** Per option: time, distance and what the pack's road features say lies on it (tolls, cameras). */
    val stats: List<RouteStats> = emptyList(),
    val tags: List<List<String>> = emptyList(),
    val selected: Int = 0,
    /** The travel mode and options [routes] were asked for. */
    val choice: TravelChoice = TravelChoice.DEFAULT,
    /** [routes] came from the online routing server (no downloaded region covers them, or Routing is Online server). */
    val online: Boolean = false,
    /** The station entrance [routes] walk to instead of the station's own point (on foot to a metro station). */
    val entrance: LngLat? = null,
)

/**
 * The online part of a search: off (Private mode, no server, short query),
 * offered (inside a downloaded region: sent only when the user taps "Search
 * online"), waiting for it, done, or unreachable.
 */
enum class OnlineSearchState { OFF, OFFERED, SEARCHING, DONE, FAILED }

/** Live navigation as the HUD sees it. */
data class NavUi(
    val active: Boolean = false,
    val hud: HudState? = null,
    val route: RouteInfo? = null,
    val arrived: Boolean = false,
    val recalculating: Boolean = false,
    /** A reroute was asked for and the car has not been back on the route since (NavigationEngine.rerouteAsked). */
    val rerouteAsked: Boolean = false,
    /** m/s, from the fix (or derived from successive fixes when the provider has none). */
    val speed: Double = 0.0,
    val course: Double? = null,
    /** ms since the previous fix: how long the camera eases to the new pose. */
    val fixIntervalMs: Int = 1000,
    val nextCamera: RouteFeature? = null,
    /** The mapped railway level crossing within range ahead, for its sign (nav/RailCrossingWatch). */
    val nextRailCrossing: RouteFeature? = null,
    /** Mapped speed breakers within range ahead, for their sign (nav/SpeedBreakerWatch). */
    val speedBreakers: org.orbitmaps.app.nav.SpeedBreakerWatch.Sign? = null,
    val simulating: Boolean = false,
    /** Voice, Alerts only or Mute: the speaker button's state (nav/SoundMode). */
    val sound: org.orbitmaps.app.nav.SoundMode = org.orbitmaps.app.nav.SoundMode.VOICE,
    /** Horizontal accuracy of the last fix (m), for the GPS-quality chip. */
    val accuracyM: Double? = null,
    /** Distance actually driven this trip (m), across reroutes. */
    val drivenM: Double = 0.0,
    /** Metres driven on this trip's earlier routes (reroutes, legs, replans), for the trip rail (nav/TripProgress). */
    val progressBeforeM: Double = 0.0,
    /** Trip time (s); in simulation the simulated time, at the chosen speed-up. */
    val tripTimeS: Double = 0.0,
    /**
     * Display-only ETA slowdown factor, eased across fixes ([org.orbitmaps.app.nav.EtaCorrection]):
     * 1.0 when the car keeps the route's planned pace, higher when it is moving slower. Resets to 1.0
     * for a new trip (carried across a "go there instead"). Only the shown arrival time uses it.
     */
    val etaFactor: Double = 1.0,
    /** How the user travels on this trip (puck, camera, which alerts apply). */
    val mode: TravelMode = TravelMode.DEFAULT,
    /** Over-speed warning, limit-change cue, camera / limit callout, average-speed zone (nav/SpeedWatch). */
    val alerts: org.orbitmaps.app.nav.SpeedAlerts = org.orbitmaps.app.nav.SpeedAlerts.NONE,
    /** The stops of this trip: those still to reach, how many were reached, the arrival moment at the last one (stops/TripStops). */
    val trip: TripStops = TripStops(),
    /** No measured fix for [GpsSignal.lostAfterMs] (a tunnel, indoors): the speed is not live. Clears with the next fix. */
    val gpsLost: Boolean = false,
    /** The position is being dead-reckoned along the route right now ("estimating"); false once that stops too. */
    val estimating: Boolean = false,
    /** The phone's location (GPS) is switched off while guiding. */
    val locationOff: Boolean = false,
)

enum class Screen { MAP, PACKS, SETTINGS }

/** The offline neural voice model's state for Settings (nav/NeuralVoiceStore). */
data class NeuralVoiceUi(
    /** The model's display name, e.g. "English (US)". */
    val name: String,
    /** The model is downloaded and ready. */
    val installed: Boolean = false,
    /** A download is running now. */
    val downloading: Boolean = false,
    /** Download progress 0..1 while [downloading]. */
    val fraction: Float = 0f,
    /** The last download error, shown until the next attempt. */
    val error: String? = null,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val orbit = app as OrbitApp
    private val store = orbit.settings
    private val packStore = orbit.packs
    /**
     * Region downloads (packs/RegionDownloads): a queue that outlives this
     * screen, run in a foreground service, with the storage and Wi-Fi checks
     * before it starts.
     */
    val downloads: RegionDownloads = RegionDownloads.get(orbit)
    private val gps: GpsLocationProvider = orbit.gps
    private val engine = orbit.navigation

    /** The last reroute of the trip found no route (NavigationEngine.rerouteFailed): the turn card says so. */
    val rerouteFailed: StateFlow<Boolean> get() = engine.rerouteFailed

    val settings: StateFlow<OrbitSettings> = store.settings

    /**
     * Which online services may be used (settings/OnlineAccess): all of them
     * by default, none in Private mode. Tiles, search and routing each ask here.
     */
    val online: StateFlow<OnlineAccess> = settings.map { OnlineAccess.of(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, OnlineAccess.of(store.value))
    private val userAgent = OnlineAccess.NEUTRAL_USER_AGENT
    private val onlineSearch = OnlineSearch(orbit.http, userAgent)

    private val routingPrefs = RoutingPrefs(app)
    /** On device (default) or the online Valhalla server. */
    val routingMode: StateFlow<RoutingMode> = routingPrefs.mode

    private val travelPrefs = TravelPrefs(app)
    /** Travel mode picked in the route sheet (the last one used; Drive by default) and its route options. */
    val travel: StateFlow<TravelChoice> = travelPrefs.choice

    private val vehiclePrefs = orbit.vehiclePrefs
    /** The vehicle for trip cost (Settings, Vehicle and trips); cost shows once consumption and price are set. */
    val vehicle: StateFlow<org.orbitmaps.app.trip.Vehicle> = vehiclePrefs.vehicle
    val diaryPrefs: StateFlow<org.orbitmaps.app.settings.DiaryPrefs> = vehiclePrefs.diary
    fun setVehicle(v: org.orbitmaps.app.trip.Vehicle) = vehiclePrefs.setVehicle(v)
    fun setDiaryPrefs(d: org.orbitmaps.app.settings.DiaryPrefs) = vehiclePrefs.setDiary(d)
    /** Settings, Vehicle and trips, Electric car (ev/): the route preview's charge estimate and the highway card's last-charger line. */
    val evCar: StateFlow<org.orbitmaps.app.ev.EvCar> = vehiclePrefs.ev
    fun setEvCar(e: org.orbitmaps.app.ev.EvCar) = vehiclePrefs.setEv(e)
    fun fuelHintSeen(): Boolean = vehiclePrefs.hintSeen
    fun markFuelHintSeen() = vehiclePrefs.markHintSeen()
    /** Currency symbol for trip cost: the user's own, else the phone region's currency, else none (a plain number). */
    fun fuelSymbol(v: org.orbitmaps.app.trip.Vehicle = vehiclePrefs.vehicle.value): String =
        org.orbitmaps.app.trip.FuelCost.homeSymbol(v)

    /** The trip diary and the parked car of every trip, the car's and unattended ones too (trip/TripKeeper, the app's). */
    val trips: org.orbitmaps.app.trip.TripKeeper get() = orbit.trips

    /** Finished trips (trip/TripDiary): one file in the app's private storage, never sent. */
    val tripDiary = orbit.trips.diary
    private val tripLogger = orbit.trips.logger

    private val _screen = MutableStateFlow(Screen.MAP)
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    private val _packs = MutableStateFlow(PacksUi(installed = packStore.installed()))
    val packs: StateFlow<PacksUi> = _packs.asStateFlow()

    /** Last known position while browsing (GPS), or the simulated/real car while navigating. */
    private val _location = MutableStateFlow<Location?>(null)

    /** The last measured position (never a simulated drive's), with its time and accuracy: the emergency card's (trip/EmergencyFix). */
    private val _realFix = MutableStateFlow<org.orbitmaps.app.trip.RealFix?>(null)
    val realFix: StateFlow<org.orbitmaps.app.trip.RealFix?> = _realFix.asStateFlow()

    private fun noteRealFix(lat: Double, lon: Double, timeMs: Long, accuracyM: Double?) {
        if (timeMs <= 0L || !lat.isFinite() || !lon.isFinite()) return
        val known = _realFix.value
        if (known != null && known.timeMs > timeMs) return
        _realFix.value = org.orbitmaps.app.trip.RealFix(LngLat(lon, lat), timeMs, accuracyM?.takeIf { it.isFinite() && it > 0 })
    }

    /** When the browse stream last delivered a live GPS fix (elapsed realtime), or null before the first. */
    private val _liveFixAt = MutableStateFlow<Long?>(null)

    /** The browse stream has delivered a live fix since it last started (location/FixDistance.recent). */
    private var browseTracking = false

    /**
     * The "No GPS yet" bar on the browse map and Always (location/NetworkAutoWatch): one check scheduled
     * at a time (the GPS's grace on the map, the next request by itself at most once a minute).
     */
    val networkAuto: org.orbitmaps.app.location.NetworkAutoWatch = org.orbitmaps.app.location.NetworkAutoWatch(
        now = SystemClock::elapsedRealtime,
        schedule = { ms, action -> viewModelScope.launch { delay(ms); action() }.let { job -> { job.cancel() } } },
        offered = { org.orbitmaps.app.location.NetworkFix.offers(true, gps.hasPermission(), gps.isGpsEnabled(), networkAsk.availability()) },
        ready = { networkAsk.availability() == org.orbitmaps.app.location.NetworkFix.Availability.READY },
        ask = { networkAsk.ask(auto = true) },
        cancel = { networkAsk.cancel() },
    )

    /**
     * How old the shown position is (location/StaleWatch): one check at the moment it would turn old,
     * which first reads the fixes the phone already has ([offerKnownFix]); no timer that ticks.
     */
    private val shownFix = org.orbitmaps.app.location.StaleWatch(
        now = System::currentTimeMillis,
        schedule = { ms, action -> viewModelScope.launch { delay(ms); action() }.let { job -> { job.cancel() } } },
        onDue = { gps.lastKnown()?.let(::offerKnownFix) },
        onChange = { newest, old -> networkAuto.position(newest, old) },
    )

    /** The browse map's position is old (no fix for a minute or more, as indoors): the dot is drawn grey. */
    val positionStale: StateFlow<Boolean> = shownFix.stale

    /** Whether the phone's location (GPS) is on, as last seen ([refreshGpsEnabled] reads it now): the No GPS bar's status line. */
    val gpsEnabled: StateFlow<Boolean> get() = gps.enabled

    fun refreshGpsEnabled() {
        gps.refreshEnabled()
    }
    val location: StateFlow<Location?> = _location.asStateFlow()

    private val _hasPermission = MutableStateFlow(gps.hasPermission())
    val hasPermission: StateFlow<Boolean> = _hasPermission.asStateFlow()

    /** Only the approximate location is allowed (not enough for the GPS position): said in plain words (location/LocationAccess). */
    private val _approximateOnly = MutableStateFlow(gps.access() == org.orbitmaps.app.location.LocationAccess.APPROXIMATE)
    val approximateOnly: StateFlow<Boolean> = _approximateOnly.asStateFlow()

    private fun readPermission() {
        val access = gps.access()
        _hasPermission.value = access == org.orbitmaps.app.location.LocationAccess.PRECISE
        _approximateOnly.value = access == org.orbitmaps.app.location.LocationAccess.APPROXIMATE
    }

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()
    private val _results = MutableStateFlow<List<PlaceHit>>(emptyList())
    /** Offline hits first, then online ones (labelled) when online search is allowed. */
    val results: StateFlow<List<PlaceHit>> = _results.asStateFlow()
    private val _onlineSearch = MutableStateFlow(OnlineSearchState.OFF)
    val onlineSearchState: StateFlow<OnlineSearchState> = _onlineSearch.asStateFlow()
    private val _searching = MutableStateFlow(false)

    /** The phone has not answered the query on screen yet (a region's place index may still be loading). */
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    private val _routing = MutableStateFlow(RoutingUi())
    val routing: StateFlow<RoutingUi> = _routing.asStateFlow()

    private val _nav = MutableStateFlow(NavUi())
    val nav: StateFlow<NavUi> = _nav.asStateFlow()

    /** The satellite panel's one opening at the start of a real trip (ui/SatelliteAutoOpen). */
    val satelliteAutoOpen = org.orbitmaps.app.ui.SatelliteAutoOpen()

    /**
     * The activity has shrunk into the floating mini-map window (Picture-in-Picture):
     * the Compose tree then draws the compact layout instead of the full UI
     * (ui/PipPolicy). Set by MainActivity from onPictureInPictureModeChanged.
     */
    private val _inPip = MutableStateFlow(false)
    val inPip: StateFlow<Boolean> = _inPip.asStateFlow()

    fun setInPip(value: Boolean) {
        _inPip.value = value
    }

    /**
     * ISO 3166-1 country the phone is in, for country-specific signs (speed
     * limit style). The country declared by the installed region pack around
     * the position, else the mobile network the phone is registered on (where
     * it is now, also when roaming), else the SIM, else the device locale.
     * Read locally from the pack and the modem state: no permission, no
     * network request.
     */
    private val _country = MutableStateFlow(readCountry())
    val country: StateFlow<String?> = _country.asStateFlow()

    /** "End navigation?" is showing (after Back during a trip). */
    private val _confirmEnd = MutableStateFlow(false)
    val confirmEnd: StateFlow<Boolean> = _confirmEnd.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** How long the message chip shows a message about a tap on the "No GPS yet" bar (location/NetworkFix.Note); only while that message shows. */
    private val _messageNote = MutableStateFlow<org.orbitmaps.app.location.NetworkFix.Note?>(null)
    val messageNote: StateFlow<org.orbitmaps.app.location.NetworkFix.Note?> = _messageNote.asStateFlow()

    /** The offline neural voice model: whether it is downloaded and, while downloading, its progress (Settings › Voice). */
    private val _neuralVoice = MutableStateFlow(
        NeuralVoiceUi(
            name = engine.neuralVoiceModel.displayName,
            installed = engine.neuralVoiceStore.isInstalled(engine.neuralVoiceModel),
        ),
    )
    val neuralVoice: StateFlow<NeuralVoiceUi> = _neuralVoice.asStateFlow()
    private var neuralVoiceJob: Job? = null

    private val _systemDark = MutableStateFlow(false)
    private val _now = MutableStateFlow(System.currentTimeMillis())
    private val _powerSave = MutableStateFlow(false)

    /**
     * The world base bundled in the APK (packs/WorldBase: world map, world
     * place index, region borders), read once, off the main thread: the
     * world-base.json in assets/world/ is detected on first use, and every
     * part of the app that needs it waits for that one read. [WorldBase.NONE]
     * when the build bundles none (before the first published world base, or
     * built with -Porbit.worldBase=skip): the map, search and download
     * helpers then work exactly as without it.
     */
    private val bundled = AssetFiles(app.assets)
    private val worldBaseRead = lazy(LazyThreadSafetyMode.SYNCHRONIZED) { WorldBase.detect(bundled) }

    private suspend fun worldBase(): WorldBase = withContext(Dispatchers.IO) { worldBaseRead.value }

    /** The bundled world map as a style source (`pmtiles://asset://world/world.pmtiles`), null until read and when absent. */
    private val _worldBaseUrl = MutableStateFlow<String?>(null)

    /**
     * The bundled offline region index ([RegionIndex]), read once off the main
     * thread: the catalogue, "Near you" and the download banner resolve against
     * it when no live manifest is loaded, so discovery works with no network.
     * Null until read, empty when the app bundles none.
     */
    private val _bundledRegions = MutableStateFlow<List<RegionPack>?>(null)
    private val bundledRegionsAsked = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Read the bundled region index once (off the main thread); idempotent, no network. */
    fun loadBundledRegions() {
        if (bundledRegionsAsked.compareAndSet(false, true)) {
            viewModelScope.launch {
                _bundledRegions.value = withContext(Dispatchers.IO) { RegionIndex.detect(bundled) }
            }
        }
    }

    /**
     * The regions the download helpers resolve against: the live manifest's
     * when one is loaded (authoritative), else the bundled index's so the
     * catalogue, "Near you" and the banner work offline ([RegionList]).
     */
    val regionList: StateFlow<RegionList> = combine(_packs, _bundledRegions) { p, bundled ->
        RegionList.of(p.manifest, bundled)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, RegionList.NONE)

    /**
     * Whether the online world map is actually drawing on screen now (an online
     * source is in the applied stack and the map is not still loading tiles),
     * reported by the map (MainScreen, from MapController.onStackChanged /
     * onLoadingChanged). Drives the first-start "Download a region to start"
     * card off real render state rather than online merely being configured.
     */
    private val _mapOnlineDrawing = MutableStateFlow(false)
    val mapOnlineDrawing: StateFlow<Boolean> = _mapOnlineDrawing.asStateFlow()

    /** The map tells the view model what it is actually drawing (online stack applied, tiles settled). */
    fun setMapOnlineDrawing(onlineStack: Boolean, loadingTiles: Boolean) {
        _mapOnlineDrawing.value = onlineStack && !loadingTiles
    }

    /**
     * The bundled world place index (countries, states, cities and towns),
     * read on the first search; it answers nothing when none is bundled.
     * Offline: also used in Private mode.
     */
    private val worldSearch = WorldSearch(loader = {
        // Already on the IO dispatcher (WorldSearch): the APK is read here, once.
        try {
            org.orbitmaps.app.search.WorldIndex.load(bundled, worldBaseRead.value)
        } catch (e: Exception) {
            android.util.Log.w("OrbitWorld", "World place index not readable", e)
            null
        }
    })

    /** Map centre reported by the map, used for search ranking and the sun when there is no fix. */
    private val _mapCenter = MutableStateFlow<LngLat?>(null)
    private val _mapZoom = MutableStateFlow<Double?>(null)

    val activeRegion: StateFlow<InstalledRegion?> = combine(_packs, settings) { p, s ->
        p.installed.firstOrNull { it.pack.id == s.activeRegion && it.file(PackKind.MAP) != null }
            ?: p.installed.firstOrNull { it.file(PackKind.MAP) != null }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * The map's tiles (map/Basemap): the downloaded region the camera is in
     * (offline), else the online world map unless in Private mode, else the
     * active region as before. Re-chosen when the camera comes to rest.
     */
    val basemap: StateFlow<Basemap> = combine(
        _packs,
        activeRegion,
        _mapCenter,
        _mapZoom,
        // No online tiles under the first-run onboarding: nothing goes online before Private mode could be chosen.
        combine(online, _worldBaseUrl, downloads.prefs.onboardingSeen) { access, world, seen ->
            org.orbitmaps.app.ui.Onboarding.mapTiles(access.tiles, seen) to world
        },
    ) { p, active, center, zoom, (tiles, world) ->
        BasemapChoice.choose(center, zoom, p.installed, active, tiles, world)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, BasemapChoice.choose(null, null, _packs.value.installed, null, org.orbitmaps.app.ui.Onboarding.mapTiles(OnlineAccess.of(store.value).tiles, downloads.prefs.onboardingSeen.value)))

    /**
     * Auto (default): dark at night where the user is, or whenever the phone is in dark mode.
     * A fixed map style (map/MapLook) pins its own base instead, also while navigating.
     */
    val mapTheme: StateFlow<MapTheme> = combine(
        settings, _systemDark, _now, _location,
        combine(_mapCenter, activeRegion) { center, active -> center ?: active?.pack?.center?.let { LngLat(it[0], it[1]) } },
    ) { s, dark, now, loc, known ->
        // No position at all yet: the sun at the time zone's longitude, so the map does not start light at night.
        val p = loc?.let { LngLat(it.longitude, it.latitude) } ?: known ?: ThemeResolver.zoneGuess(java.util.TimeZone.getDefault().rawOffset)
        val mode = org.orbitmaps.app.map.MapLooks.themeMode(org.orbitmaps.app.map.MapLooks.byId(s.mapLook), s.theme)
        if (ThemeResolver.isDark(mode, dark,maxOf(now, System.currentTimeMillis()), p)) MapTheme.NIGHT else MapTheme.DAY
    }.stateIn(viewModelScope, SharingStarted.Eagerly, MapTheme.NIGHT)

    /** Battery saver: the user's switch or the system power-save mode. */
    val batterySaver: StateFlow<Boolean> = combine(settings, _powerSave) { s, ps -> s.batterySaver || ps }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** 3D buildings on the map: the setting, off while battery saver is on (map/Buildings). */
    val buildings3d: StateFlow<Boolean> = combine(settings, batterySaver) { s, saver -> Buildings.shown(s.buildings3d, saver) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Buildings.shown(store.value.buildings3d, store.value.batterySaver))

    /** The raised 3D car: the "3D car" setting, off while battery saver is on (map/Car3d). */
    val car3dEffective: StateFlow<Boolean> = combine(settings, batterySaver) { s, saver -> Car3d.shown(s.car3d, saver) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Car3d.shown(store.value.car3d, store.value.batterySaver))

    val units: StateFlow<Units> = settings.map { orbit.units() }.stateIn(viewModelScope, SharingStarted.Eagerly, orbit.units())

    /** Offline public transport (ui/transit): timetable pack per region, journeys planned on the phone. */
    private val transitPacks = TransitPacks(java.io.File(app.filesDir, "transit"), orbit.http)
    val transit = TransitController(
        viewModelScope, transitPacks, packsBaseUrl = { store.value.packsBaseUrl },
        gates = { org.orbitmaps.app.features.StationGates.parse(roadFeatures().all) },
        // The journeys' walks on the offline street data; never while a trip is guided.
        walks = org.orbitmaps.app.transit.StreetWalkRouter(engine.offlineRouter, { _packs.value.installed }, { travel.value }, enabled = { !_nav.value.active }),
        // Live transit times, only on an explicit tap; closed in Private mode (online.transitLive is null then).
        liveSource = org.orbitmaps.app.transit.MotisLiveTransit(orbit.http),
        liveServer = { online.value.transitLive },
    )

    /** Saved places, recent destinations and the place card (places/): one file on the phone, never sent. */
    val savedPlaces = PlacesBook(viewModelScope, java.io.File(app.filesDir, "places"), privateMode = { store.value.privateMode })

    /** Google Takeout import and the saved-places backup files (places/PlacesTransfer): offline, picked with the system file picker. */
    val placesTransfer = PlacesTransfer(
        app, viewModelScope, savedPlaces,
        search = { q -> localHits(q).map { NamedPoint(it.name, it.lat, it.lon) } },
        say = { _message.value = it },
    )

    /** Recorded and imported GPX/KML tracks (tracks/): one file on the phone, never sent. */
    val tracks = org.orbitmaps.app.tracks.TracksBook(viewModelScope, java.io.File(app.filesDir, "tracks"))

    /** Free drive (drive/): the driving view with no destination, in the same foreground service as guidance. */
    val freeDrive = FreeDriveController(
        scope = viewModelScope,
        fixes = { gps.locationUpdates(GpsLocationProvider.MIN_INTERVAL_MS).map { it.toFix() } },
        features = { roadFeatures() },
        roadAt = { shape, accuracy ->
            withContext(Dispatchers.IO) {
                // On-device map matching over the pack's routing tiles; nothing leaves the phone.
                val region = org.orbitmaps.app.routing.RoutingRegions.choose(_packs.value.installed, listOf(shape.last()))?.region
                    ?: return@withContext null
                RoadHere.parse(engine.offlineRouter.traceAttributes(region, RoadHere.request(shape, accuracyM = accuracy ?: 15.0)))
            }
        },
        speedUnit = { units.value.speedUnit },
        warning = { store.value.speedWarning },
        country = { _country.value },
        infer = { country, road -> road.estimatedLimit(country) },
        monoMs = { SystemClock.elapsedRealtime() },
        say = { engine.say(it, org.orbitmaps.app.nav.SoundSource.SPEED_CAMERA) },
        chime = { engine.tone(org.orbitmaps.app.nav.SoundSource.OVER_LIMIT_TONE) },
        // Parked (or no fix) for 15 minutes: the drive ends the normal way, releasing GPS and the screen.
        onIdle = { stopFreeDrive() },
    )
    private var freeDriveJob: Job? = null

    init {
        // The home-screen widget shows the names of Home and Work: redrawn when they change (never on a timer).
        viewModelScope.launch {
            savedPlaces.awaitLoaded()
            savedPlaces.data.map { org.orbitmaps.app.widget.WidgetLabels.of(it) }.distinctUntilChanged().collect {
                runCatching { org.orbitmaps.app.widget.DriveWidgetProvider.refresh(app, it) }
            }
        }
    }
    private var freeDriveRegion: String? = null

    /** Things the screen asks the activity to do (it owns the notification permission prompt). */
    enum class UiRequest { START_FREE_DRIVE, START_NAVIGATION }
    private val _requests = kotlinx.coroutines.flow.MutableSharedFlow<UiRequest>(extraBufferCapacity = 4)
    val requests: kotlinx.coroutines.flow.SharedFlow<UiRequest> = _requests

    private val _searchFocusWanted = MutableStateFlow(false)

    /** The "Search" shortcut asked for the search box to take the keyboard focus (once; [consumeSearchFocus]). */
    val searchFocusWanted: StateFlow<Boolean> = _searchFocusWanted.asStateFlow()

    fun consumeSearchFocus() {
        _searchFocusWanted.value = false
    }

    /** Keeps the search box from taking the focus by itself while a link from another app is shown (ui/SearchFocusGate). */
    val searchGate = org.orbitmaps.app.ui.SearchFocusGate()

    /** A search key on a keyboard: the search box takes the focus, on the browse map only. */
    fun searchKey() {
        if (_screen.value == Screen.MAP && !_nav.value.active) _searchFocusWanted.value = true
    }

    /** A shortcut, widget or tile asked for guidance to this place: start it once the route is found. */
    private var autoStartFor: Place? = null

    // Several regions' indexes stay in memory within a budget, so search covers every downloaded region (search/AllPacksSearch).
    private val places = PlaceSearch(viewModelScope, reader = { PlaceIndex.read(it, ::searchIndexUnusable) }, maxSlots = AllPacksSearch.SLOTS, maxBytes = AllPacksSearch.BUDGET_BYTES)

    /**
     * A region's binary search index cannot be used (search/PlaceIndex): it is taken off the region, which Offline
     * regions then offers to update. Not while that region is downloading; nothing is downloaded here.
     */
    private fun searchIndexUnusable(file: java.io.File, damaged: Boolean) {
        val id = file.parentFile?.name ?: return
        viewModelScope.launch(Dispatchers.IO) {
            if (downloads.engine.jobs.value[id]?.let { it.status != org.orbitmaps.app.packs.DownloadStatus.FAILED } == true) return@launch
            if (packStore.searchIndexUnusable(id, file, damaged)) {
                places.forget(id)
                readRegions()
            }
        }
    }
    private val allPacks = AllPacksSearch(places)

    /** The region whose place index the search waits for, by name ("Reading places in …"), or null (search/SearchReading). */
    val searchReading: StateFlow<String?> = combine(places.loading, _packs, activeRegion) { loading, p, active ->
        org.orbitmaps.app.search.SearchReading.region(loading, p.installed.sortedByDescending { it.pack.id == active?.pack?.id }.map { it.pack.id to it.pack.name })
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The regions still being read when the query on screen was last answered. */
    private var readingWhenAnswered: Set<String> = emptySet()
    /** Read and set from the transit gates lookup off the main thread too. */
    @Volatile private var features: Pair<String, RoadFeatures>? = null

    /** Category chips and "Search along route" (search/categories): nothing runs until a list is opened. */
    val categories = CategorySearch(
        viewModelScope,
        places = { categoryPlaces() },
        origin = { origin()?.let { SearchOrigin(it, located = _location.value != null) } },
        route = { routeAhead() },
    )
    private var categoryCache: Triple<PlaceIndex?, RoadFeatures, CategoryPlaces>? = null

    /** The category chips' pins on the browse map (search/categories/CategoryPins): nothing runs until a chip is tapped. */
    val categoryPins = org.orbitmaps.app.search.categories.CategoryPins(viewModelScope, places = { categoryPlaces() })

    /** Where I parked, the break prompt and the emergency card (trip/TripSafety): all on the phone. */
    val tripSafety = org.orbitmaps.app.trip.TripSafety(
        scope = viewModelScope,
        store = orbit.trips.parked,
        settings = { store.value },
        units = { units.value },
        speak = { engine.say(it, org.orbitmaps.app.nav.SoundSource.BREAK_REMINDER) },
        notice = { postNotice(it) },
        routeFeatures = { _routeFeatures.value },
        travelled = { lastTravelled },
        places = { categoryPlaces() },
    )
    private var detourJob: Job? = null

    /** Ferrostar completed a leg at a stop and stopped guiding: the trip as counted from there, until a route on starts (stops/LegEnd). */
    private var legEndTrip: TripStops? = null
    private var browseJob: Job? = null
    /** The browse GPS request's interval; a change is applied to the running request in place (location/BrowseRequest). */
    private val browseIntervals = MutableStateFlow(GpsLocationProvider.BROWSE_INTERVAL_MS)
    /** Browse fixes within a few metres of the last, skipped while a current GPS fix is shown (location/SameSpot). */
    private val browseSameSpot = org.orbitmaps.app.location.SameSpot()
    /** The position the browse still-detector measures movement from; a fix farther than BrowseStill.STILL_RADIUS_M resets it and the clock (location/BrowseStill). */
    private var browseStillAnchor: LngLat? = null
    /** Elapsed-realtime of the last browse move (so, since when the user has been still); null until the first browse fix, so the interval never widens before a fix. */
    private var browseStillSinceMs: Long? = null
    private var searchJob: Job? = null
    /** A query opened from a link or shared text: offline only, online search offered (search/LinkQuery). */
    private val linkQuery = org.orbitmaps.app.search.LinkQuery()
    private var routeJob: Job? = null
    private var linkJob: Job? = null
    private var foreground = false

    /** "Walk back" to the car switched to walking for that walk only (trip/WalkBackMode). */
    private val walkBack = org.orbitmaps.app.trip.WalkBackMode(load = { travelPrefs.walkBackBefore }, save = { travelPrefs.walkBackBefore = it })
        // A walk back the app was closed during is over: its mode from before comes back.
        .also { w -> w.end()?.let(travelPrefs::setMode) }

    /** [foreground] as a flow, for the theme clock (it sleeps while the app is in the background and idle). */
    private val _foregroundState = MutableStateFlow(false)
    private var lastFixAt = 0L
    /** When the current guidance session started (Ferrostar's start-up Idle is ignored for 2 s after it, nav/EngineIdle). */
    private var navStartedAt = 0L
    /** The engine is being stopped and started again for the same trip: its Idle does not end the trip (nav/Replanning). */
    private val replanning = org.orbitmaps.app.nav.Replanning()
    /** [stopNavigation] is running: an Idle it causes does not end the trip a second time. */
    private var stopping = false
    /** When the trip started: kept when "Go there instead" switches the trip to a new destination. */
    private var tripStartedAt = 0L
    private var lastTravelled: Double? = null
    private val _routeFeatures = MutableStateFlow<List<RouteFeature>>(emptyList())
    /** Speed cameras, tolls and services along the route being navigated. */
    val routeFeatures: StateFlow<List<RouteFeature>> = _routeFeatures.asStateFlow()
    private val _signalsKnown = MutableStateFlow(false)
    /** The region pack's features index has traffic signals (packs built before them do not: no light count). */
    val signalsKnown: StateFlow<Boolean> = _signalsKnown.asStateFlow()
    private val _laneClosures = MutableStateFlow(org.orbitmaps.app.lanes.LaneClosures.NONE)
    /** Lanes a car may not use at the navigated route's maneuvers, from the pack's `lane_closed` rows (lane view ✕). */
    val laneClosures: StateFlow<org.orbitmaps.app.lanes.LaneClosures> = _laneClosures.asStateFlow()
    /** Speed warnings of the trip being navigated (nav/SpeedWatch), fed once per fix. */
    private val speedWatch = org.orbitmaps.app.nav.SpeedWatch()
    /** The last speed camera announced, by its pack row (nav/CameraNotice): a reroute does not announce it again. */
    private var announcedCamera: org.orbitmaps.app.features.RoadFeature? = null
    /** Road level crossings on the navigated route, matched with its features (none on foot or by bike). */
    private var railCrossings: List<RouteFeature> = emptyList()
    /** "Railway crossing ahead": the sign, and the warning once per crossing this trip. */
    private val railWatch = org.orbitmaps.app.nav.RailCrossingWatch()
    /** Speed breakers on the navigated route, grouped into warnings (none on foot or by bike), and their watch. */
    private var speedBreakers: List<org.orbitmaps.app.features.SpeedBreakers.Cluster> = emptyList()
    private val bumpWatch = org.orbitmaps.app.nav.SpeedBreakerWatch()
    /** "Remind me" on service areas: this trip only, in memory (features/ServiceReminders). */
    private val serviceReminders = org.orbitmaps.app.features.ServiceReminders()
    private val _reminded = MutableStateFlow<Set<org.orbitmaps.app.features.RoadFeature>>(emptySet())
    /** Service areas the user asked to be reminded of on this trip. */
    val reminded: StateFlow<Set<org.orbitmaps.app.features.RoadFeature>> = _reminded.asStateFlow()
    private val _highwayNotice = MutableStateFlow<String?>(null)
    /** A service-area reminder shown in the turn card for a few seconds ("Helong Service Area in 2.0 km"). */
    val highwayNotice: StateFlow<String?> = _highwayNotice.asStateFlow()
    private var noticeJob: Job? = null
    /**
     * The one job working out road features, closed lanes and guidance for the route being
     * navigated (see nav/RouteSetup): cancelled when a trip starts or ends and when a reroute
     * replaces the route, so an older route's results never land on the new one.
     */
    private var routeSetupJob: Job? = null
    /** guidance-core additions for the route being navigated (built off the main thread). */
    @Volatile private var guidance: RouteGuidance? = null
    private val _parking = MutableStateFlow<List<Pair<org.orbitmaps.app.features.RoadFeature, Double>>>(emptyList())
    /** Car parks near the destination of the trip being navigated (closest first). */
    val parking: StateFlow<List<Pair<org.orbitmaps.app.features.RoadFeature, Double>>> = _parking.asStateFlow()
    private var simWarp = 1
    private val gnssMonitor = GnssMonitor(app)

    /**
     * Positioning between the fixes and the map (location/fusion): stationary
     * deadband, route snapping, heading arbiter. One pipeline per stream; the
     * navigating one is built for the trip's travel mode (PositioningProfile).
     */
    private var navPositioner = Positioner()
    private val browsePositioner = org.orbitmaps.app.location.fusion.PositioningProfile.BROWSE.positioner()
    private var routeLine: Pair<RouteInfo, RouteLine>? = null

    /** Main road or service road, flyover or the road below, while driving a route (nav/ParallelRoads): matched on the phone. */
    private val parallelRoads = org.orbitmaps.app.nav.ParallelRoads(viewModelScope) { trail -> matchRoads(trail) }

    /** The road beside the route the car is settled on, if any, and the limit sign that follows it (nav/OtherRoadLimit). */
    private var otherRoad: org.orbitmaps.app.nav.OtherRoad? = null
    private val otherRoadLimit = org.orbitmaps.app.nav.OtherRoadLimit()
    private var routePath: Pair<RouteInfo, org.orbitmaps.app.location.roads.RoadPath>? = null
    private var lastShown: Positioned? = null
    /**
     * Rotation-vector heading, registered only while navigating with the screen on
     * and positioning wants it (see [updateCompass]); released on every path that
     * ends or pauses a trip.
     */
    private val compass = CompassLifecycle(
        sensor = RotationHeadingSensor(app).asCompassSensor(
            viewModelScope,
            where = { origin() },
            landscape = { app.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE },
        ),
        timer = { delayMs, block ->
            val job = viewModelScope.launch {
                delay(delayMs)
                block()
            }
            AutoCloseable { job.cancel() }
        },
        clock = { SystemClock.elapsedRealtime() },
    )

    /** Satellite status for the drive screen: the chip's count, and the details only while the satellite panel is open. */
    val satellites = org.orbitmaps.app.location.SatelliteFeed(gnssMonitor)

    init {
        engine.offlineRegions = { _packs.value.installed }
        // Online routing where no offline route is possible: by itself only with "Use online routing
        // automatically" on, else after "Get this route online" (none in Private mode; privacy/OnlinePolicy).
        viewModelScope.launch {
            online.collect { applyOnlineRouting() }
        }
        viewModelScope.launch {
            combine(settings, routingMode, travel) { _, _, t -> t }.collect { t -> engine.configure(routingConfig(t.mode)) }
        }
        viewModelScope.launch { engine.state.collect(::onNavigationState) }
        viewModelScope.launch { engine.isSimulating.collect { sim -> _nav.update { it.copy(simulating = sim) } } }
        // Sound mode changed from the notification or the car screen: the HUD's button follows.
        viewModelScope.launch { engine.soundModeState.collect { m -> _nav.update { if (it.active && it.sound != m) it.copy(sound = m) else it } } }
        // The phone's location switched off while guiding, or already off when the trip starts:
        // said on the HUD and once by voice, and cleared as soon as it is back on.
        viewModelScope.launch {
            _nav.map { it.active && !it.arrived && !it.simulating }.distinctUntilChanged().collectLatest { guiding ->
                if (!guiding) {
                    _nav.update { if (it.locationOff) it.copy(locationOff = false) else it }
                    return@collectLatest
                }
                gps.refreshEnabled()
                gps.enabled.collect { on ->
                    val was = _nav.value.locationOff
                    _nav.update { if (it.active) it.copy(locationOff = !on) else it }
                    if (!on && !was) engine.say(org.orbitmaps.app.nav.GpsSignal.LOCATION_OFF_TEXT, org.orbitmaps.app.nav.SoundSource.LOCATION_OFF)
                }
            }
        }
        // Theme clock: wake up at the next sunrise/sunset (at least every 15 min, in case
        // the position moved far), not every minute; and only while the map can be seen: on
        // screen, or guiding (the notification, Picture-in-Picture). In the background and idle
        // it sleeps; coming back to the foreground sets the time at once (setForeground).
        viewModelScope.launch {
            combine(_foregroundState, _nav.map { it.active }, freeDrive.ui.map { it.active }) { fg, navigating, driving ->
                org.orbitmaps.app.theme.ThemeClock.runs(fg, navigating, driving)
            }.distinctUntilChanged().collectLatest { runs ->
                while (runs) {
                    _now.value = System.currentTimeMillis()
                    delay(msUntilNextSunEvent().coerceIn(60_000L, 900_000L))
                }
            }
        }
        refreshPowerSave()
        viewModelScope.launch { downloads.engine.events.collect { onDownloadEvent(it) } }
        refreshRegions()
        // A query typed (or opened from a link) before the downloaded regions were read, or while one
        // was downloading, is asked again when they change, instead of keeping "No matches offline".
        viewModelScope.launch {
            // The search file's hash too: a region republished under the same version (new places) counts as changed.
            _packs.map { p -> p.installed.map { Triple(it.pack.id, it.pack.version, it.searchPack?.sha256) } }.distinctUntilChanged().collect {
                val q = _query.value
                if (org.orbitmaps.app.search.SearchWhenReady.rerun(q, answered = _results.value.isNotEmpty())) setQuery(q)
            }
        }
        // A region's index finished reading after the query on screen was answered without it: asked again,
        // so its places show without another keystroke (search/SearchReading).
        viewModelScope.launch {
            places.loading.collect { now ->
                val q = _query.value
                val onlineInList = _onlineSearch.value != OnlineSearchState.OFF && _onlineSearch.value != OnlineSearchState.OFFERED
                if (org.orbitmaps.app.search.SearchReading.askAgain(q, _searching.value, onlineInList, readingWhenAnswered, now)) setQuery(q)
            }
        }
        // The bundled world map under everything else (map/MapStack); nothing changes without one.
        viewModelScope.launch { _worldBaseUrl.value = worldBase().mapUrl }
        viewModelScope.launch {
            savedPlaces.recovery.collect { r ->
                when (r) {
                    PlacesRecovery.FROM_BACKUP -> _message.value = "Saved places were damaged on disk; the previous copy was restored."
                    PlacesRecovery.RESET -> _message.value = "Saved places could not be read and were reset."
                    PlacesRecovery.NONE -> Unit
                }
            }
        }
        viewModelScope.launch {
            tracks.recovery.collect { r ->
                when (r) {
                    org.orbitmaps.app.tracks.TracksRecovery.FROM_BACKUP -> _message.value = "Tracks were damaged on disk; the previous copy was restored."
                    org.orbitmaps.app.tracks.TracksRecovery.RESET -> _message.value = "Tracks could not be read and were reset."
                    org.orbitmaps.app.tracks.TracksRecovery.NONE -> Unit
                }
            }
        }
        // A save that failed (storage full or gone) is retried; say so once, instead of losing the change quietly.
        viewModelScope.launch {
            savedPlaces.saveFailing.collect { failing ->
                if (failing) _message.value = "Could not save your places: the phone's storage may be full. Orbit keeps trying."
            }
        }
        viewModelScope.launch {
            tracks.saveFailing.collect { failing ->
                if (failing) _message.value = "Could not save your tracks: the phone's storage may be full. Orbit keeps trying."
            }
        }
        // Always and Private mode for the "No GPS yet" bar (location/NetworkAutoWatch): Private mode on stops it at once.
        viewModelScope.launch {
            store.settings.collect { networkAuto.settings(it.networkWhenNoGps, it.privateMode) }
        }
        // Every shown position, from any source, dates the position the map shows (location/StaleWatch).
        viewModelScope.launch {
            _location.collect { loc ->
                if (loc != null) shownFix.note(stampOf(loc, live = loc.provider != org.orbitmaps.app.tracks.RecordFeed.CACHED_PROVIDER))
            }
        }
        // Feed every shown position into the track recorder; a no-op unless recording, so it
        // wakes no GPS and does no work otherwise (it only thins the stream the map already uses).
        // A simulated drive is never recorded (tracks/RecordFeed); the altitude is the real fix's.
        viewModelScope.launch {
            _location.collect { loc ->
                if (loc == null) return@collect
                val n = _nav.value
                org.orbitmaps.app.tracks.RecordFeed.point(
                    loc.latitude, loc.longitude, loc.hasAltitude(), loc.altitude, loc.time, loc.provider, simulating = n.active && n.simulating,
                )?.let { tracks.onFix(it.lat, it.lon, it.ele, it.timeMs) }
            }
        }
        // The browsing GPS follows the screen: off on Settings and Offline regions once a position is
        // known, unless a track is recording (GpsLocationProvider.browseWanted).
        viewModelScope.launch {
            combine(_screen, tracks.recording.map { it?.state }, _location.map { it != null }) { s, r, p -> Triple(s, r, p) }
                .distinctUntilChanged()
                .collect { updateBrowseLocation() }
        }
        // A recording keeps going with the screen off: its own location foreground service while it
        // captures, unless guidance's service already runs (tracks/RecordingKeepAlive). Re-checked when
        // Orbit comes back on screen, in case Android refused to start it from the background.
        org.orbitmaps.app.service.RecordingService.onStop { tracks.stopRecording() }
        viewModelScope.launch {
            var wasWanted = false
            combine(
                tracks.recording.map { it?.state == org.orbitmaps.app.tracks.RecordState.RECORDING },
                combine(_nav.map { it.active }, freeDrive.ui.map { it.active }) { a, b -> a || b },
                _hasPermission,
                _foregroundState,
            ) { capturing, guiding, allowed, fg -> org.orbitmaps.app.tracks.RecordingKeepAlive.wanted(capturing, guiding, allowed) to fg }
                .distinctUntilChanged()
                .collect { (wanted, fg) ->
                    val app = getApplication<Application>()
                    when {
                        // Started (or started again) from the screen; from the background only on a change.
                        wanted && (fg || !wasWanted) -> org.orbitmaps.app.service.RecordingService.start(app)
                        !wanted -> org.orbitmaps.app.service.RecordingService.stop(app)
                    }
                    wasWanted = wanted
                }
        }
        // The recording reaches disk when Orbit leaves the screen (and every few dozen points, on Stop),
        // so closing Orbit or the phone switching off does not lose it (tracks/RecordingStore).
        viewModelScope.launch {
            _foregroundState.collect { fg -> if (!fg) tracks.persistRecording() }
        }
        viewModelScope.launch {
            tracks.restored.collect { restored ->
                if (restored) _message.value = "A recording was interrupted when Orbit closed. Open Tracks to continue or save it."
            }
        }
    }

    // ---- Lifecycle -----------------------------------------------------------

    /**
     * Orbit left the screen: free the speech engine when nothing can speak any more
     * ([voiceInUse], NavigationEngine.releaseVoice). On the arrival screen it goes a little
     * later ([releaseVoiceAfterEnd]), so leaving right at arrival does not cut off the last words.
     */
    fun releaseVoiceInBackground() {
        if (!NavigationEngine.shouldReleaseVoice(backgrounded = true, navigating = voiceInUse())) return
        if (_nav.value.arrived) releaseVoiceAfterEnd() else engine.releaseVoice()
    }

    /** A trip (not yet arrived, on the phone or the car) or a free drive may still speak (NavigationEngine.voiceInUse). */
    fun voiceInUse(): Boolean = NavigationEngine.voiceInUse(
        phoneTrip = _nav.value.active,
        arrived = _nav.value.arrived,
        engineTrip = engine.route.value != null,
        freeDrive = freeDrive.active || org.orbitmaps.app.car.CarTrips.freeDriveOwned,
    )

    private var voiceReleaseJob: Job? = null

    /**
     * A trip or free drive ended: with Orbit not on screen (it ended with the screen off, or from the
     * notification) the speech engine is freed a little later, once the last words are out, instead of
     * staying bound until Orbit is next opened and closed. On screen it stays ready, as before.
     */
    private fun releaseVoiceAfterEnd() {
        voiceReleaseJob?.cancel()
        voiceReleaseJob = viewModelScope.launch {
            delay(NavigationEngine.VOICE_RELEASE_AFTER_END_MS)
            if (NavigationEngine.shouldReleaseVoice(backgrounded = !foreground, navigating = voiceInUse())) engine.releaseVoice()
        }
    }

    fun setForeground(fg: Boolean) {
        foreground = fg
        _foregroundState.value = fg
        if (fg) {
            _country.value = readCountry(origin())
            readPermission()
            refreshPowerSave()
            _now.value = System.currentTimeMillis()
        }
        updateBrowseLocation()
        updateCompass()
    }

    fun setSystemDark(dark: Boolean) {
        _systemDark.value = dark
    }

    fun onPermissionResult(granted: Boolean) {
        readPermission()
        _hasPermission.value = granted
        updateBrowseLocation()
    }

    /** The user answered the location question: with only the approximate location, say what it means (once, here). */
    fun locationAnswered() {
        org.orbitmaps.app.location.LocationAccessText.answered(gps.access())?.let { _message.value = it }
    }

    /**
     * "Show my position" was tapped, before the map goes to [location]: an old position is replaced by
     * a newer fix the phone already has, if any ([offerKnownFix]); one still old is said so, with its age
     * (location/LocateFeedback.stale). The map still goes there.
     */
    fun locateTapped() {
        if (browseJob?.isActive != true) return
        if (_location.value == null || shownFix.isOld()) gps.lastKnown()?.let(::offerKnownFix)
        // With the network on offer the "No GPS yet" bar says it (and the age); else the message, as before.
        networkAuto.locateTapped(oldOrMissing = _location.value == null || shownFix.stale.value)
        if (shownFix.stale.value && networkAuto.bar.value == org.orbitmaps.app.location.NoGpsBar.Hidden) {
            shownFix.ageMs()?.let { _message.value = org.orbitmaps.app.location.LocateFeedback.stale(it, gps.isGpsEnabled()) }
        }
    }

    /** One position from the phone's network location: Once, Always, or Always by itself (location/NetworkAsk). */
    private val networkAsk: org.orbitmaps.app.location.NetworkAsk by lazy {
        org.orbitmaps.app.location.NetworkAsk(
            viewModelScope,
            org.orbitmaps.app.location.NetworkLocation(getApplication()),
            say = { note -> _messageNote.value = note; _message.value = note.message },
            browsing = { browseJob?.isActive == true && !_nav.value.active && !freeDrive.active },
            show = ::showNetworkFix,
            focus = { loc, outcome, auto ->
                if (networkAuto.mayFocus(outcome, byUser = !auto)) {
                    val acc = loc.takeIf { it.hasAccuracy() }?.accuracy?.toDouble()
                    _networkFocus.value = org.orbitmaps.app.location.NetworkFix.Focus((_networkFocus.value?.serial ?: 0) + 1, LngLat(loc.longitude, loc.latitude), org.orbitmaps.app.location.NetworkFix.zoomFor(acc))
                }
            },
            asking = networkAuto::asking,
        )
    }

    /** Where the map goes once the network's position the user asked for is shown (location/NetworkFix.Focus). */
    private val _networkFocus = MutableStateFlow<org.orbitmaps.app.location.NetworkFix.Focus?>(null)
    val networkFocus: StateFlow<org.orbitmaps.app.location.NetworkFix.Focus?> = _networkFocus.asStateFlow()

    /** **Once** on the "No GPS yet" bar: one request to the phone's network location (location/NetworkFix). */
    fun useNetworkFix() {
        networkAuto.userAsked()
        networkAsk.ask()
    }

    /** **Always** on the bar: one request now, and the setting on, so Orbit asks by itself while there is no GPS (location/NetworkAuto). */
    fun useNetworkAlways() {
        networkAuto.userAsked()
        networkAsk.ask()
        updateSettings { it.copy(networkWhenNoGps = true) }
    }

    /** "Show my position" with location allowed but no position yet: say why instead of doing nothing (location/LocateFeedback). */
    fun noPositionToShow() {
        org.orbitmaps.app.location.LocateFeedback.message(gps.hasPermission(), canAsk = true, gpsOn = gps.isGpsEnabled())?.let {
            // Still searching with the network on offer: the "No GPS yet" bar says it.
            if (it == org.orbitmaps.app.location.LocateFeedback.SEARCHING && networkAuto.bar.value != org.orbitmaps.app.location.NoGpsBar.Hidden) return
            _message.value = it
        }
    }

    /** The user asked for location, it was refused and the system no longer shows the question: say where to turn it on. */
    fun locationBlocked() {
        _message.value = org.orbitmaps.app.location.LocationAccessText.blocked(gps.access())
    }

    /**
     * Try for a position again after the first-run detect window gave up:
     * re-read the permission (it may have been granted in system settings) and
     * restart the browse job so its last-known seed and the live stream run
     * afresh. A no-op beyond that when nothing has changed.
     */
    fun retryLocation() {
        readPermission()
        browseJob?.cancel()
        browseJob = null
        updateBrowseLocation()
    }

    fun refreshPowerSave() {
        val pm = getApplication<Application>().getSystemService(PowerManager::class.java)
        _powerSave.value = pm?.isPowerSaveMode == true
        updateBrowseLocation()
    }

    /**
     * Browsing location: 5 s updates (10 s in battery saver), only while the
     * app is visible and not navigating, and off the map only as long as
     * [GpsLocationProvider.browseWanted] says. Navigation gets its own 1 s
     * stream through Ferrostar, which keeps running with the screen off.
     */
    private fun updateBrowseLocation() {
        val want = GpsLocationProvider.browseWanted(
            foreground,
            _nav.value.active || freeDrive.active,
            _hasPermission.value,
            onMap = _screen.value == Screen.MAP,
            // A stopped or restored (unsaved) recording does not keep GPS on off the map.
            recording = tracks.recording.value?.state == org.orbitmaps.app.tracks.RecordState.RECORDING,
            capturing = tracks.recording.value?.state == org.orbitmaps.app.tracks.RecordState.RECORDING,
            hasPosition = _location.value != null,
        )
        if (!want) {
            browseJob?.cancel()
            browseJob = null
            shownFix.watch(false)
            networkAuto.watch(false)
            return
        }
        networkAuto.watch(_screen.value == Screen.MAP)
        val saver = store.value.batterySaver || _powerSave.value
        val normalInterval = if (saver) GpsLocationProvider.BROWSE_SAVER_INTERVAL_MS else GpsLocationProvider.BROWSE_INTERVAL_MS
        // Battery: standing still (and only once a fix is in hand, so a cold first fix is never delayed),
        // the browse GPS is asked less often; any move snaps it back (location/BrowseStill). Movement is
        // tracked per fix in the stream below; this reads the state it keeps.
        val interval = org.orbitmaps.app.location.BrowseStill.interval(
            hasPosition = _location.value != null,
            lastMoveMs = browseStillSinceMs,
            nowMs = SystemClock.elapsedRealtime(),
            normalMs = normalInterval,
            stillMs = GpsLocationProvider.BROWSE_STILL_INTERVAL_MS,
        )
        // One GPS request while browsing: kept as it is when the position turns old or current, a new
        // interval changed in place, never dropped and asked for again (location/BrowseRequest).
        when (org.orbitmaps.app.location.BrowseRequest.change(browseJob?.isActive == true, browseIntervals.value, interval)) {
            org.orbitmaps.app.location.BrowseRequest.Change.KEEP -> return
            org.orbitmaps.app.location.BrowseRequest.Change.RETUNE -> {
                browseIntervals.value = interval
                return
            }
            org.orbitmaps.app.location.BrowseRequest.Change.START -> Unit
        }
        browseJob?.cancel()
        browseIntervals.value = interval
        browsePositioner.reset()
        browseSameSpot.reset()
        // A real start of browsing: forget the old anchor so stillness is re-earned from the first fix.
        browseStillAnchor = null
        browseStillSinceMs = null
        browseTracking = false
        browseJob = viewModelScope.launch {
            // Instant first position: a cached last-known fix (read-only, no scan, nothing sent) the
            // moment browsing starts, so the first-run region guess appears within a second wherever a
            // recent fix exists instead of waiting tens of seconds for a cold GPS fix. The live stream
            // below refines it. Only when nothing is shown yet, or what is shown is old and the cache
            // has a newer fix (location/PositionAge.prefer): it never overrides a current position.
            if (_location.value == null || shownFix.isOld()) gps.lastKnown()?.let(::offerKnownFix)
            shownFix.watch(true)
            // Fixes other apps or the system obtain anyway (passive: it only listens, nothing is started
            // or sent), for indoors where the GPS sees no sky; they never replace a current GPS fix.
            launch { gps.passiveUpdates(browseIntervals).collect(::offerKnownFix) }
            gps.browseUpdates(browseIntervals).collect { loc ->
                // A live fix (not the cached seed above), also while standing still: "Navigate home" waits for one.
                _liveFixAt.value = SystemClock.elapsedRealtime()
                // Battery: track movement against an anchor (before the same-spot filter, so every arriving
                // fix counts) so the interval can widen while parked and snap back on the first move. A move
                // resets the anchor and the still clock; then re-evaluate the interval (idempotent: a KEEP
                // when nothing changed, a RETUNE in place otherwise) (location/BrowseStill).
                val stillNow = SystemClock.elapsedRealtime()
                val stillHere = LngLat(loc.longitude, loc.latitude)
                val stillAnchor = browseStillAnchor
                if (stillAnchor == null || org.orbitmaps.app.location.BrowseStill.moved(stillAnchor, stillHere)) {
                    browseStillAnchor = stillHere
                    browseStillSinceMs = stillNow
                }
                updateBrowseLocation()
                // Within a few metres of the last while a current GPS fix is shown: it only says the position is
                // still current (the dot stays live), with no positioning work (location/SameSpot).
                val shownIsCurrentGps = _location.value != null && shownFix.newest?.live == true && !shownFix.isOld()
                if (!browseSameSpot.pass(LngLat(loc.longitude, loc.latitude), shownIsCurrentGps)) {
                    shownFix.note(stampOf(loc, live = true))
                    return@collect
                }
                // The first fix a kilometre or more from an old position (off a flight) starts the positioning
                // afresh there, as a passive or cached one does (PositionAge.restartsPositioning); the GPS request stays.
                if (shownFix.isOld()) {
                    val shown = _location.value?.let { LngLat(it.longitude, it.latitude) }
                    if (org.orbitmaps.app.location.PositionAge.restartsPositioning(shown?.let { org.orbitmaps.app.geo.haversine(it, LngLat(loc.longitude, loc.latitude)) })) browsePositioner.reset()
                }
                noteRealFix(loc.latitude, loc.longitude, loc.time, loc.takeIf { it.hasAccuracy() }?.accuracy?.toDouble())
                shownFix.note(stampOf(loc, live = true))
                browseTracking = true
                // Standing still: keep the puck (and the map) exactly as they are.
                val p = browsePositioner.update(loc.toFix())
                if (p.held && _location.value != null) return@collect
                _location.value = shownLocation(p, loc.time, loc.takeIf { it.hasAccuracy() }?.accuracy)
                maybeSwitchRegion(p.position)
            }
        }
    }

    /**
     * The active region follows the position: it stays while it holds [p],
     * unless a region that replaces it (a part of a split region) or a region
     * cut to its box (Delhi NCR inside Haryana's box) holds [p] too; else the
     * best installed region holding [p] becomes active (packs/Supersession.switchActive).
     * Box tests only: nothing is read from disk per fix but for the regions whose box holds [p].
     */
    private fun maybeSwitchRegion(p: LngLat) {
        if (!regionsFirstRead.ask(p)) return
        val current = activeRegion.value
        val holding = _packs.value.installed.filter { inBbox(it.pack.bbox, p) && it.file(PackKind.MAP) != null }
        val chosen = current != null && current.pack.id == chosenRegion
        val next = org.orbitmaps.app.packs.Supersession.switchActive(current?.pack, holding.map { it.pack }, p, chosen) ?: return
        store.update { it.copy(activeRegion = next.id) }
    }

    /** A link's place or a fix that came before the regions on disk were first read (packs/FirstRead). */
    private val regionsFirstRead = org.orbitmaps.app.packs.FirstRead()

    /** The region the user made active with "Show on map" ([activate]); in memory only (packs/Supersession.switchActive). */
    private var chosenRegion: String? = null

    fun onMapCenter(p: LngLat) {
        _mapCenter.value = p
    }

    /** The camera came to rest: its centre (search bias, sun) and zoom (which basemap). */
    fun onMapCamera(p: LngLat, zoom: Double) {
        _mapZoom.value = zoom
        _mapCenter.value = p
        _mapRest.value = org.orbitmaps.app.ui.regions.MapRest(p, zoom)
    }

    // ---- Download helpers (ui/regions: region banner, regions on the route, towns in the downloader) ----

    private val _mapRest = MutableStateFlow<org.orbitmaps.app.ui.regions.MapRest?>(null)

    /** Where the browse map last came to rest (centre and zoom), for the "Download this region?" banner. */
    val mapRest: StateFlow<org.orbitmaps.app.ui.regions.MapRest?> = _mapRest.asStateFlow()

    // The download helpers (map banner, route sheet, place card) use the region list built into the app
    // ([regionList]) until Offline regions is opened: packs.json is read only there, or on a tapped download.

    private val _regionBorders = MutableStateFlow<RegionBorders?>(null)
    private val bordersAsked = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Region border polygons finer than the region list's boxes: the bundled
     * world-borders.json ([WorldBorders], through [WorldRegionBorders]), read
     * on the first call, off the main thread. Null until it is read, and for
     * good when the app bundles none: the boxes of packs.json decide.
     */
    fun regionBorders(): StateFlow<RegionBorders?> {
        if (bordersAsked.compareAndSet(false, true)) {
            viewModelScope.launch {
                _regionBorders.value = withContext(Dispatchers.IO) {
                    val world = worldBaseRead.value
                    val file = world.borders ?: return@withContext null
                    try {
                        bundled.open(file.path)?.use { WorldBorders.parse(it.reader(Charsets.UTF_8)) }
                            ?.takeIf { it.regions.isNotEmpty() }
                            ?.let(::WorldRegionBorders)
                    } catch (e: Exception) {
                        android.util.Log.w("OrbitWorld", "Region borders not readable", e)
                        null
                    }
                }
            }
        }
        return _regionBorders.asStateFlow()
    }

    /**
     * The bundled world place index for the downloader's town search: its
     * towns, cities and states ([TownRegions.KINDS]), read on the first
     * query, off the main thread ([worldSearch]); no hits without one.
     */
    val worldTowns: TownLookup = TownLookup { query, limit ->
        worldSearch.search(query, near = null, limit = limit)
            .filter { it.kind in TownRegions.KINDS }
            .map { TownHit(it.name, LngLat(it.lon, it.lat), it.detail) }
    }

    /**
     * Towns and cities matching [query] in the offline place search: the
     * active region's index and the world index ([worldTowns]) when present.
     * On the phone only; nothing is sent.
     */
    suspend fun findTowns(query: String, limit: Int = 8): List<TownHit> {
        if (PlaceIndex.normalize(query).length < PlaceIndex.MIN_QUERY) return emptyList()
        suspend fun <T> orEmpty(block: suspend () -> List<T>?): List<T> = try {
            block().orEmpty()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        val local = orEmpty { index()?.let { places.search(it, query, null, limit * 2) } }
            .filter { it.kind in org.orbitmaps.app.packs.TownRegions.KINDS }
            .map { TownHit(it.name, LngLat(it.lon, it.lat), it.detail) }
        val world = orEmpty { worldTowns.find(query, limit) }
        return local + world
    }

    /** Where a route from here would start (the GPS fix, else the map centre). */
    fun routeStart(): LngLat? = origin()

    private val _routeOnlineAsked = MutableStateFlow(false)

    /** "Get this route online" was tapped for the destination on screen: its routes and the trip's reroutes may go online. */
    val routeOnlineAsked: StateFlow<Boolean> = _routeOnlineAsked.asStateFlow()

    /** The online routing server the route provider may ask now (routing/OnlineRouting.serverFor). */
    private fun applyOnlineRouting() {
        OnlineRouting.fallback = OnlineRouting.serverFor(online.value, _routeOnlineAsked.value)?.let { ValhallaHttpServer(it, orbit.http, userAgent) }
    }

    /** "Get this route online" in the route sheet: the start and destination go to the routing server, for this trip only. */
    fun routeOnline() {
        if (online.value.routing == null) return
        _routeOnlineAsked.value = true
        applyOnlineRouting()
        requestRoutes()
    }

    /** A new destination, or the trip is over: back to offline-only routing (unless the automatic switch is on). */
    private fun endRouteOnline() {
        if (!_routeOnlineAsked.value) return
        _routeOnlineAsked.value = false
        applyOnlineRouting()
    }

    /** Private mode on or off (Settings, the first-start card). On: nothing online at all. */
    fun setPrivateMode(on: Boolean) {
        updateSettings { it.copy(privateMode = on) }
        if (on) {
            // Online hits on screen were fetched before; the list shows the offline ones only.
            setQuery(_query.value)
            // Online routes on screen: asked again, on the phone (or the sheet says what to download).
            if (_routing.value.online && !_nav.value.active) requestRoutes()
        }
    }

    // ---- Screens & settings --------------------------------------------------

    fun show(screen: Screen) {
        _screen.value = screen
        if (screen == Screen.PACKS) {
            // Show the bundled catalogue at once (offline), and try the live manifest in the background.
            loadBundledRegions()
            // An old list is read again too: a region republished meanwhile (same version, new files)
            // must show its update here (packs/ManifestAge).
            val p = _packs.value
            if (!p.loading && (p.manifest == null || org.orbitmaps.app.packs.ManifestAge.stale(p.manifestAtMs, SystemClock.elapsedRealtime()))) refreshManifest()
        }
    }

    fun updateSettings(change: (OrbitSettings) -> OrbitSettings) {
        val before = store.value
        store.update(change)
        if (before.packsBaseUrl != store.value.packsBaseUrl) {
            _packs.update { it.copy(manifest = null, error = null) }
            if (_screen.value == Screen.PACKS) refreshManifest()
        }
        if (before.batterySaver != store.value.batterySaver) updateBrowseLocation()
        if (before.breakReminder != store.value.breakReminder) tripSafety.scheduleBreak()
    }

    /**
     * Download the offline neural voice model on demand (Settings › Voice). Like a region pack it is
     * fetched ahead of time and never while a drive is in progress
     * ([org.orbitmaps.app.nav.NeuralVoiceDownloadGate]); the foreground download service keeps the
     * process alive. The bytes are verified against the published SHA-256 before the model is used
     * (nav/NeuralVoiceStore); the platform voice keeps speaking until it is ready.
     */
    fun downloadNeuralVoice() {
        if (_neuralVoice.value.downloading) return
        val blocked = org.orbitmaps.app.nav.NeuralVoiceDownloadGate.blockedReason(
            navigating = _nav.value.active,
            userInitiated = true,
        )
        if (blocked != null) {
            _message.value = blocked
            return
        }
        val model = engine.neuralVoiceModel
        _neuralVoice.update { it.copy(downloading = true, fraction = 0f, error = null) }
        neuralVoiceJob = viewModelScope.launch {
            try {
                engine.neuralVoiceStore.install(model) { done, total ->
                    val fraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                    _neuralVoice.update { it.copy(fraction = fraction) }
                }
                _neuralVoice.update { it.copy(downloading = false, installed = true, fraction = 1f) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                _neuralVoice.update { it.copy(downloading = false) }
                throw e
            } catch (e: Exception) {
                _neuralVoice.update {
                    it.copy(downloading = false, installed = engine.neuralVoiceStore.isInstalled(model), error = org.orbitmaps.app.packs.PackDownloads.describe(e))
                }
            }
        }
    }

    /** Stop a running model download. */
    fun cancelNeuralVoiceDownload() {
        neuralVoiceJob?.cancel()
        neuralVoiceJob = null
        _neuralVoice.update { it.copy(downloading = false) }
    }

    /** Delete the downloaded neural voice model (frees its disk); guidance falls back to the device voice. */
    fun removeNeuralVoice() {
        val model = engine.neuralVoiceModel
        engine.neuralVoiceStore.delete(model)
        _neuralVoice.update { it.copy(installed = false, fraction = 0f, error = null) }
    }

    fun setRoutingMode(mode: RoutingMode) = routingPrefs.set(mode)

    /**
     * The costing follows the travel mode (also for the online server); on device the provider adds the options.
     * Private mode keeps routing on the phone whatever the Routing setting says.
     */
    private fun routingConfig(travel: TravelMode): RoutingConfig {
        val s = store.value
        val always = routingMode.value == RoutingMode.ONLINE
        val sw = org.orbitmaps.app.privacy.OnlineSwitches.of(s, alwaysOnlineRouting = always)
        val mode = if (always && org.orbitmaps.app.privacy.OnlinePolicy.allows(org.orbitmaps.app.privacy.OnlineService.ROUTING, sw)) RoutingMode.ONLINE else RoutingMode.ON_DEVICE
        return RoutingConfig(s.valhallaUrl, Units.systemFor(s.units, java.util.Locale.getDefault().country), mode, travel.costing)
    }

    /** Route sheet: pick how to travel. Routes on screen (or a failed request) are asked again for the new mode. */
    fun setTravelMode(mode: TravelMode) {
        walkBack.userChose()
        travelPrefs.setMode(mode)
        rerouteSheet()
    }

    fun setRouteOption(option: RouteOption, on: Boolean) {
        travelPrefs.setOption(option, on)
        if (option.mode == travel.value.mode) rerouteSheet()
    }

    private fun rerouteSheet() {
        val r = _routing.value
        if (r.destination != null && !_nav.value.active && r.choice != travel.value && (r.routes.isNotEmpty() || r.loading || r.error != null)) requestRoutes()
    }

    fun dismissMessage() {
        _message.value = null
        _messageNote.value = null
    }

    // ---- Packs ---------------------------------------------------------------

    fun refreshManifest() {
        val base = store.value.packsBaseUrl
        _packs.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val m = packStore.fetchManifest(base)
                _packs.update { it.copy(manifest = m, manifestAtMs = SystemClock.elapsedRealtime(), loading = false, listOffline = false) }
            } catch (e: Exception) {
                // Offline with a list already loaded: keep using it, say so quietly (not a red error).
                _packs.update { it.refreshFailed() }
            }
        }
    }

    /**
     * Download or update [region] (asks first on mobile data, refuses when storage is short).
     * Returns at once: the storage and network checks read the disk off the main thread.
     *
     * When only the bundled offline index is loaded (no live manifest yet, so
     * [region] is a lightweight stand-in without real download URLs or hashes),
     * the live manifest is fetched first and the authoritative region of the
     * same id is downloaded; offline that fetch fails and the screen says to
     * connect and try again. With a manifest read in the last few minutes the
     * download starts at once; an older one is read again first, so an update
     * fetches the files published now (packs/ManifestAge), and if that read
     * fails the download goes ahead with the list already loaded.
     */
    fun download(region: RegionPack) {
        _packs.update { it.copy(error = null) }
        val loaded = _packs.value.manifest
        if (loaded != null && !org.orbitmaps.app.packs.ManifestAge.stale(_packs.value.manifestAtMs, SystemClock.elapsedRealtime())) {
            downloads.request(region)
            return
        }
        val base = store.value.packsBaseUrl
        _packs.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val m = packStore.fetchManifest(base)
                _packs.update { it.copy(manifest = m, manifestAtMs = SystemClock.elapsedRealtime(), loading = false) }
                val authoritative = m.regions.firstOrNull { it.id == region.id }
                if (authoritative != null) {
                    downloads.request(authoritative)
                } else {
                    _packs.update { it.copy(error = "${region.name} is no longer in the region list.") }
                }
            } catch (e: Exception) {
                if (loaded != null) {
                    // Offline or the server is slow: the list already loaded still names real files.
                    _packs.update { it.copy(loading = false) }
                    downloads.request(region)
                    return@launch
                }
                _packs.update {
                    it.copy(
                        loading = false,
                        error = "Could not reach the pack server to download ${region.name}. " +
                            "Connect to the internet and try again.",
                    )
                }
                // The banner lives on the map, away from the Offline regions error line: say it here too.
                _message.value = "Connect to the internet to download ${region.name}."
            }
        }
    }

    /**
     * Retry the failed download of region [id] (Offline regions, the first-start card) with the files the
     * region list names now. The failed job holds the region as it was listed when it was queued; a region
     * republished since under the same version has other files, and retrying with the old hashes fetches
     * files that fail their checks. So a list older than a few minutes (packs/ManifestAge) is read again
     * first (packs.json, the file Offline regions loads, nothing about the phone); if that does not answer within a few seconds (offline, a slow server),
     * the list already loaded is used, and without one the job's own entry, as before.
     */
    fun retryDownload(id: String) {
        val loaded = _packs.value.manifest
        if (loaded != null && !org.orbitmaps.app.packs.ManifestAge.stale(_packs.value.manifestAtMs, SystemClock.elapsedRealtime())) {
            // Read in the last few minutes: it already names the files published now.
            downloads.retry(id, loaded.regions.firstOrNull { it.id == id })
            return
        }
        val base = store.value.packsBaseUrl
        if (id in _packs.value.rereading) return
        // The row says it is checking the list meanwhile, instead of a Retry that seems to do nothing.
        _packs.update { it.copy(rereading = it.rereading + id) }
        viewModelScope.launch {
            try {
                // The read blocks a thread until it answers; only the wait for it is cut short.
                val fresh = org.orbitmaps.app.packs.ManifestAge.readWithin(viewModelScope, RETRY_LIST_WAIT_MS) { packStore.fetchManifest(base) }
                if (fresh != null) _packs.update { it.copy(manifest = fresh, manifestAtMs = SystemClock.elapsedRealtime(), listOffline = false) }
                val list = fresh ?: _packs.value.manifest
                downloads.retry(id, list?.regions?.firstOrNull { it.id == id })
            } finally {
                _packs.update { it.copy(rereading = it.rereading - id) }
            }
        }
    }

    /** Update every region in [regions] (Offline regions, "Update all"); large updates on mobile data wait for Wi-Fi. */
    fun updateAll(regions: List<RegionPack>) {
        if (regions.isEmpty()) return
        _packs.update { it.copy(error = null) }
        if (!org.orbitmaps.app.packs.ManifestAge.stale(_packs.value.manifestAtMs, SystemClock.elapsedRealtime())) {
            downloads.requestAll(regions)
            return
        }
        // An old list: read it again so the update fetches the files published now (packs/ManifestAge),
        // waiting a few seconds at most, as Retry does; offline or slow, the list already loaded is used.
        val base = store.value.packsBaseUrl
        val ids = regions.map { it.id }.toSet()
        if (_packs.value.rereading.containsAll(ids)) return
        // Meanwhile the screen says it is checking (the status line and the rows), and Update all steps aside.
        _packs.update { it.copy(rereading = it.rereading + ids) }
        viewModelScope.launch {
            try {
                val fresh = org.orbitmaps.app.packs.ManifestAge.readWithin(viewModelScope, RETRY_LIST_WAIT_MS) { packStore.fetchManifest(base) }
                if (fresh != null) _packs.update { it.copy(manifest = fresh, manifestAtMs = SystemClock.elapsedRealtime(), listOffline = false) }
                // Never the built-in list's stand-in entries: they name no real files, so nothing without a real list.
                val queue = org.orbitmaps.app.packs.ManifestAge.toQueue(regions, fresh, _packs.value.manifest)
                if (queue != null) {
                    downloads.requestAll(queue)
                } else {
                    _packs.update { it.copy(error = org.orbitmaps.app.packs.ManifestAge.NEEDS_CONNECTION) }
                    _message.value = org.orbitmaps.app.packs.ManifestAge.NEEDS_CONNECTION
                }
            } finally {
                _packs.update { it.copy(rereading = it.rereading - ids) }
            }
        }
    }

    /** Re-read installed and incomplete regions (off the main thread). */
    private suspend fun readRegions(): List<InstalledRegion> {
        val (installed, incomplete) = downloads.regionsOnDisk()
        _packs.update { it.copy(installed = installed, incomplete = incomplete) }
        // On a cold start a shared place (or the first fix) can come before this first read: its region becomes active now.
        regionsFirstRead.done()?.let(::maybeSwitchRegion)
        return installed
    }

    fun refreshRegions() {
        viewModelScope.launch { readRegions() }
    }

    private suspend fun onDownloadEvent(e: DownloadEvent) {
        android.util.Log.i("OrbitPacks", "download event: ${e.javaClass.simpleName}")
        when (e) {
            is DownloadEvent.Installed -> {
                readRegions()
                val id = e.region.pack.id
                if (e.update) {
                    // Files of the old version are gone: drop what was read from them (all reopen lazily).
                    places.forget(id)
                    if (features?.first == id) features = null
                    viewModelScope.launch(Dispatchers.IO) { engine.offlineRouter.release(id) }
                }
                if (activeRegion.value == null || store.value.activeRegion == null) store.update { it.copy(activeRegion = id) }
                // A part of a split region the user is in takes over from the old region at once.
                _location.value?.let { maybeSwitchRegion(LngLat(it.longitude, it.latitude)) }
                _message.value = "${e.region.pack.name} is ready offline"
            }
            is DownloadEvent.Failed, is DownloadEvent.Cancelled -> readRegions()
        }
    }

    fun delete(id: String) {
        // A region the trip in progress runs through stays until the trip ends (packs/TripRegions).
        // The engine's route is the one being guided (after reroutes too, and for a trip started from the car).
        val n = _nav.value
        val guided = engine.route.value
        val line = n.route?.line.orEmpty() + guided?.geometry?.map { LngLat(it.lng, it.lat) }.orEmpty()
        _packs.value.installed.firstOrNull { it.pack.id == id }?.pack?.let { pack ->
            if (org.orbitmaps.app.packs.TripRegions.blocksDelete(pack.bbox, (n.active && !n.arrived) || guided != null, line)) {
                val why = org.orbitmaps.app.packs.TripRegions.refusal(pack.name)
                _packs.update { it.copy(error = why) }
                _message.value = why
                return
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val gone = (_packs.value.installed + _packs.value.incomplete).firstOrNull { it.pack.id == id }?.pack
            val name = gone?.name ?: id
            val before = packStore.stored(id)?.bytesOnDisk() ?: 0L
            // A download of the region in progress goes too (with its partial files).
            downloads.engine.cancel(id)
            engine.offlineRouter.release(id)
            places.forget(id)
            transit.forget(id)
            if (features?.first == id) features = null
            packStore.delete(id)
            transitPacks.delete(id)
            val installed = readRegions()
            if (store.value.activeRegion == id) {
                // A split region removed after Switch: one of its parts takes over.
                val next = installed.firstOrNull { gone != null && org.orbitmaps.app.packs.Supersession.replaces(it.pack, gone) } ?: installed.firstOrNull()
                store.update { it.copy(activeRegion = next?.pack?.id) }
            }
            _message.value = "$name deleted · ${org.orbitmaps.app.packs.PackDownloads.formatSize(before)} freed"
        }
    }

    fun activate(id: String) {
        chosenRegion = id
        store.update { it.copy(activeRegion = id) }
        _screen.value = Screen.MAP
    }

    // ---- Search --------------------------------------------------------------

    private suspend fun index(): PlaceIndex? {
        val region = activeRegion.value ?: return null
        return places.index(region.pack.id) { region.searchFile() }
    }

    private suspend fun roadFeatures(): RoadFeatures {
        val region = activeRegion.value ?: return RoadFeatures.EMPTY
        features?.let { if (it.first == region.pack.id) return it.second }
        val file = region.file(PackKind.FEATURES) ?: return RoadFeatures.EMPTY
        val f = withContext(Dispatchers.Default) { runCatching { RoadFeatures.parse(org.orbitmaps.app.packs.PackFiles.readText(file)) }.getOrDefault(RoadFeatures.EMPTY) }
        features = region.pack.id to f
        return f
    }

    /** Warm the index when the search box gets focus, so the first keystroke is instant. */
    fun preloadSearch() {
        viewModelScope.launch { runCatching { index() } }
        viewModelScope.launch { runCatching { worldSearch.index() } }
    }

    /** Whether the active region's place index is read and in memory, so a search is answered at once (the end-to-end tests wait for it). */
    fun placeIndexReady(): Boolean = activeRegion.value?.let { places.cached(it.pack.id) } != null

    /**
     * Search as you type: the offline index of the active region at once,
     * with the bundled world index's places it does not answer under them
     * ([localHits]; also in Private mode). Then, not in Private mode: the list
     * offers "Search online" ([searchOnline]) and nothing is sent until it is
     * tapped. Only with "Also search online as you type" on (off by default),
     * outside every downloaded region, the online search server is asked
     * [OnlineSearch.DEBOUNCE_MS] after the last keystroke, its hits listed
     * under the offline ones. Each
     * keystroke cancels the previous query, online request included. A query
     * opened from a link or shared text is never sent unasked, only offered
     * (search/LinkQuery).
     */
    fun setQuery(q: String) {
        _query.value = q
        val fromLink = linkQuery.fromLink(q)
        // "atm", "pharmacy near me": the nearby list (search/categories/CategoryQuery); typing clears the chips' pins.
        categories.nearbyFor(org.orbitmaps.app.search.categories.CategoryQuery.match(q))
        if (q.isNotEmpty()) categoryPins.clear()
        searchJob?.cancel()
        _onlineSearch.value = OnlineSearchState.OFF
        // Coordinates, a plus code, a geo: URI or a map link work here as they do when shared (places/SearchBoxInput).
        val maybeDirect = q.any { it.isDigit() || it == ':' }
        if (!maybeDirect && PlaceIndex.normalize(q).length < PlaceIndex.MIN_QUERY) {
            showOffline(emptyList())
            return
        }
        // Until the phone has answered (the first search may wait for a big region's index), the
        // list does not say "No matches".
        _searching.value = true
        searchJob = viewModelScope.launch {
            val ref = origin()
            val direct = if (maybeDirect) withContext(Dispatchers.Default) { SearchBoxInput.read(q, ref) } else null
            when (direct) {
                is LinkTarget.Point -> {
                    showOffline(listOf(SearchBoxInput.hit(direct, q, _location.value?.let { LngLat(it.longitude, it.latitude) })))
                    return@launch
                }
                // The list stays empty; it says why (ui/SearchResults, SearchBoxInput.note).
                is LinkTarget.Unresolved -> {
                    showOffline(emptyList())
                    return@launch
                }
                is LinkTarget.Search -> {
                    showOffline(localHits(direct.query))
                    return@launch
                }
                null -> Unit
            }
            if (PlaceIndex.normalize(q).length < PlaceIndex.MIN_QUERY) {
                showOffline(emptyList())
                return@launch
            }
            val offline = localHits(q)
            showOffline(offline)
            if (online.value.search == null || PlaceIndex.normalize(q).length < OnlineSearch.MIN_QUERY) return@launch
            // Offline first: online only on a tap, unless "Also search online as you type" is on (privacy/OnlinePolicy).
            if (fromLink || OnlineSearchPolicy.onTapOnly(_mapCenter.value ?: origin(), _packs.value.installed) || !online.value.searchAsYouType) {
                _onlineSearch.value = OnlineSearchState.OFFERED
                return@launch
            }
            _onlineSearch.value = OnlineSearchState.SEARCHING
            delay(OnlineSearch.DEBOUNCE_MS)
            fetchOnline(q, offline)
        }
    }

    /** The phone's own answer to the query on screen: listed, and from now on the list may say "No matches". */
    private fun showOffline(hits: List<PlaceHit>) {
        _results.value = hits
        _searching.value = false
        readingWhenAnswered = places.loading.value
    }

    /** "Search online" tapped: send the current query to the online search server once (never in Private mode). */
    fun searchOnline() {
        val q = _query.value
        if (_onlineSearch.value != OnlineSearchState.OFFERED && _onlineSearch.value != OnlineSearchState.FAILED) return
        if (online.value.search == null || PlaceIndex.normalize(q).length < OnlineSearch.MIN_QUERY) return
        searchJob?.cancel()
        _onlineSearch.value = OnlineSearchState.SEARCHING
        searchJob = viewModelScope.launch { fetchOnline(q, localHits(q)) }
    }

    private suspend fun offlineHits(q: String): List<PlaceHit> {
        // Every downloaded region's index, the active one first; cancelled by the next keystroke,
        // so only the latest query's hits are published.
        val active = activeRegion.value?.pack?.id
        val installed = _packs.value.installed.sortedByDescending { it.pack.id == active }
        return allPacks.search(allPacks.packsOf(installed), q, origin())
    }

    /**
     * Everything the phone itself finds for [q]: the active region's hits,
     * then the bundled world index's (countries, states, cities and towns)
     * that the region does not already answer ([WorldSearch.merge]). Nothing
     * is sent, so this also runs in Private mode.
     */
    private suspend fun localHits(q: String): List<PlaceHit> {
        val offline = offlineHits(q)
        val world = try {
            worldSearch.search(q, origin())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        if (world.isEmpty()) return offline
        // The downloaded regions' indexes were asked, so their boxes stand for "already answered".
        val searched = _packs.value.installed.filter { it.searchFile() != null }
        return WorldSearch.merge(offline, world, WorldSearch.coveredBy(searched))
    }

    private suspend fun fetchOnline(q: String, offline: List<PlaceHit>) {
        val server = online.value.search ?: run {
            _onlineSearch.value = OnlineSearchState.OFF
            return
        }
        val near = _mapCenter.value ?: origin()
        val hits = try {
            onlineSearch.search(server, q, near = near, from = origin())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (hits == null) {
            _onlineSearch.value = OnlineSearchState.FAILED
            return
        }
        // Matches far from the map centre (Photon's fallback when nothing near matches) go last, under "Far away".
        _results.value = SearchMerge.merge(offline, OnlineNearness.arrange(hits, near))
        _onlineSearch.value = OnlineSearchState.DONE
    }

    /** Where routes start: the GPS fix, else (simulation / no fix yet) the map centre. */
    private fun origin(): LngLat? = _location.value?.let { LngLat(it.longitude, it.latitude) } ?: _mapCenter.value

    /** Help improve the map (places/MapQuestions): the installed regions' place indexes near [at], read only when asked; [loadedOnly] reads none. */
    suspend fun mapQuestionIndexes(at: LngLat, loadedOnly: Boolean): List<PlaceIndex> =
        allPacks.indexesNear(allPacks.packsOf(_packs.value.installed), at, org.orbitmaps.app.places.MapQuestions.RADIUS_M, loadedOnly)

    /** Where "near you" is for Help improve the map: the last fix (true), else the map's centre (false). */
    fun mapQuestionsOrigin(): Pair<LngLat, Boolean>? = _location.value?.let { LngLat(it.longitude, it.latitude) to true } ?: _mapCenter.value?.let { it to false }

    /**
     * The active region's places for the category chips, built on the first
     * open from the place index and the road features (both already read for
     * search and navigation), rebuilt only when either changes.
     */
    private suspend fun categoryPlaces(): CategoryPlaces? {
        if (activeRegion.value == null) return null
        val idx = runCatching { index() }.getOrNull()
        val feats = roadFeatures()
        categoryCache?.let { (i, f, p) -> if (i === idx && f === feats) return p }
        val built = withContext(Dispatchers.Default) { CategoryPlaces.build(idx?.categories ?: CategoryCandidates.EMPTY, feats.all) }
        categoryCache = Triple(idx, feats, built)
        return built
    }

    /** The route being navigated (from the car's position) or previewed (from its start), for "Search along route". */
    private fun routeAhead(): RouteAhead? {
        val n = _nav.value
        val r = _routing.value
        val info = (if (n.active) n.route else r.routes.getOrNull(r.selected)) ?: return null
        if (n.active && n.arrived) return null
        val corridor = when (info.mode) {
            TravelMode.WALK -> 400.0
            TravelMode.BIKE -> 600.0
            else -> CategoryPlaces.DEFAULT_CORRIDOR_M
        }
        return RouteAhead(info.line, info.cum, if (n.active) n.hud?.travelled ?: 0.0 else 0.0, corridor, navigating = n.active)
    }

    /**
     * "Go there instead" from the along-route search: [place] becomes the
     * destination (one destination for now; stops along the way come later).
     * In a route preview the options are asked again; while navigating, the
     * new route is computed first and the trip switches to it, so guidance
     * never stops if no route is found. It stays the same trip: the distance
     * driven, the trip time and the mute switch carry over, and the user is
     * told (on screen, and by voice unless muted) that the destination changed.
     * [keepStops] false (the emergency card's "Go") drops the stops still ahead: straight there.
     */
    fun goThereInstead(place: Place, keepStops: Boolean = true) {
        categories.close()
        val n = _nav.value
        if (!n.active || n.arrived) {
            replaceDestinationInPreview(place)
            return
        }
        val from = origin() ?: return
        savedPlaces.remember(place)
        // The stops still ahead stay on the trip: only the destination changes.
        val keptStops = if (keepStops) (legEndTrip ?: n.trip).remaining.filterNot { StopPlan.sameAs(it, place) } else emptyList()
        detourJob?.cancel()
        _message.value = DestinationChange.searching(place.name)
        detourJob = viewModelScope.launch {
            val course = _location.value?.takeIf { it.hasBearing() && it.hasSpeed() && it.speed > 2 }?.bearing?.toDouble()
            val route = try {
                engine.routes(from, course, place.position, keptStops.map { it.position }).firstOrNull()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            val asked = _nav.value
            if (!asked.active || asked.arrived) return@launch
            if (route == null) {
                if (legEndTrip != null) endAfterLegEnd(keptStops, place.name) else _message.value = DestinationChange.noRoute(place.name, _routing.value.destination?.name)
                return@launch
            }
            val info = withContext(Dispatchers.Default) { RoutePrep.single(route, 0, asked.mode, keptStops.map { it.position }) }
            // The trip as it is now (fixes kept coming while the route was built).
            val now = _nav.value
            if (!now.active || now.arrived) return@launch
            val warp = simWarp
            // The same trip on a new route: the Idle of the engine's stop does not end it.
            replanning.during {
                engine.stop()
                _routing.update {
                    it.copy(destination = place, stops = keptStops, loading = false, error = null, routes = listOf(info), stats = listOf(RouteStats(info.duration, info.length)), tags = emptyList(), selected = 0, entrance = null)
                }
                startTrip(now.simulating, continuing = now)
            }
            if (now.simulating) setSimulationSpeed(warp)
            _message.value = DestinationChange.changed(place.name)
            engine.say(DestinationChange.spoken(place.name), org.orbitmaps.app.nav.SoundSource.DESTINATION_CHANGED)
        }
    }

    // ---- Stops (stops/) ----------------------------------------------------------

    private val _stopPick = MutableStateFlow(false)

    /** "Add stop" is waiting for a place: the next one picked (search, saved places, the map) becomes a stop. */
    val stopPick: StateFlow<Boolean> = _stopPick.asStateFlow()

    fun beginAddStop() {
        if (_routing.value.destination != null && !_nav.value.active) _stopPick.value = true
    }

    fun cancelAddStop() {
        _stopPick.value = false
    }

    /** A place picked while "Add stop" waits is the stop, not a new place card or destination. */
    private fun takeStopPick(place: Place): Boolean {
        if (!_stopPick.value) return false
        _stopPick.value = false
        clearSearch()
        categories.close()
        savedPlaces.close()
        savedPlaces.closePage()
        addStop(place)
        return true
    }

    /** The stops still to reach, then the destination (or the station entrance walked to), as the engine keeps them for reroutes. */
    private fun tripWaypoints(stops: List<Place>, destination: Place?, entrance: LngLat?): List<LngLat> =
        org.orbitmaps.app.stops.RerouteWaypoints.trip(stops.map { it.position }, destination?.position, entrance)

    /** A new stop list: when routes are showing (or loading or failed), they are asked again for it. */
    private fun setStops(stops: List<Place>) {
        val r = _routing.value
        _routing.update { it.copy(stops = stops, routes = emptyList(), stats = emptyList(), tags = emptyList(), selected = 0, error = null) }
        if (r.routes.isNotEmpty() || r.loading || r.error != null) requestRoutes()
    }

    /** The place as the last stop before the destination (route preview). */
    fun addStop(place: Place) {
        val r = _routing.value
        val change = StopPlan.add(r.stops, place, r.destination)
        if (!change.changed) {
            _message.value = change.note
            return
        }
        setStops(change.stops)
    }

    fun removeStop(index: Int) = setStops(StopPlan.remove(_routing.value.stops, index))

    /** One step up (-1) or down (+1) in the order. */
    fun moveStop(index: Int, delta: Int) = setStops(StopPlan.moveBy(_routing.value.stops, index, delta))

    /** "Optimise order": the stops in the shortest straight-line order from the start to the destination (stops/StopOrder). */
    fun optimiseStops() {
        val r = _routing.value
        val dest = r.destination ?: return
        val from = origin()
        if (from == null) {
            _message.value = StopText.optimiseNeedsStart()
            return
        }
        val order = StopOrder.optimise(from, r.stops.map { it.position }, dest.position)
        val sorted = StopPlan.reorder(r.stops, order)
        if (sorted == r.stops) {
            _message.value = StopText.alreadyBest()
            return
        }
        _message.value = StopText.reordered()
        setStops(sorted)
    }

    /** Replace the destination in the route preview, keeping the stops. */
    private fun replaceDestinationInPreview(place: Place) {
        val keep = _routing.value.stops.filterNot { StopPlan.sameAs(it, place) }
        if (keep.isEmpty()) {
            routeTo(place)
            return
        }
        savedPlaces.close()
        savedPlaces.closePage()
        savedPlaces.remember(place)
        choose(place)
        _routing.update { it.copy(stops = keep) }
        requestRoutes()
    }

    /**
     * "Add as stop" from the along-route list. While navigating the place becomes the NEXT
     * stop (the trip goes on through it to the same destination); in the route preview it
     * goes where it lies along the route, among the stops.
     */
    fun addAlongRouteStop(place: Place, aheadM: Double) {
        categories.close()
        val n = _nav.value
        if (n.active && !n.arrived) {
            addAsNextStop(place)
            return
        }
        val r = _routing.value
        val info = r.routes.getOrNull(r.selected)
        val along = info?.let { i -> r.stops.map { s -> org.orbitmaps.app.geo.projectOnLine(i.line, i.cum, s.position).second } }.orEmpty()
        val change = StopPlan.insert(r.stops, StopPlan.insertIndexAlong(along, aheadM), place, r.destination)
        if (!change.changed) {
            _message.value = change.note
            return
        }
        savedPlaces.remember(place)
        setStops(change.stops)
    }

    private fun addAsNextStop(place: Place) {
        val dest = _routing.value.destination ?: return
        val trip = legEndTrip ?: _nav.value.trip
        val change = StopPlan.addFirst(trip.remaining, place, dest)
        if (!change.changed) {
            _message.value = change.note
            return
        }
        savedPlaces.remember(place)
        replanTrip(
            stops = change.stops,
            destination = dest,
            searching = StopText.searching(place.name),
            changed = StopText.added(place.name),
            spoken = StopText.addedSpoken(place.name),
            failed = StopText.noRoute(place.name),
            reachedMore = trip.done - _nav.value.trip.done,
        )
    }

    /**
     * The same trip on a new plan (stops still to reach, then [destination]): the route is
     * computed first and the trip switches to it, so guidance never stops when none is found.
     * [reachedMore] counts stops that were reached meanwhile.
     */
    private fun replanTrip(
        stops: List<Place>,
        destination: Place,
        searching: String?,
        changed: String?,
        spoken: String?,
        failed: String?,
        reachedMore: Int = 0,
        onDone: (() -> Unit)? = null,
        onFailed: (() -> Unit)? = null,
    ) {
        val n = _nav.value
        if (!n.active || n.arrived) {
            onFailed?.invoke()
            return
        }
        val from = origin() ?: run {
            onFailed?.invoke()
            return
        }
        detourJob?.cancel()
        searching?.let { _message.value = it }
        // The same destination keeps the station entrance it was walked to.
        val entrance = _routing.value.entrance?.takeIf { _routing.value.destination == destination }
        detourJob = viewModelScope.launch {
            val course = _location.value?.takeIf { it.hasBearing() && it.hasSpeed() && it.speed > 2 }?.bearing?.toDouble()
            suspend fun plan() = try {
                engine.routes(from, course, entrance ?: destination.position, stops.map { it.position }).firstOrNull()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            var route = plan()
            // Guidance stopped at a stop (stops/LegEnd): once more before the trip ends there.
            if (route == null && legEndTrip != null) {
                delay(LEG_END_RETRY_MS)
                route = plan()
            }
            val asked = _nav.value
            if (!asked.active || asked.arrived) return@launch
            if (route == null) {
                if (legEndTrip != null) endAfterLegEnd(stops, stops.firstOrNull()?.name ?: destination.name) else failed?.let { _message.value = it }
                onFailed?.invoke()
                return@launch
            }
            val info = withContext(Dispatchers.Default) { RoutePrep.single(route, 0, asked.mode, stops.map { it.position }) }
            val now = _nav.value
            if (!now.active || now.arrived) return@launch
            val warp = simWarp
            // The same trip on a new plan: the Idle of the engine's stop does not end it.
            replanning.during {
                engine.stop()
                _routing.update {
                    it.copy(destination = destination, stops = stops, loading = false, error = null, routes = listOf(info), stats = listOf(RouteStats(info.duration, info.length)), tags = emptyList(), selected = 0, entrance = entrance)
                }
                startTrip(now.simulating, continuing = now.copy(trip = now.trip.copy(done = now.trip.done + reachedMore)))
            }
            if (now.simulating) setSimulationSpeed(warp)
            changed?.let { _message.value = it }
            spoken?.let { engine.say(it, org.orbitmaps.app.nav.SoundSource.STOP_CHANGED) }
            onDone?.invoke()
        }
    }

    /**
     * "Add as stop" for the places in the highway sheet and on its card (stops/AheadStops): the
     * detour is worked out on the phone only when one is tapped, and nothing is kept past the trip.
     */
    val aheadStops = org.orbitmaps.app.stops.AheadStops(
        scope = viewModelScope,
        now = { SystemClock.elapsedRealtime() },
        trip = { aheadTrip() },
        onDevice = { engine.mode == org.orbitmaps.app.routing.RoutingMode.ON_DEVICE },
        route = { stops -> aheadRoute(stops) },
        replan = { stops, searching, changed, spoken, failed, onDone, onFailed ->
            val dest = _routing.value.destination
            val n = _nav.value
            if (dest == null) {
                onFailed()
            } else {
                replanTrip(
                    stops = stops,
                    destination = dest,
                    searching = searching,
                    changed = changed,
                    spoken = spoken,
                    failed = failed,
                    reachedMore = (legEndTrip ?: n.trip).done - n.trip.done,
                    // The "Adding stop" line gives way to the confirmation with Undo.
                    onDone = {
                        if (changed == null && _message.value == searching) _message.value = null
                        onDone()
                    },
                    onFailed = onFailed,
                )
            }
        },
        message = { _message.value = it },
    )

    /** The trip as it stands, for a place tapped on the road ahead; null when not guiding. */
    private fun aheadTrip(): org.orbitmaps.app.stops.AheadTrip? {
        val n = _nav.value
        if (!n.active || n.arrived) return null
        val info = n.route ?: return null
        val hud = n.hud ?: return null
        val trip = legEndTrip ?: n.trip
        val at = org.orbitmaps.app.stops.AheadStop.stopsAlong(info.legs.endsM, trip.nextLeg, trip.remaining.size, info::toLineMetres) { i ->
            org.orbitmaps.app.geo.projectOnLine(info.line, info.cum, trip.remaining[i].position).second
        }
        return org.orbitmaps.app.stops.AheadTrip(trip.remaining, at, _routing.value.destination, hud.travelled, hud.remainingS, hud.remainingM, info.line, info.cum)
    }

    /** Seconds and metres of the route from the car through [stops] to the destination, on the phone; null when there is none. */
    private suspend fun aheadRoute(stops: List<Place>): Pair<Double, Double>? {
        val r = _routing.value
        val dest = r.destination ?: return null
        val from = origin() ?: return null
        val course = _location.value?.takeIf { it.hasBearing() && it.hasSpeed() && it.speed > 2 }?.bearing?.toDouble()
        val route = engine.routes(from, course, r.entrance ?: dest.position, stops.map { it.position }).firstOrNull() ?: return null
        return route.steps.sumOf { it.duration } to route.distance
    }

    /** "Continue" on the arrival moment at a stop. */
    fun continueFromStop() {
        _nav.update { it.copy(trip = it.trip.continued()) }
    }

    /**
     * "Skip next stop" while navigating: the next stop leaves the trip and the route is asked again
     * through the stops after it, to the same destination. The trip goes on as before while the new
     * route is found, and is unchanged when there is none.
     */
    fun skipNextStop() {
        val n = _nav.value
        if (!n.active || n.arrived) return
        val dest = _routing.value.destination ?: return
        // Going on from a stop Ferrostar completed at: that stop is reached already, the one after it is skipped.
        val trip = legEndTrip ?: n.trip
        val next = trip.next ?: return
        replanTrip(
            stops = trip.remaining.drop(1),
            destination = dest,
            searching = StopText.skipping(next.name),
            changed = StopText.skipped(next.name),
            spoken = StopText.skipped(next.name),
            failed = StopText.skipFailed(next.name),
            reachedMore = trip.done - n.trip.done,
        )
    }

    /**
     * Per fix while a trip has stops: the arrival moment's end, a rebase when the route changed
     * (a reroute), and the next stop reached (the leg's end within the mode's arrival radius).
     */
    private fun advanceStops(info: RouteInfo, hud: HudState, speedMps: Double, newRoute: Boolean) {
        val n = _nav.value
        var trip = n.trip
        if (newRoute) trip = trip.rebased()
        val now = SystemClock.elapsedRealtime()
        trip.arrival?.let { trip = trip.copy(arrival = it.update(now, speedMps)) }
        if (trip.remaining.isNotEmpty() && LegAdvance.reachedNext(trip, info.legs, info.length - hud.remainingM, n.mode.arrivalRadiusM)) {
            trip = trip.reached(now)
            onStopReached(trip)
        }
        if (trip != n.trip) _nav.value = n.copy(trip = trip)
    }

    private fun onStopReached(trip: TripStops) {
        engine.tripWaypoints = tripWaypoints(trip.remaining, _routing.value.destination, _routing.value.entrance)
        _routing.update { it.copy(stops = trip.remaining) }
        trip.arrival?.let { engine.say(it.spoken, org.orbitmaps.app.nav.SoundSource.STOP_REACHED) }
    }

    /**
     * Ferrostar reports the trip complete at the end of a leg: carry on from here through
     * the stops still ahead (the stop there counts as reached). False when this is the
     * arrival (stops/LegEnd) or the route on cannot be started (no position, no destination):
     * the trip ends as it did. With no route on, the trip ends at the stop ([endAfterLegEnd]).
     */
    private fun continueAfterEarlyComplete(ui: NavUi): Boolean {
        val r = _routing.value
        val dest = r.destination ?: return false
        if (origin() == null) return false
        val here = ui.hud?.position ?: _location.value?.let { LngLat(it.longitude, it.latitude) }
        val at = LegEnd.of(here, ui.hud?.remainingM, ui.trip.next?.position, ui.trip.lastReached, r.entrance ?: dest.position)
        if (at !is LegEnd.AtStop) return false
        // Already going on from this stop (Ferrostar repeats its Complete).
        if (legEndTrip != null) return true
        val trip = if (at.reachedNow) ui.trip.reached(SystemClock.elapsedRealtime()) else ui.trip
        legEndTrip = trip
        // A skip or an added stop being planned starts the route on itself (or ends the trip here when there is none).
        if (detourJob?.isActive == true) return true
        replanTrip(
            stops = trip.remaining,
            destination = dest,
            searching = null,
            changed = null,
            spoken = trip.arrival?.spoken?.takeIf { at.reachedNow },
            failed = null,
            reachedMore = trip.done - ui.trip.done,
        )
        return true
    }

    /**
     * No route on from the stop Ferrostar completed at: its guidance has stopped, so the trip ends
     * there and says so, rather than staying "active" with a frozen screen. The [stops] still ahead
     * stay on the destination, ready for directions again.
     */
    private fun endAfterLegEnd(stops: List<Place>, toward: String) {
        legEndTrip = null
        stopNavigation()
        _routing.update { it.copy(stops = stops) }
        _message.value = StopText.legFailed(toward)
        engine.say(StopText.LEG_FAILED_SPOKEN, org.orbitmaps.app.nav.SoundSource.LEG_FAILED)
    }

    // ---- Routing -------------------------------------------------------------

    fun choose(place: Place) {
        endRouteOnline()
        clearSearch()
        _routing.value = RoutingUi(destination = place)
    }

    /**
     * The search box is done with: empty, no list, and the search still running stopped, so
     * online hits that arrive late never bring the list back over the card or the route.
     */
    private fun clearSearch() {
        searchJob?.cancel()
        _query.value = ""
        _results.value = emptyList()
        _onlineSearch.value = OnlineSearchState.OFF
        _searching.value = false
    }

    // ---- Places (places/) ------------------------------------------------------

    /** The place card for [place] (a search result, a long-press, a link); [fly] moves the map there. */
    fun showPlace(place: Place, fly: Boolean = false, zoom: Double? = null) {
        if (takeStopPick(place)) return
        if (_nav.value.active) return
        clearSearch()
        categories.close()
        clearDestination()
        savedPlaces.show(place, fly, zoom)
    }

    /**
     * A long-press on the map: the card opens at once as "Dropped pin", then its
     * title becomes "Near <landmark>, <suburb>, <city>" from the downloaded
     * regions' place indexes (offline, search/PlaceLocator); it stays "Dropped
     * pin" where no index knows anything around the point.
     */
    fun dropPin(p: LngLat) {
        showPlace(Place(PinDescription.DEFAULT_TITLE, null, p))
        val card = savedPlaces.card.value ?: return
        if (card.place.position != p) return // navigation is on: no card opened
        pinJob?.cancel()
        pinJob = viewModelScope.launch {
            val text = describePoint(p) ?: return@launch
            savedPlaces.retitleDroppedPin(card.serial, text)
        }
    }

    private var pinJob: Job? = null

    /**
     * A tap on a named place on the map: its card at once (the map's tiles carry only its name and
     * class), then the phone, hours, website and address the downloaded region's search index holds
     * for it ([MapFeatureTap.details]), as when the same place is opened from a search. On the phone only.
     */
    fun showTappedPlace(place: Place) {
        showPlace(place, fly = true)
        val card = savedPlaces.card.value ?: return
        if (card.place != place) return // navigation is on, or "Add stop" took it
        pinJob?.cancel()
        pinJob = viewModelScope.launch {
            val here = _packs.value.installed.filter { inBbox(it.pack.bbox, place.position) }
            val hits = try {
                allPacks.search(allPacks.packsOf(here), place.name, place.position)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            val details = withContext(Dispatchers.Default) { org.orbitmaps.app.map.MapFeatureTap.details(place, hits) } ?: return@launch
            savedPlaces.addDetails(card.serial, details)
        }
    }

    /** What the region indexes around [p] say about it, or null. */
    private suspend fun describePoint(p: LngLat): String? {
        val here = _packs.value.installed.filter { inBbox(it.pack.bbox, p) && it.searchFile() != null }
        for (r in here) {
            val idx = try {
                places.index(r.pack.id) { r.searchFile() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: continue
            withContext(Dispatchers.Default) { idx.locator.describe(p) }?.let { return it }
        }
        return null
    }

    /** One tap to route: from a place card, Home, Work, a starred or a recent place. Remembered in recents. */
    fun routeTo(place: Place) {
        if (takeStopPick(place)) return
        savedPlaces.close()
        savedPlaces.closePage()
        savedPlaces.remember(place)
        choose(place)
        requestRoutes()
    }

    /**
     * A map link (`geo:`, `google.navigation:`, a map web link) or text shared
     * from another app, read offline: never fetched or expanded (places/MapLinks).
     * Parsed off the main thread (shared text is capped at `SharedText.MAX_TEXT`);
     * a newer link replaces one still being read.
     */
    fun openLink(uri: String?, text: String?, subject: String?) {
        if (_nav.value.active) {
            _message.value = "End navigation first to open a place from another app."
            return
        }
        val ref = origin()
        searchGate.linkOpening()
        linkJob?.cancel()
        linkJob = viewModelScope.launch {
            val target = withContext(Dispatchers.Default) { SharedText.open(uri, text, subject, ref) }
            // A short link hides its place: with the user's yes (or "always"), one request asks where it points (places/ShortLinks).
            val short = ShortLinks.find(uri ?: text)
            if (short == null || !ShortLinks.needsLookup(target)) {
                showLink(target)
                return@launch
            }
            val link = PendingShortLink(short, uri, text, subject, target, ref)
            when {
                settings.value.privateMode -> showLink(ShortLinks.privateModeTarget(target))
                settings.value.alwaysOpenShortLinks -> openShortLink(link)
                else -> shortLinks.ask(link)
            }
        }
    }

    /** The question for a short link ([places/ShortLinkFlow]). */
    val shortLinks = ShortLinkFlow()

    /** "Open" on the short link question: one request to see where the link points, then the place as for any link. */
    fun confirmShortLink() {
        val link = shortLinks.take() ?: return
        linkJob?.cancel()
        linkJob = viewModelScope.launch { openShortLink(link) }
    }

    fun cancelShortLink() {
        shortLinks.cancel()
        searchGate.linkShowedNothing()
    }

    private suspend fun openShortLink(link: PendingShortLink) {
        if (settings.value.privateMode) {
            showLink(ShortLinks.privateModeTarget(link.offline))
            return
        }
        _message.value = ShortLinks.ASKING
        val target = shortLinks.lookup(link)
        _message.value = null
        showLink(target)
    }

    private fun showLink(target: LinkTarget?) {
        // The trip may have started while the link was read.
        if (_nav.value.active) {
            _message.value = "End navigation first to open a place from another app."
            searchGate.linkShowedNothing()
            return
        }
        _screen.value = Screen.MAP
        savedPlaces.closePage()
        if (transit.ui.value.open) transit.close()
        when (target) {
            null -> {
                _message.value = "Orbit found no place in what was shared."
                searchGate.linkShowedNothing()
            }
            is LinkTarget.Unresolved -> {
                _message.value = target.reason
                searchGate.linkShowedNothing()
            }
            is LinkTarget.Point -> {
                val p = target.position
                maybeSwitchRegion(p)
                showPlace(Place(target.label ?: "Shared place", null, p), fly = true, zoom = target.zoom)
                searchGate.linkShown()
                if (_packs.value.installed.none { inBbox(it.pack.bbox, p) } && online.value.none) {
                    _message.value = "This place is outside your downloaded regions. Download its region for the map, search and directions there."
                }
            }
            is LinkTarget.Search -> {
                target.near?.let(::maybeSwitchRegion)
                savedPlaces.close()
                clearDestination()
                if (_packs.value.installed.none { it.searchFile() != null } && online.value.search == null) {
                    _message.value = "Download a region to search for “${target.query}” offline."
                    searchGate.linkShowedNothing()
                    return
                }
                linkQuery.opened(target.query)
                _query.value = target.query
                searchGate.linkShown()
                // Not "No matches" while the indexes are still being read for it.
                _searching.value = true
                target.note?.let { _message.value = it }
                // On a cold start from a link the active region is not known for a moment yet, and the
                // place indexes are still to be read: the query runs once they are, not before
                // (an empty answer from indexes still loading read "No matches offline").
                viewModelScope.launch {
                    org.orbitmaps.app.search.SearchWhenReady.run(
                        target.query,
                        LINK_SEARCH_WAIT_MS,
                        current = { _query.value },
                        ready = {
                            activeRegion.first { it != null }
                            allPacks.warm(allPacks.packsOf(_packs.value.installed), origin())
                        },
                        search = ::setQuery,
                    )
                }
            }
        }
    }

    /** Opens public transport from the GPS fix (or the map centre) to the chosen destination, if any. */
    fun openTransit() {
        val dest = _routing.value.destination
        val label = if (_location.value != null) "Your location" else "Map centre"
        transit.open(activeRegion.value, origin(), label, dest?.position, dest?.name)
    }

    /**
     * "Walk" on a walk of a transit journey: walking directions to its stop, entrance or the
     * destination with the usual navigation, walking for this walk only (as "Walk back" does).
     */
    fun walkToTransitStop(target: org.orbitmaps.app.transit.WalkTarget) {
        transit.close()
        travelPrefs.setMode(walkBack.begin(travel.value.mode))
        val place = Place(target.name, null, target.position)
        savedPlaces.close()
        savedPlaces.closePage()
        choose(place)
        // Guidance starts by itself from a fresh fix; otherwise the walk shows in the route sheet first.
        if (freshFix()) autoStartFor = place
        requestRoutes()
    }

    fun clearDestination() {
        endRouteOnline()
        autoStartFor = null
        _stopPick.value = false
        categories.closeAlongRoute()
        routeJob?.cancel()
        _routing.value = RoutingUi()
        endWalkBack()
    }

    /** The walk back to the car is over: the travel mode from before it comes back. */
    private fun endWalkBack() {
        if (_nav.value.active) return
        walkBack.end()?.let(travelPrefs::setMode)
    }

    // ---- Tracks (tracks/) ------------------------------------------------------

    /**
     * A GPX or KML file opened or shared with Orbit, read offline from its own
     * bytes (tracks/TrackParser): parsed off the main thread, added to the
     * tracks on the phone and shown on the map. Nothing is fetched.
     */
    /** A track handed over as a file path, not a shared file: not read (tracks/TrackImport). */
    fun trackRefused() {
        _message.value = org.orbitmaps.app.tracks.TrackImport.REFUSED
    }

    fun importTrack(bytes: ByteArray?) {
        if (bytes == null || bytes.isEmpty()) {
            _message.value = "Orbit found no track in that file."
            return
        }
        viewModelScope.launch {
            val found = withContext(Dispatchers.Default) {
                org.orbitmaps.app.tracks.TrackParser.parse(bytes, System.currentTimeMillis()) { java.util.UUID.randomUUID().toString() }
            }
            if (found.isEmpty()) {
                _message.value = "Orbit found no track in that file."
                return@launch
            }
            if (_nav.value.active) {
                // Opening a shared file mid-trip saves it and leaves the trip (and the map) as it is.
                val n = tracks.addImported(found)
                _message.value = (if (n == 0) "“${found.first().name}” is already in your tracks" else if (n == 1) "Imported “${found.first().name}”" else "Imported $n tracks") + "; the trip goes on."
                return@launch
            }
            _screen.value = Screen.MAP
            savedPlaces.closePage()
            val n = tracks.addImported(found)
            found.firstOrNull()?.bounds?.let { maybeSwitchRegion(LngLat((it[0] + it[2]) / 2, (it[1] + it[3]) / 2)) }
            _message.value = if (n == 0) "“${found.first().name}” is already in your tracks." else if (n == 1) "Imported “${found.first().name}”." else "Imported $n tracks."
        }
    }

    fun requestRoutes() {
        val dest = _routing.value.destination ?: return
        // The fix, or the map centre when the user moved the map to a start; never a 0 m route from
        // the destination itself or to where the user already is (nav/RouteOrigin).
        val fix = _location.value?.let { LngLat(it.longitude, it.latitude) }
        val from = when (
            val o = org.orbitmaps.app.nav.RouteOrigin.pick(fix, _mapCenter.value, dest.position, _routing.value.stops.isNotEmpty(), gps.hasPermission())
        ) {
            is org.orbitmaps.app.nav.RouteOrigin.Choice.Start -> o.at
            is org.orbitmaps.app.nav.RouteOrigin.Choice.Refuse -> {
                routeJob?.cancel()
                _routing.update { it.copy(loading = false, routes = emptyList(), error = o.message) }
                return
            }
        }
        routeJob?.cancel()
        engine.prepareVoice()
        // The mode's costing, now: the settings collector may not have reconfigured the engine yet.
        val choice = travel.value
        TravelRouting.current = choice
        engine.configure(routingConfig(choice.mode))
        _routing.update { it.copy(loading = true, error = null, routes = emptyList(), choice = choice, online = false, entrance = null) }
        routeJob = viewModelScope.launch {
            try {
                val course = _location.value?.takeIf { it.hasBearing() && it.hasSpeed() && it.speed > 2 }?.bearing?.toDouble()
                // engine.routes computes or fetches off the main thread (NavigationEngine.routes).
                // On foot to a metro station: to the entrance nearest the start (features/StationGates).
                val gate = if (choice.mode == org.orbitmaps.app.nav.TravelMode.WALK) walkGate(dest, from) else null
                val via = _routing.value.stops.map { it.position }
                val found = engine.routes(from, course, gate?.position ?: dest.position, via)
                if (found.isEmpty()) error("No route found")
                if (gate != null) _message.value = "${org.orbitmaps.app.features.StationGates.take(gate)} at ${dest.name}."
                // A long route has thousands of points and annotated segments: its models, the map's
                // GeoJSON and the option cards are built here, off the main thread (nav/RoutePrep),
                // and only the result goes into the state the sheet and the map read.
                val ready = withContext(Dispatchers.Default) { RoutePrep.prepare(found, choice.mode, via) }
                val routes = ready.routes
                val viaServer = engine.mode == RoutingMode.ONLINE || routes.any { OnlineRouting.isOnline(it.route) }
                _routing.update { it.copy(loading = false, routes = routes, stats = ready.stats, tags = ready.tags, selected = 0, online = viaServer, entrance = gate?.position) }
                if (autoStartFor != null && autoStartFor == dest) {
                    autoStartFor = null
                    _requests.tryEmit(UiRequest.START_NAVIGATION)
                }
                if (choice.mode.countsRoadFeatures) countAlongRoutes(routes)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Plain words on screen: no server host names or exception text (routing/RouteErrorText).
                // Routing: Online server past OnlineRouting.CALL_TIMEOUT_MS is an InterruptedIOException.
                _routing.update { it.copy(loading = false, error = org.orbitmaps.app.routing.RouteErrorText.of(e)) }
            }
        }
    }

    /** The entrance of the metro or rail station [dest] nearest [from], when the pack lists its gates. */
    private suspend fun walkGate(dest: Place, from: LngLat): org.orbitmaps.app.features.StationGate? {
        if (dest.kind != "metro" && dest.kind != "station") return null
        return org.orbitmaps.app.transit.TransitGates.walkTarget(gatesNear(dest.position, dest.name), dest.position, from, dest.name)
    }

    /** The entrances of the station at [position] (its place card lists them); empty without gate rows in the pack. */
    suspend fun gatesNear(position: LngLat, name: String?): List<org.orbitmaps.app.features.StationGate> =
        org.orbitmaps.app.features.StationGates.near(org.orbitmaps.app.features.StationGates.parse(roadFeatures().all), position, name)

    /** Tolls and speed cameras on each option, from the pack's road features (offline, after the routes show). */
    private suspend fun countAlongRoutes(routes: List<RouteInfo>) {
        val feats = roadFeatures()
        if (feats.all.isEmpty()) return
        val stats = withContext(Dispatchers.Default) {
            routes.map { r ->
                val on = feats.matchRoute(r.line, r.leftHandTraffic).ahead
                RouteStats(
                    r.duration, r.length, tolls = on.count { it.feature.kind == "toll" }, cameras = on.count { it.feature.kind == "camera" },
                    // Packs built before traffic signals were indexed: no count rather than a false 0.
                    lights = if (feats.knows("signals")) on.count { it.feature.kind == "signals" } else null,
                    // For the electric-car estimate (ev/ChargingPlan); null when the pack has no charging stations to give.
                    chargers = if (feats.knows("charging")) on.filter { it.feature.kind == "charging" } else null,
                )
            }
        }
        _routing.update { if (it.routes === routes) it.copy(stats = stats, tags = ModeTags.tags(it.choice.mode, stats)) else it }
    }

    fun selectRoute(i: Int) {
        _routing.update { if (i in it.routes.indices) it.copy(selected = i) else it }
    }

    fun startNavigation(simulate: Boolean) = startTrip(simulate, continuing = null)

    /**
     * Starts guidance on the selected route: a new trip, or, with [continuing]
     * ("Go there instead" while navigating), the same trip on to a new
     * destination, keeping its distance driven, time and mute switch.
     */
    private fun startTrip(simulate: Boolean, continuing: NavUi?) {
        if (freeDrive.active) stopFreeDrive()
        // A free drive started from the car ends too: its notification would hide the trip's.
        if (org.orbitmaps.app.car.CarTrips.freeDriveOwned) DriveNotices.requestStop()
        val r = _routing.value
        val info = r.routes.getOrNull(r.selected) ?: return
        val sim = simulate || store.value.simulate
        if (continuing == null) {
            // A 0 m route would only say "You have arrived"; a real trip without location never moves.
            val refusal = when {
                org.orbitmaps.app.nav.RouteOrigin.tooShort(info.length, r.stops.isNotEmpty()) -> org.orbitmaps.app.nav.RouteOrigin.ALREADY_HERE
                // Without the precise location (none, or only the approximate one) a real trip never moves: say which.
                !sim -> org.orbitmaps.app.location.LocationAccessText.navigate(gps.access())
                else -> null
            }
            if (refusal != null) {
                _message.value = refusal
                return
            }
        }
        val mode = info.mode
        // An along-route list opened in the route preview was measured from the start, not from the car.
        if (continuing == null) categories.closeAlongRoute()
        // Reroutes during the trip use the mode and options these routes were asked with.
        TravelRouting.current = r.choice
        val reached = continuing?.trip?.done ?: 0
        if (continuing == null) satelliteAutoOpen.onTripStart(sim, SystemClock.elapsedRealtime())
        val fresh = NavUi(active = true, route = info, simulating = sim, sound = engine.soundMode, mode = mode, trip = TripStops(remaining = r.stops, done = reached, legBase = reached))
        _nav.value = if (continuing != null) DestinationChange.continueTrip(continuing, fresh) else fresh
        legEndTrip = null
        _country.value = readCountry(origin())
        lastFixAt = 0L
        navStartedAt = SystemClock.elapsedRealtime()
        if (continuing == null) tripStartedAt = navStartedAt
        lastTravelled = null
        // The same trip on a new route keeps the camera it announced (the route ahead is often the same road).
        if (continuing == null) announcedCamera = null
        if (continuing == null) railWatch.reset()
        if (continuing == null) bumpWatch.reset()
        speedWatch.reset()
        if (continuing == null) tripSafety.onTripStart(sim, mode)
        if (continuing == null) orbit.trips.beginAttended(if (_location.value != null) "Current location" else "Map centre", r.destination?.name.orEmpty()) else tripLogger.changeDestination(r.destination?.name.orEmpty())
        // Reminders belong to the trip: "Go there instead" keeps them, a new trip starts without.
        if (continuing == null) clearReminders()
        simWarp = 1
        _parking.value = emptyList()
        navPositioner = org.orbitmaps.app.location.fusion.PositioningProfile.of(mode).positioner()
        lastShown = null
        parallelRoads.reset()
        otherRoad = null
        updateBrowseLocation()
        clearRouteSetup()
        routeSetupJob = viewModelScope.launch {
            val feats = roadFeatures()
            // Off the main thread: with traffic signals a city pack has thousands of rows.
            val matched = withContext(Dispatchers.Default) { feats.matchRoute(info.line, info.leftHandTraffic) }
            val closures = laneClosuresFor(info, feats)
            if (!RouteSetup.applies(info.route, engine.route.value)) return@launch
            _signalsKnown.value = feats.knows("signals")
            _routeFeatures.value = org.orbitmaps.app.features.WalkFeatures.merge(mode.alongRoute(matched.ahead), matched.walk, mode == org.orbitmaps.app.nav.TravelMode.WALK)
            railCrossings = if (mode.motorised) matched.rail else emptyList()
            speedBreakers = if (mode.motorised) matched.bumps else emptyList()
            _parking.value = if (mode.suggestsParking) matched.parking else emptyList()
            _laneClosures.value = closures
            val built = buildGuidance(info, _routeFeatures.value, closures, matched.landmarks)
            if (!RouteSetup.applies(info.route, engine.route.value)) return@launch
            guidance = built
            engine.voiceGuidance = built
        }
        // The mode's GPS interval: a fix every 2 s on foot, 1 s otherwise.
        engine.start(info.route, sim, r.destination?.name, mode.navigationFixIntervalMs, mode)
        engine.tripWaypoints = tripWaypoints(r.stops, r.destination, r.entrance)
    }

    /**
     * End the trip. The destination stays so the user can ask for directions
     * again from where they are now; the old routes started somewhere else.
     */
    fun stopNavigation() {
        // The engine's stop reports Idle (maybe from a new core with settings changed during the trip).
        if (stopping) return
        stopping = true
        try {
            endTripForParking()
            endRouteOnline()
            detourJob?.cancel()
            aheadStops.reset()
            categories.closeAlongRoute()
            engine.stop()
            _confirmEnd.value = false
            _nav.value = NavUi()
            clearRouteSetup()
            speedWatch.reset()
            clearReminders()
            _routing.update { RoutingUi(destination = it.destination, stops = it.stops) }
            compass.release()
            updateBrowseLocation()
            endWalkBack()
            releaseVoiceAfterEnd()
        } finally {
            stopping = false
        }
    }

    /** "Remind me" on a service area ahead (or off again); kept for this trip only, never stored or sent. */
    fun setReminder(feature: org.orbitmaps.app.features.RoadFeature, on: Boolean) {
        serviceReminders.set(feature, on)
        _reminded.value = serviceReminders.reminded
        // Already within 2 km: say it now rather than at the next fix.
        if (on) lastTravelled?.let(::checkReminders)
    }

    private fun clearReminders() {
        serviceReminders.clear()
        _reminded.value = emptySet()
        noticeJob?.cancel()
        _highwayNotice.value = null
    }

    /**
     * Speaks the reminders due at [travelled] through the voice guidance
     * (TextToSpeech queue, silent when muted) and shows each in the turn card
     * for [NOTICE_MS]. Nothing to do, and nothing done, without reminders.
     */
    private fun checkReminders(travelled: Double) {
        if (serviceReminders.isEmpty) return
        val due = serviceReminders.due(travelled, _routeFeatures.value)
        if (due.isEmpty()) return
        val shownUnits = units.value
        val spokenUnits = RouteGuidance.unitsFor(shownUnits.system == org.orbitmaps.app.format.UnitSystem.IMPERIAL, java.util.Locale.getDefault().country)
        for (p in due) {
            val words = org.orbitmaps.guidance.phrasing.EnglishPhrasebook.spokenDistance(org.orbitmaps.guidance.phrasing.Distances.spoken(p.distanceM, spokenUnits))
            engine.say(org.orbitmaps.app.features.ServiceReminders.spoken(p, words), org.orbitmaps.app.nav.SoundSource.SERVICE_REMINDER)
            _highwayNotice.value = org.orbitmaps.app.ui.HighwayText.notice(p, shownUnits)
        }
        noticeJob?.cancel()
        noticeJob = viewModelScope.launch {
            delay(NOTICE_MS)
            _highwayNotice.value = null
        }
    }

    /**
     * Average-speed zones by voice (TextToSpeech queue, silent when muted):
     * "Average speed check for 5 kilometres" on entry, the average over the
     * zone on the way out.
     */
    private fun sayZone(e: org.orbitmaps.app.features.ZoneTracker.Event) {
        val shownUnits = units.value
        val imperial = shownUnits.system == org.orbitmaps.app.format.UnitSystem.IMPERIAL
        when (e) {
            is org.orbitmaps.app.features.ZoneTracker.Event.Entered -> {
                val spokenUnits = RouteGuidance.unitsFor(imperial, java.util.Locale.getDefault().country)
                val words = org.orbitmaps.guidance.phrasing.EnglishPhrasebook.spokenDistance(org.orbitmaps.guidance.phrasing.Distances.spoken(e.zone.length, spokenUnits))
                engine.say("Average speed check for $words", org.orbitmaps.app.nav.SoundSource.AVERAGE_SPEED_ZONE)
            }
            is org.orbitmaps.app.features.ZoneTracker.Event.Left -> {
                val avg = e.averageKmh ?: return engine.say("End of average speed check", org.orbitmaps.app.nav.SoundSource.AVERAGE_SPEED_ZONE)
                val unit = if (imperial) "miles per hour" else "kilometres per hour"
                engine.say("End of average speed check. Average ${shownUnits.speed(avg / 3.6)} $unit", org.orbitmaps.app.nav.SoundSource.AVERAGE_SPEED_ZONE)
            }
        }
    }

    /**
     * Cancels the route set-up job and forgets the previous route's road features, closed lanes
     * and guidance at once (a step-indexed closure of the old route must never mark a lane of
     * the new one), until the job for the current route has its results.
     */
    private fun clearRouteSetup() {
        routeSetupJob?.cancel()
        routeSetupJob = null
        _routeFeatures.value = emptyList()
        railCrossings = emptyList()
        speedBreakers = emptyList()
        _laneClosures.value = org.orbitmaps.app.lanes.LaneClosures.NONE
        guidance = null
        engine.voiceGuidance = null
    }

    /** Lanes, phrasing, inferred speed limits and junction views for [info] (see guidance/RouteGuidance). */
    private suspend fun buildGuidance(
        info: RouteInfo,
        ahead: List<RouteFeature>,
        closures: org.orbitmaps.app.lanes.LaneClosures = org.orbitmaps.app.lanes.LaneClosures.NONE,
        streetLandmarks: List<org.orbitmaps.app.features.RoadFeature> = emptyList(),
    ): RouteGuidance? {
        val region = activeRegion.value
        val density = region?.let { r -> runCatching { places.index(r.pack.id) { r.searchFile() } }.getOrNull()?.density }
        val units = RouteGuidance.unitsFor(this.units.value.system == org.orbitmaps.app.format.UnitSystem.IMPERIAL, java.util.Locale.getDefault().country)
        val regions = _packs.value.installed.map { it.pack }
        return withContext(Dispatchers.Default) {
            runCatching {
                RouteGuidance.build(
                    info.route, units, density = density ?: org.orbitmaps.app.search.PlaceDensity.EMPTY,
                    // Petrol and charging stations are matched for the highway panel, not as voice landmarks.
                    features = ahead.mapNotNull { f -> f.feature.takeIf { it.kind != "fuel" && it.kind != "charging" } },
                    regions = regions, laneClosures = closures,
                    streetLandmarks = streetLandmarks, landmarksOn = store.value.landmarks,
                    thenWindowM = info.mode.thenWindowM,
                )
            }.getOrNull()
        }
    }

    /** Lanes a car may not use at [info]'s maneuvers (the pack's `lane_closed` rows); none on foot or by bike. */
    private suspend fun laneClosuresFor(info: RouteInfo, feats: RoadFeatures): org.orbitmaps.app.lanes.LaneClosures {
        if (!info.mode.motorised || !feats.knows(org.orbitmaps.app.lanes.LaneAccessWay.KIND)) return org.orbitmaps.app.lanes.LaneClosures.NONE
        return withContext(Dispatchers.Default) {
            runCatching { org.orbitmaps.app.lanes.LaneClosures.build(info.route, info.line, info.cum, feats) }.getOrDefault(org.orbitmaps.app.lanes.LaneClosures.NONE)
        }
    }

    fun requestEndNavigation() {
        if (_nav.value.active) _confirmEnd.value = true
    }

    fun keepNavigating() {
        _confirmEnd.value = false
    }

    /** System Back on the map screen. Returns false when there is nothing to undo (the system closes the app). */
    fun back(): Boolean {
        if (_stopPick.value) { _stopPick.value = false; return true }
        if (freeDrive.active && _screen.value == Screen.MAP) { stopFreeDrive(); return true }
        val n = _nav.value
        return when (
            BackPolicy.decide(_screen.value == Screen.MAP, n.active, n.arrived, _confirmEnd.value, _routing.value.destination != null)
        ) {
            BackAction.CLOSE_SCREEN -> { show(Screen.MAP); true }
            BackAction.FINISH_ARRIVAL -> { finishArrival(); true }
            BackAction.KEEP_NAVIGATING -> { keepNavigating(); true }
            BackAction.CONFIRM_END -> { requestEndNavigation(); true }
            BackAction.CLEAR_DESTINATION -> { clearDestination(); true }
            BackAction.SYSTEM -> false
        }
    }

    /**
     * The end of a trip, for "Where I parked" (trip/ParkingPolicy): the car's last position is remembered
     * after a real drive that arrived or was ended near the destination; never in Private mode.
     */
    private fun endTripForParking(n: NavUi = _nav.value) {
        if (!n.active) return
        val at = n.hud?.position ?: _location.value?.let { LngLat(it.longitude, it.latitude) }
        tripSafety.onTripEnd(n.mode, n.simulating, n.arrived, n.hud?.remainingM, n.drivenM, at)
        tripLogger.end(n.mode, n.simulating, n.drivenM, n.tripTimeS)
    }

    /** "Walk back" on the parked-car card: walking directions to the remembered spot. */
    fun walkBackToCar() {
        val car = tripSafety.parked.value ?: return
        // Walking for this walk only: the mode from before comes back when it is over (trip/WalkBackMode).
        travelPrefs.setMode(walkBack.begin(travel.value.mode))
        val place = Place("Your car", null, LngLat(car.lon, car.lat))
        savedPlaces.close()
        savedPlaces.closePage()
        choose(place)
        requestRoutes()
    }

    /** "Parked here" on a dropped pin or My location: that spot is the car's. */
    fun parkedHere(place: Place) {
        tripSafety.parkAt(place.position)
        savedPlaces.close()
        _message.value = "Saved as where you parked"
    }

    /** "Go" in the emergency card: directions to the nearest hospital, police station or fuel. */
    fun goToHelp(hit: org.orbitmaps.app.search.categories.NearbyPlace) {
        tripSafety.closeEmergency()
        val place = Place(hit.place.name, hit.place.category.placeLabel, hit.place.position)
        val n = _nav.value
        // Mid-trip the help replaces the destination straight away (trip/EmergencyGo).
        when (org.orbitmaps.app.trip.EmergencyGo.way(n.active, n.arrived, freeDrive.active)) {
            org.orbitmaps.app.trip.EmergencyGo.Way.NEW_DESTINATION -> goThereInstead(place, keepStops = false)
            org.orbitmaps.app.trip.EmergencyGo.Way.END_FREE_DRIVE -> {
                stopFreeDrive()
                routeTo(place)
            }
            org.orbitmaps.app.trip.EmergencyGo.Way.FINISH_ARRIVAL -> {
                finishArrival()
                routeTo(place)
            }
            org.orbitmaps.app.trip.EmergencyGo.Way.PREVIEW -> routeTo(place)
        }
    }

    /** The one-shot "Share ETA" text for the trip on screen, or null with no trip. */
    fun etaShareText(): String? {
        val n = _nav.value
        val hud = n.hud ?: return null
        val dest = _routing.value.destination
        val to = dest?.position ?: n.route?.line?.lastOrNull() ?: return null
        val u = units.value
        val arrive = u.clock(System.currentTimeMillis() + (hud.remainingS * 1000).toLong())
        return org.orbitmaps.app.trip.ShareTexts.eta(dest?.name, arrive, u.duration(hud.remainingS), hud.road.takeIf { it.isNotBlank() }, to.lat, to.lon)
    }

    /** Shows [text] in the turn card for a few seconds (the same slot as the service-area reminders). */
    private fun postNotice(text: String) {
        _highwayNotice.value = text
        noticeJob?.cancel()
        noticeJob = viewModelScope.launch {
            delay(BREAK_NOTICE_MS)
            _highwayNotice.value = null
        }
    }

    fun finishArrival() {
        _parking.value = emptyList()
        stopNavigation()
        _routing.value = RoutingUi()
    }

    /** The speaker button: Voice, Alerts only or Mute, for this trip and the next (kept in the settings). */
    fun setSoundMode(mode: org.orbitmaps.app.nav.SoundMode) {
        engine.soundMode = mode
        _nav.update { it.copy(sound = mode) }
        _message.value = mode.changedText
    }

    private var gpsLostJob: Job? = null

    /**
     * Re-armed by every position Ferrostar reports, so it fires only when they stop for
     * [org.orbitmaps.app.nav.GpsSignal.lostAfterMs] (free drive's rule): measured fixes stopped and
     * dead reckoning is not (or no longer) estimating. The speed then shows "—", the car is greyed
     * and no over-speed is judged. One timer per trip, never a polling loop.
     */
    private fun armGpsLost(fixIntervalMs: Long) {
        gpsLostJob?.cancel()
        val trip = navStartedAt
        gpsLostJob = viewModelScope.launch {
            delay(org.orbitmaps.app.nav.GpsSignal.lostAfterMs(fixIntervalMs))
            if (navStartedAt != trip) return@launch
            _nav.update {
                if (!it.active || it.arrived || it.simulating) it
                else it.copy(gpsLost = true, estimating = false, alerts = it.alerts.copy(over = false, overPosted = false))
            }
        }
    }

    fun setSimulationSpeed(warp: Int) {
        simWarp = warp.coerceAtLeast(1)
        engine.setSimulationSpeed(warp)
    }

    private fun onNavigationState(state: NavigationState) {
        val ui = _nav.value
        if (!ui.active) return
        when (val trip = state.tripState) {
            is TripState.Navigating -> {
                if (ui.arrived) return // arrived within the mode's radius; Ferrostar may still send a fix
                val routeInfo = currentRouteInfo(ui.route) ?: return
                val fresh = org.orbitmaps.app.nav.RerouteShown.hud(
                    ui.mode.hud(HudState.from(trip, routeInfo, ui.trip.next?.name ?: _routing.value.destination?.name, guidance?.takeIf { it.route === routeInfo.route }, ui.etaFactor)),
                ) { engine.judgesOffRoute(trip) }
                val now = SystemClock.elapsedRealtime()
                val dt = if (lastFixAt == 0L) 1000L else (now - lastFixAt).coerceIn(100L, 3000L)
                lastFixAt = now
                val raw = trip.userLocation
                // Dead-reckoned through an outage: the GPS signal is lost, the position estimated (nav/GpsSignal).
                val estimatedFix = !ui.simulating && engine.isEstimated(raw.timestamp)
                if (!ui.simulating) armGpsLost(ui.mode.navigationFixIntervalMs)
                // A measured fix only: not the simulator's, not one dead-reckoned through an outage.
                if (!ui.simulating && !estimatedFix) noteRealFix(raw.coordinates.lat, raw.coordinates.lng, raw.timestamp.toEpochMilli(), raw.horizontalAccuracy)
                val p = position(trip, routeInfo, fresh)
                // The limit of the road the car is on: the route's, or the road beside it the car is settled on.
                val hud = otherRoadLimit.hud(shownHud(fresh, ui.hud.takeIf { ui.route === routeInfo }, p), fresh, otherRoad, _country.value, units.value.speedUnit)
                val prev = lastTravelled
                lastTravelled = hud.travelled
                val speed = if (p.held) {
                    0.0
                } else {
                    raw.speed?.value ?: if (prev != null) ((hud.travelled - prev).coerceAtLeast(0.0) / (dt / 1000.0)) else 0.0
                }
                // Driven distance: forward progress only (a reroute restarts "travelled" near 0).
                val step = if (prev != null && routeInfo === ui.route) (hud.travelled - prev).coerceIn(0.0, 500.0) else 0.0
                val tripTime = if (ui.simulating) ui.tripTimeS + dt / 1000.0 * simWarp else (now - tripStartedAt) / 1000.0
                // Display-only ETA correction, eased from the kept factor (EtaCorrection): compared each fix
                // against the route's planned pace, applied next fix to the shown arrival time and the notification.
                val etaFactor = org.orbitmaps.app.nav.EtaCorrection.smoothed(ui.etaFactor, routeInfo.length, routeInfo.duration, ui.drivenM + step, tripTime)
                engine.etaFactor = etaFactor
                // Held still: the same Location object, so nothing keyed on it reruns.
                val shown = lastShown
                if (_location.value == null || shown == null || shown.position != p.position || shown.heading != p.heading) {
                    _location.value = shownLocation(p, raw.timestamp.toEpochMilli(), raw.horizontalAccuracy.takeIf { it.isFinite() && it > 0 }?.toFloat(), simulated = ui.simulating)
                }
                lastShown = p
                val cam = if (ui.mode.warnsSpeedCameras) RoadFeatures.next(_routeFeatures.value, hud.travelled, setOf("camera"), 800.0) else null
                if (cam != null && org.orbitmaps.app.nav.CameraNotice.isNew(cam, announcedCamera)) {
                    announcedCamera = cam.feature
                    val limit = cam.feature.cameraSpeedLimit?.value
                    engine.say(if (limit != null) "Speed camera ahead, limit $limit" else "Speed camera ahead", org.orbitmaps.app.nav.SoundSource.SPEED_CAMERA)
                }
                val rail = railWatch.update(railCrossings, hud.travelled)
                if (rail.say) engine.say(org.orbitmaps.app.nav.RailCrossingWatch.SPOKEN, org.orbitmaps.app.nav.SoundSource.RAIL_CROSSING)
                val bumps = bumpWatch.update(speedBreakers, hud.travelled, speed, store.value.speedBreakers)
                if (bumps.say) engine.say(org.orbitmaps.app.nav.SpeedBreakerWatch.spoken(bumps.sign!!), org.orbitmaps.app.nav.SoundSource.SPEED_BREAKER)
                checkReminders(hud.travelled)
                tripSafety.onFix(speed, ui.simulating)
                tripLogger.onFix(p.position, ui.simulating)
                // Speed warnings: a sped-up simulation's speeds are not driven ones, so no over-speed there;
                // nor on a dead-reckoned position, whose speed is the last measured one carried on.
                val watch = speedWatch.update(
                    routeInfo, hud, speed.coerceAtLeast(0.0), units.value.speedUnit, _routeFeatures.value, tripTime, now,
                    store.value.speedWarning, checkSpeed = ui.mode.motorised && (!ui.simulating || simWarp == 1) && !estimatedFix, motorised = ui.mode.motorised,
                )
                if (watch.chime) engine.tone(org.orbitmaps.app.nav.SoundSource.OVER_LIMIT_TONE)
                for (e in watch.zoneEvents) sayZone(e)
                _nav.value = ui.copy(
                    alerts = watch.alerts,
                    hud = hud,
                    route = routeInfo,
                    arrived = false,
                    recalculating = state.isCalculatingNewRoute || engine.parallelRerouting,
                    rerouteAsked = engine.rerouteAsked,
                    speed = speed.coerceAtLeast(0.0),
                    course = p.heading,
                    fixIntervalMs = dt.toInt(),
                    nextCamera = cam,
                    nextRailCrossing = rail.next,
                    speedBreakers = bumps.sign,
                    accuracyM = raw.horizontalAccuracy.takeIf { it.isFinite() && it > 0 },
                    drivenM = ui.drivenM + step,
                    // A reroute replaced the route: what was driven on the old one stays on the trip rail.
                    progressBeforeM = if (routeInfo === ui.route) ui.progressBeforeM else org.orbitmaps.app.nav.TripProgress.carried(ui.progressBeforeM, ui.route?.length ?: 0.0, ui.hud?.remainingM),
                    tripTimeS = tripTime,
                    etaFactor = etaFactor,
                    gpsLost = estimatedFix,
                    estimating = estimatedFix,
                )
                if (ui.trip.remaining.isNotEmpty() || ui.trip.arrival != null) advanceStops(routeInfo, hud, speed, newRoute = routeInfo !== ui.route)
                // Within the mode's arrival radius with no turn left (Ferrostar's own completion comes at 25 m).
                if (org.orbitmaps.app.nav.Arrival.arrived(ui.mode, hud.remainingM, trip.remainingSteps)) {
                    endTripForParking(_nav.value.copy(arrived = true))
                    engine.stop()
                    sayArrived()
                    _confirmEnd.value = false
                    _nav.update { it.copy(arrived = true) }
                    compass.release()
                    releaseVoiceAfterEnd()
                }
            }
            is TripState.Complete -> {
                // Ferrostar completed a leg at a stop: the trip goes on to the next one.
                if (continueAfterEarlyComplete(ui)) return
                endTripForParking(ui.copy(arrived = true))
                engine.stop()
                sayArrived()
                _confirmEnd.value = false
                _nav.value = ui.copy(arrived = true)
                compass.release()
                releaseVoiceAfterEnd()
            }
            is TripState.Idle -> {
                // Stopped from outside the app UI (the notification's End button): the trip ends as with
                // End in the app, the engine's route cleared too. Not the Idle of a session starting, or of
                // the app restarting the engine for the same trip (a stop added or skipped, a new destination).
                if (org.orbitmaps.app.nav.EngineIdle.endsTrip(ui.arrived, replanning.active, SystemClock.elapsedRealtime() - navStartedAt)) {
                    stopNavigation()
                }
            }
        }
    }

    /**
     * The arrival, said after the guidance stopped (stopping cuts Ferrostar's own arrival prompt): through
     * the engine, so it is heard with the screen off too; guidance, so silent in Alerts only and Mute.
     */
    private fun sayArrived() {
        engine.say(org.orbitmaps.app.nav.Arrival.SPOKEN, org.orbitmaps.app.nav.SoundSource.ARRIVAL)
    }

    /**
     * The shown position for Ferrostar's latest user location: stationary
     * deadband, snapping consistent with Ferrostar's own, heading arbiter,
     * dead-reckoned fixes marked (location/fusion/Positioner).
     */
    private fun position(trip: TripState.Navigating, info: RouteInfo, fresh: HudState): Positioned {
        val raw = trip.userLocation
        val line = routeLine?.takeIf { it.first === info }?.second
            ?: RouteLine.of(info.line, info.cum, info.route).also { routeLine = info to it }
        val fix = Fix(
            position = LngLat(raw.coordinates.lng, raw.coordinates.lat),
            timeMs = raw.timestamp.toEpochMilli(),
            accuracyM = raw.horizontalAccuracy.takeIf { it.isFinite() && it > 0 },
            speedMps = raw.speed?.value,
            courseDeg = raw.courseOverGround?.degrees?.toDouble(),
            courseAccuracyDeg = raw.courseOverGround?.accuracy?.toDouble(),
            estimated = engine.isEstimated(raw.timestamp),
        )
        // Ferrostar's progress (HudState.from gives it in the line's metres): where to look for the right pass of the route.
        val along = fresh.travelled.takeIf { info.lineLength > 0 }
        // GNSS time and the phone clock can disagree: a sample from the last 3 s counts as this fix's.
        val reading = compass.reading()?.copy(timeMs = fix.timeMs)
        val other = parallelStep(fix, info, line, along)
        otherRoad = other?.other
        val p = navPositioner.update(fix, line, Positioner.RouteHint(fresh.position, along, fresh.offRoute, other?.shown, other?.bearing), reading)
        updateCompass()
        return p
    }

    /**
     * The road the car is on when roads run side by side (nav/ParallelRoads), for a motorised trip on real
     * fixes; a car settled on a road beside its route gets a new route from there at once, and is told so.
     */
    private fun parallelStep(fix: Fix, info: RouteInfo, line: RouteLine, along: Double?): org.orbitmaps.app.nav.ParallelRoads.Step? {
        val n = _nav.value
        if (!n.mode.motorised || n.simulating) return null
        val path = routePath?.takeIf { it.first === info }?.second
            ?: org.orbitmaps.app.location.roads.RoadPath.ofRoute(line, info.levels, org.orbitmaps.app.location.roads.RoadPath.roadParts(org.orbitmaps.app.lanes.RouteExtras.of(info.route)?.roads, info.cum))
                .also { routePath = info to it }
        val step = parallelRoads.onFix(fix, path, along, busy = engine.rerouting)
        step.reroute?.let { ask -> if (engine.rerouteFrom(ask.from, ask.bearing, fix.speedMps)) engine.say(ask.notice, org.orbitmaps.app.nav.SoundSource.REROUTE) }
        return step
    }

    /** The on-device match of [trail] onto the pack's roads (location/roads/MatchedRoads); null outside the downloaded regions. */
    private suspend fun matchRoads(trail: List<Fix>): org.orbitmaps.app.location.roads.RoadPath? = withContext(Dispatchers.IO) {
        val at = trail.lastOrNull()?.position ?: return@withContext null
        val region = org.orbitmaps.app.routing.RoutingRegions.choose(_packs.value.installed, listOf(at))?.region ?: return@withContext null
        val costing = org.orbitmaps.app.routing.TravelRouting.current.costing
        org.orbitmaps.app.location.roads.MatchedRoads.parse(engine.offlineRouter.traceAttributes(region, org.orbitmaps.app.location.roads.MatchedRoads.request(trail, costing)))
    }

    /** The HUD for [p] (nav/ShownHud): Ferrostar's HUD with the shown position, the same object while held. */
    private fun shownHud(fresh: HudState, previous: HudState?, p: Positioned): HudState = ShownHud.of(fresh, previous, p)

    /** [loc] as the old-position check weighs it (location/PositionAge.Stamp), timed on the monotonic clock when it can be. */
    private fun stampOf(loc: Location, live: Boolean) = org.orbitmaps.app.location.PositionAge.Stamp(
        org.orbitmaps.app.location.PositionAge.fixTimeMs(loc.time, loc.elapsedRealtimeNanos, System.currentTimeMillis(), SystemClock.elapsedRealtimeNanos()),
        loc.takeIf { it.hasAccuracy() }?.accuracy,
        live,
    )

    /**
     * A fix the phone already had (the last-known cache, or another app's heard passively), shown on
     * the browse map when it is better than what is shown (location/PositionAge.prefer: newer, and never
     * over a current GPS fix). A jump of a kilometre or more starts the positioner afresh there
     * (PositionAge.restartsPositioning), so it is never held as standing still, and the region follows. A
     * cached GPS fix near the shown one only renews its age (standing still the browse stream skips
     * fixes; the deadband keeps the dot and the map as they are). Never
     * recorded in a track (tracks/RecordFeed.CACHED_PROVIDER).
     */
    private fun offerKnownFix(loc: Location) {
        if (_nav.value.active || freeDrive.active) return
        val live = loc.provider == android.location.LocationManager.GPS_PROVIDER
        val stamp = stampOf(loc, live)
        if (!org.orbitmaps.app.location.PositionAge.prefer(shownFix.newest, stamp, System.currentTimeMillis())) return
        noteRealFix(loc.latitude, loc.longitude, loc.time, loc.takeIf { it.hasAccuracy() }?.accuracy?.toDouble())
        val shown = _location.value?.let { LngLat(it.longitude, it.latitude) }
        if (org.orbitmaps.app.location.PositionAge.restartsPositioning(shown?.let { org.orbitmaps.app.geo.haversine(it, LngLat(loc.longitude, loc.latitude)) })) browsePositioner.reset()
        val p = browsePositioner.update(loc.toFix())
        shownFix.note(stamp)
        if (p.held && _location.value != null) return
        _location.value = shownLocation(p, loc.time, loc.takeIf { it.hasAccuracy() }?.accuracy).apply {
            if (!live) provider = org.orbitmaps.app.tracks.RecordFeed.CACHED_PROVIDER
        }
        maybeSwitchRegion(p.position)
    }

    /**
     * The network's position the user asked for (location/NetworkAsk), shown on the browse map by the rule
     * for every fix the phone already had (location/NetworkFix.outcome: never over a GPS fix less than a
     * minute old, always over an old one). Shown, the positioning starts afresh there, so it is never held
     * as standing still at the old spot; it is marked as not the GPS's (never recorded in a track) and drawn
     * with its accuracy circle (map/MapPuck). The GPS stream goes on and its first fix replaces it.
     */
    private fun showNetworkFix(loc: Location): org.orbitmaps.app.location.NetworkFix.Outcome {
        val stamp = stampOf(loc, live = false)
        val outcome = org.orbitmaps.app.location.NetworkFix.outcome(shownFix.newest, stamp, System.currentTimeMillis())
        if (outcome != org.orbitmaps.app.location.NetworkFix.Outcome.SHOW) return outcome
        noteRealFix(loc.latitude, loc.longitude, loc.time, loc.takeIf { it.hasAccuracy() }?.accuracy?.toDouble())
        browsePositioner.reset()
        val p = browsePositioner.update(loc.toFix())
        shownFix.note(stamp)
        _location.value = shownLocation(p, loc.time, loc.takeIf { it.hasAccuracy() }?.accuracy).apply {
            provider = org.orbitmaps.app.tracks.RecordFeed.CACHED_PROVIDER
        }
        maybeSwitchRegion(p.position)
        return outcome
    }

    /**
     * A platform location for the puck and route requests: the shown position, with a bearing only when there
     * is a heading, and the altitude of the real GPS fix it came from (for a recorded track). A [simulated]
     * position is marked so it is never recorded (tracks/RecordFeed).
     */
    private fun shownLocation(p: Positioned, timeMs: Long, accuracyM: Float?, simulated: Boolean = false): Location =
        Location(org.orbitmaps.app.tracks.RecordFeed.provider(simulated)).apply {
            latitude = p.position.lat
            longitude = p.position.lon
            time = timeMs
            accuracyM?.let { accuracy = it }
            speed = if (p.held) 0f else p.speedMps.toFloat()
            p.heading?.let { bearing = it.toFloat() }
            if (!simulated) gps.altitudeAt(timeMs)?.let { altitude = it }
        }

    /**
     * Rotation-vector heading only while navigating with the screen on (the
     * navigation map is heading-up) and the arbiter has nothing better (no
     * usable course, no route bearing: off the route and slow), or on foot
     * below running pace, where it shows which way the walker faces. Kept on for
     * [CompassLifecycle.LINGER_MS] after the last need (timed on its own, so
     * it goes off even when no fix follows); off in simulation, after arrival
     * and in the background.
     */
    private fun updateCompass() {
        val n = _nav.value
        compass.update(active = foreground && n.active && !n.simulating && !n.arrived, wanted = navPositioner.wantsCompass)
    }

    /** After an automatic reroute Ferrostar navigates a new route: rebuild the route model for it. */
    private fun currentRouteInfo(known: RouteInfo?): RouteInfo? {
        val r = engine.route.value ?: return known
        if (known != null && known.route === r) return known
        val mode = known?.mode ?: _nav.value.mode
        val rebuilt = RouteInfo(r, known?.index ?: 0, mode, _nav.value.trip.remaining.map { it.position })
        // The old route's features, closures and guidance go now, not when the new ones are ready.
        clearRouteSetup()
        routeSetupJob = viewModelScope.launch {
            val feats = roadFeatures()
            val matched = withContext(Dispatchers.Default) { feats.matchRoute(rebuilt.line, rebuilt.leftHandTraffic) }
            val closures = laneClosuresFor(rebuilt, feats)
            if (!RouteSetup.applies(r, engine.route.value)) return@launch
            _signalsKnown.value = feats.knows("signals")
            _routeFeatures.value = org.orbitmaps.app.features.WalkFeatures.merge(mode.alongRoute(matched.ahead), matched.walk, mode == org.orbitmaps.app.nav.TravelMode.WALK)
            railCrossings = if (mode.motorised) matched.rail else emptyList()
            speedBreakers = if (mode.motorised) matched.bumps else emptyList()
            _laneClosures.value = closures
            val built = buildGuidance(rebuilt, _routeFeatures.value, closures, matched.landmarks)
            if (!RouteSetup.applies(r, engine.route.value)) return@launch
            guidance = built
            engine.voiceGuidance = built
        }
        return rebuilt
    }

    private fun msUntilNextSunEvent(): Long = org.orbitmaps.app.theme.ThemeClock.msUntilNextSunEvent(System.currentTimeMillis(), origin())

    /**
     * Straight-line distance from where the user is to [p], or null without a real, recent fix
     * (location/FixDistance): never from the map centre, which would read as a distance from you.
     */
    fun distanceTo(p: LngLat): Double? {
        val loc = _location.value ?: return null
        val tracking = browseTracking && browseJob?.isActive == true
        return org.orbitmaps.app.location.FixDistance.from(LngLat(loc.longitude, loc.latitude), loc.time, System.currentTimeMillis(), tracking, p)
    }

    private fun readCountry(at: LngLat? = null): String? {
        // Where the user is (installed region's country, else the country table) before
        // the phone's network/SIM: an emulator or a foreign SIM says nothing about the road.
        val pack = at?.let { p -> CountryLocator.resolve(null, p, _packs.value.installed.map { it.pack })?.take(2) }
        val tm = runCatching { getApplication<Application>().getSystemService(TelephonyManager::class.java) }.getOrNull()
        val network = runCatching { tm?.networkCountryIso }.getOrNull()
        val sim = runCatching { tm?.simCountryIso }.getOrNull()
        return RoadSigns.signCountry(pack, network, sim, java.util.Locale.getDefault().country)
    }

    // ---- Free drive and launch actions (drive/) ------------------------------

    /** A tap on "Drive": the activity asks for the notification permission first, then calls [startFreeDrive]. */
    fun requestFreeDrive() {
        _requests.tryEmit(UiRequest.START_FREE_DRIVE)
    }

    /**
     * Free drive: the car puck, the follow camera, the road, speed, limit and what is ahead, with no
     * route. One GPS stream at the guidance rate and the same foreground service (screen off keeps
     * working); [stopFreeDrive] ends all of it.
     */
    fun startFreeDrive() {
        if (_nav.value.active || freeDrive.active) return
        org.orbitmaps.app.location.LocationAccessText.drive(gps.access())?.let {
            _message.value = it
            return
        }
        _screen.value = Screen.MAP
        savedPlaces.close()
        savedPlaces.closePage()
        categories.close()
        clearDestination()
        engine.prepareVoice()
        _country.value = readCountry(origin())
        freeDrive.start()
        updateBrowseLocation()
        freeDriveRegion = activeRegion.value?.pack?.id
        // The phone's free drive from here on: a car disconnecting does not end it.
        org.orbitmaps.app.car.CarTrips.endFreeDrive()
        DriveNotices.set(NotificationCards.freeDrive("", null))
        DriveNotices.onStop(::stopFreeDrive)
        org.orbitmaps.app.drive.FreeDriveService.start(getApplication())
        freeDriveJob?.cancel()
        freeDriveJob = viewModelScope.launch {
            freeDrive.ui.collect { ui ->
                val p = ui.shown ?: return@collect
                if (!ui.gpsLost) noteRealFix(p.position.lat, p.position.lon, ui.fixTimeMs, ui.accuracyM)
                // Held at a stop: the same shown position, so nothing keyed on it reruns.
                if (!(p.held && _location.value != null)) {
                    _location.value = shownLocation(p, ui.fixTimeMs, ui.accuracyM?.toFloat())
                    maybeSwitchRegion(p.position)
                }
                val region = activeRegion.value?.pack?.id
                if (region != freeDriveRegion) {
                    freeDriveRegion = region
                    freeDrive.reloadFeatures()
                }
                DriveNotices.set(NotificationCards.freeDrive(ui.road, ui.limit))
            }
        }
    }

    fun stopFreeDrive() {
        if (!freeDrive.active && freeDriveJob == null) return
        freeDriveJob?.cancel()
        freeDriveJob = null
        freeDrive.stop()
        DriveNotices.set(null)
        DriveNotices.onStop(null)
        org.orbitmaps.app.drive.FreeDriveService.stop(getApplication())
        updateBrowseLocation()
        releaseVoiceAfterEnd()
    }

    /** What a launcher shortcut, the home-screen widget or the quick-settings tile asked for (drive/LaunchRouting). */
    fun onLaunchAction(action: LaunchAction) {
        viewModelScope.launch {
            // A cold start from the widget: Home and Work are read from the file first.
            savedPlaces.awaitLoaded()
            runLaunchAction(action)
        }
    }

    private fun runLaunchAction(action: LaunchAction) {
        val n = _nav.value
        when (val plan = LaunchRouting.plan(action, savedPlaces.data.value, navigating = n.active, freeDriving = freeDrive.active)) {
            LaunchPlan.FreeDrive -> requestFreeDrive()
            LaunchPlan.FocusSearch -> {
                stopFreeDrive()
                _screen.value = Screen.MAP
                _searchFocusWanted.value = true
            }
            is LaunchPlan.Navigate -> {
                stopFreeDrive()
                _screen.value = Screen.MAP
                val place = plan.place.toPlace()
                if (!gps.hasPermission() || freshFix()) {
                    routeTo(place)
                    autoStartFor = place
                    return
                }
                // A cold start from the shortcut or the widget: the map centre is where the map was left
                // and a cached fix can be hours old, so a route from either starts somewhere else and the
                // trip opens with "Rerouting…" and the wrong distance. Wait for a fresh fix first.
                savedPlaces.close()
                savedPlaces.closePage()
                savedPlaces.remember(place)
                choose(place)
                autoStartFor = place
                _routing.update { it.copy(loading = true) }
                routeJob?.cancel()
                routeJob = viewModelScope.launch {
                    val fix = withTimeoutOrNull(LAUNCH_FIX_WAIT_MS) { _liveFixAt.first { freshFix(it) } }
                    if (_routing.value.destination != place) return@launch
                    if (fix == null) {
                        autoStartFor = null
                        _routing.update { it.copy(loading = false, error = org.orbitmaps.app.nav.RouteOrigin.NO_FIX_YET) }
                        return@launch
                    }
                    requestRoutes()
                }
            }
            is LaunchPlan.Tell -> {
                _message.value = plan.message
                if (plan.openSaved) savedPlaces.openPage()
            }
        }
    }

    /** A live fix came in lately, so the shown position is where the phone is now (nav/RouteOrigin.freshFix). */
    private fun freshFix(at: Long? = _liveFixAt.value): Boolean =
        _location.value != null && org.orbitmaps.app.nav.RouteOrigin.freshFix(at, SystemClock.elapsedRealtime())

    override fun onCleared() {
        stopFreeDrive()
        compass.release()
        // A trip started from the car goes on without this screen; so does one started here (the
        // picture-in-picture window closed, Orbit swiped away): the engine finishes it and then shuts down.
        if (!org.orbitmaps.app.car.CarTrips.keepsEngine()) engine.continueUnattended(_nav.value.mode)
        // Its diary entry and parking spot then come from the app, which follows the trip to its end.
        val n = _nav.value
        if (org.orbitmaps.app.trip.TripHandover.handsOver(n.active, n.arrived) && !org.orbitmaps.app.car.CarTrips.owned) {
            orbit.trips.continueDetached(
                n.mode, n.simulating, n.drivenM, n.tripTimeS,
                n.hud?.position ?: _location.value?.let { LngLat(it.longitude, it.latitude) }, n.hud?.remainingM,
                org.orbitmaps.app.trip.TripKeeper.engineSteps(engine.state, engine.route, n.mode, engine::completesLeg),
            )
        }
        // The recording is on disk (written when Orbit left the screen) and comes back at the next
        // start; with this screen gone nothing feeds it, so its service and notification go too, and
        // the notification's Stop no longer holds on to this view model.
        org.orbitmaps.app.service.RecordingService.onStop(null)
        org.orbitmaps.app.service.RecordingService.stop(getApplication())
        super.onCleared()
    }

    private companion object {
        /** How long a service-area reminder stays in the turn card. */
        const val NOTICE_MS = 8_000L

        /** How long a search from a link waits for the region and its place indexes on a cold start. */
        const val LINK_SEARCH_WAIT_MS = 15_000L

        /** How long "Navigate home" from a shortcut waits for a GPS fix before routing. */
        const val LAUNCH_FIX_WAIT_MS = 30_000L

        /** After Ferrostar completed a leg at a stop and no route on was found, the wait before asking once more. */
        const val LEG_END_RETRY_MS = 3_000L
        /** The break prompt stays a little longer than a reminder: it is read at a glance, once. */
        const val BREAK_NOTICE_MS = 15_000L

        /** How long Retry and Update all wait for the region list to be read again before they go on with the one they have. */
        const val RETRY_LIST_WAIT_MS = 5_000L
    }
}
