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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.orbitmaps.app.features.RoadFeatures
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.geo.inBbox
import org.orbitmaps.app.guidance.CountryLocator
import org.orbitmaps.app.guidance.RouteGuidance
import org.orbitmaps.app.location.GnssMonitor
import org.orbitmaps.app.location.GnssSnapshot
import org.orbitmaps.app.location.GpsLocationProvider
import org.orbitmaps.app.map.MapTheme
import org.orbitmaps.app.nav.HudState
import org.orbitmaps.app.nav.RouteInfo
import org.orbitmaps.app.nav.RoutingConfig
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.PackManifest
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.places.LinkTarget
import org.orbitmaps.app.places.MapLinks
import org.orbitmaps.app.places.PlacesBook
import org.orbitmaps.app.places.PlacesRecovery
import org.orbitmaps.app.places.SharedText
import org.orbitmaps.app.routing.OfflineRoutingException
import org.orbitmaps.app.routing.RoutingMode
import org.orbitmaps.app.routing.RoutingPrefs
import org.orbitmaps.app.search.PlaceHit
import org.orbitmaps.app.search.PlaceIndex
import org.orbitmaps.app.search.PlaceSearch
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.theme.Sun
import org.orbitmaps.app.transit.TransitController
import org.orbitmaps.app.transit.TransitPacks
import org.orbitmaps.app.theme.ThemeResolver
import org.orbitmaps.app.ui.BackAction
import org.orbitmaps.app.ui.BackPolicy
import org.orbitmaps.app.ui.RoadSigns
import org.orbitmaps.app.ui.RouteOptions
import org.orbitmaps.app.ui.RouteStats
import uniffi.ferrostar.TripState

data class Place(val name: String, val kind: String?, val position: LngLat)

data class PacksUi(
    val manifest: PackManifest? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val installed: List<InstalledRegion> = emptyList(),
    /** Region id → 0..1 while downloading. */
    val progress: Map<String, Float> = emptyMap(),
)

data class RoutingUi(
    val destination: Place? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val routes: List<RouteInfo> = emptyList(),
    /** Per option: time, distance and what the pack's road features say lies on it (tolls, cameras). */
    val stats: List<RouteStats> = emptyList(),
    val tags: List<List<String>> = emptyList(),
    val selected: Int = 0,
)

/** Live navigation as the HUD sees it. */
data class NavUi(
    val active: Boolean = false,
    val hud: HudState? = null,
    val route: RouteInfo? = null,
    val arrived: Boolean = false,
    val recalculating: Boolean = false,
    /** m/s, from the fix (or derived from successive fixes when the provider has none). */
    val speed: Double = 0.0,
    val course: Double? = null,
    /** ms since the previous fix: how long the camera eases to the new pose. */
    val fixIntervalMs: Int = 1000,
    val nextCamera: RouteFeature? = null,
    val simulating: Boolean = false,
    val muted: Boolean = false,
    /** Horizontal accuracy of the last fix (m), for the GPS-quality chip. */
    val accuracyM: Double? = null,
    /** Distance actually driven this trip (m), across reroutes. */
    val drivenM: Double = 0.0,
    /** Trip time (s); in simulation the simulated time, at the chosen speed-up. */
    val tripTimeS: Double = 0.0,
)

enum class Screen { MAP, PACKS, SETTINGS }

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val orbit = app as OrbitApp
    private val store = orbit.settings
    private val packStore = orbit.packs
    private val gps: GpsLocationProvider = orbit.gps
    private val engine = orbit.navigation

    val settings: StateFlow<OrbitSettings> = store.settings

    private val routingPrefs = RoutingPrefs(app)
    /** On device (default) or the online Valhalla server. */
    val routingMode: StateFlow<RoutingMode> = routingPrefs.mode

    private val _screen = MutableStateFlow(Screen.MAP)
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    private val _packs = MutableStateFlow(PacksUi(installed = packStore.installed()))
    val packs: StateFlow<PacksUi> = _packs.asStateFlow()

    /** Last known position while browsing (GPS), or the simulated/real car while navigating. */
    private val _location = MutableStateFlow<Location?>(null)
    val location: StateFlow<Location?> = _location.asStateFlow()

    private val _hasPermission = MutableStateFlow(gps.hasPermission())
    val hasPermission: StateFlow<Boolean> = _hasPermission.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()
    private val _results = MutableStateFlow<List<PlaceHit>>(emptyList())
    val results: StateFlow<List<PlaceHit>> = _results.asStateFlow()

    private val _routing = MutableStateFlow(RoutingUi())
    val routing: StateFlow<RoutingUi> = _routing.asStateFlow()

    private val _nav = MutableStateFlow(NavUi())
    val nav: StateFlow<NavUi> = _nav.asStateFlow()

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

    private val _systemDark = MutableStateFlow(false)
    private val _now = MutableStateFlow(System.currentTimeMillis())
    private val _powerSave = MutableStateFlow(false)

    /** Map centre reported by the map, used for search ranking and the sun when there is no fix. */
    private val _mapCenter = MutableStateFlow<LngLat?>(null)

    val activeRegion: StateFlow<InstalledRegion?> = combine(_packs, settings) { p, s ->
        p.installed.firstOrNull { it.pack.id == s.activeRegion && it.file(PackKind.MAP) != null }
            ?: p.installed.firstOrNull { it.file(PackKind.MAP) != null }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Auto (default): dark at night where the user is, or whenever the phone is in dark mode. */
    val mapTheme: StateFlow<MapTheme> = combine(settings, _systemDark, _now, _location, _mapCenter) { s, dark, now, loc, center ->
        val p = loc?.let { LngLat(it.longitude, it.latitude) } ?: center ?: activeRegion.value?.pack?.center?.let { LngLat(it[0], it[1]) }
        if (ThemeResolver.isDark(s.theme, dark, maxOf(now, System.currentTimeMillis()), p)) MapTheme.NIGHT else MapTheme.DAY
    }.stateIn(viewModelScope, SharingStarted.Eagerly, MapTheme.NIGHT)

    /** Battery saver: the user's switch or the system power-save mode. */
    val batterySaver: StateFlow<Boolean> = combine(settings, _powerSave) { s, ps -> s.batterySaver || ps }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val units: StateFlow<Units> = settings.map { orbit.units() }.stateIn(viewModelScope, SharingStarted.Eagerly, orbit.units())

    /** Offline public transport (ui/transit): timetable pack per region, journeys planned on the phone. */
    private val transitPacks = TransitPacks(java.io.File(app.filesDir, "transit"), orbit.http)
    val transit = TransitController(viewModelScope, transitPacks, packsBaseUrl = { store.value.packsBaseUrl })

    /** Saved places, recent destinations and the place card (places/): one file on the phone, never sent. */
    val savedPlaces = PlacesBook(viewModelScope, java.io.File(app.filesDir, "places"))

    private val places = PlaceSearch(viewModelScope)
    private var features: Pair<String, RoadFeatures>? = null
    private var browseJob: Job? = null
    private var browseInterval = 0L
    private var searchJob: Job? = null
    private var routeJob: Job? = null
    private var foreground = false
    private var lastFixAt = 0L
    private var navStartedAt = 0L
    private var lastTravelled: Double? = null
    private val _routeFeatures = MutableStateFlow<List<RouteFeature>>(emptyList())
    /** Speed cameras, tolls and services along the route being navigated. */
    val routeFeatures: StateFlow<List<RouteFeature>> = _routeFeatures.asStateFlow()
    private var announcedCamera: RouteFeature? = null
    /** guidance-core additions for the route being navigated (built off the main thread). */
    @Volatile private var guidance: RouteGuidance? = null
    private val _parking = MutableStateFlow<List<Pair<org.orbitmaps.app.features.RoadFeature, Double>>>(emptyList())
    /** Car parks near the destination of the trip being navigated (closest first). */
    val parking: StateFlow<List<Pair<org.orbitmaps.app.features.RoadFeature, Double>>> = _parking.asStateFlow()
    private var simWarp = 1
    private val gnssMonitor = GnssMonitor(app)

    /** Satellite status while someone collects it (the satellite panel is open). */
    fun gnss(): Flow<GnssSnapshot> = gnssMonitor.updates()

    init {
        engine.offlineRegions = { _packs.value.installed }
        viewModelScope.launch {
            combine(settings, routingMode) { s, mode -> s to mode }.collect { (s, mode) ->
                engine.configure(RoutingConfig(s.valhallaUrl, Units.systemFor(s.units, java.util.Locale.getDefault().country), mode))
            }
        }
        viewModelScope.launch { engine.state.collect(::onNavigationState) }
        viewModelScope.launch { engine.isSimulating.collect { sim -> _nav.update { it.copy(simulating = sim) } } }
        // Theme clock: wake up at the next sunrise/sunset (at least every 15 min, in case
        // the position moved far), not every minute.
        viewModelScope.launch {
            while (true) {
                _now.value = System.currentTimeMillis()
                delay(msUntilNextSunEvent().coerceIn(60_000L, 900_000L))
            }
        }
        refreshPowerSave()
        viewModelScope.launch {
            savedPlaces.recovery.collect { r ->
                when (r) {
                    PlacesRecovery.FROM_BACKUP -> _message.value = "Saved places were damaged on disk; the previous copy was restored."
                    PlacesRecovery.RESET -> _message.value = "Saved places could not be read and were reset."
                    PlacesRecovery.NONE -> Unit
                }
            }
        }
    }

    // ---- Lifecycle -----------------------------------------------------------

    fun setForeground(fg: Boolean) {
        foreground = fg
        if (fg) {
            _country.value = readCountry(origin())
            _hasPermission.value = gps.hasPermission()
            refreshPowerSave()
            _now.value = System.currentTimeMillis()
        }
        updateBrowseLocation()
    }

    fun setSystemDark(dark: Boolean) {
        _systemDark.value = dark
    }

    fun onPermissionResult(granted: Boolean) {
        _hasPermission.value = granted
        updateBrowseLocation()
    }

    fun refreshPowerSave() {
        val pm = getApplication<Application>().getSystemService(PowerManager::class.java)
        _powerSave.value = pm?.isPowerSaveMode == true
        updateBrowseLocation()
    }

    /**
     * Browsing location: 5 s updates (10 s in battery saver), only while the
     * app is visible and not navigating. Navigation gets its own 1 s stream
     * through Ferrostar, which keeps running with the screen off.
     */
    private fun updateBrowseLocation() {
        val want = foreground && !_nav.value.active && _hasPermission.value
        if (!want) {
            browseJob?.cancel()
            browseJob = null
            return
        }
        val saver = store.value.batterySaver || _powerSave.value
        val interval = if (saver) GpsLocationProvider.BROWSE_SAVER_INTERVAL_MS else GpsLocationProvider.BROWSE_INTERVAL_MS
        if (browseJob?.isActive == true && browseInterval == interval) return
        browseJob?.cancel()
        browseInterval = interval
        browseJob = viewModelScope.launch {
            gps.locationUpdates(interval).collect { loc ->
                _location.value = loc
                maybeSwitchRegion(LngLat(loc.longitude, loc.latitude))
            }
        }
    }

    private fun maybeSwitchRegion(p: LngLat) {
        val current = activeRegion.value
        if (current != null && inBbox(current.pack.bbox, p)) return
        val inside = _packs.value.installed.firstOrNull { it.file(PackKind.MAP) != null && inBbox(it.pack.bbox, p) } ?: return
        store.update { it.copy(activeRegion = inside.pack.id) }
    }

    fun onMapCenter(p: LngLat) {
        _mapCenter.value = p
    }

    // ---- Screens & settings --------------------------------------------------

    fun show(screen: Screen) {
        _screen.value = screen
        if (screen == Screen.PACKS && _packs.value.manifest == null && !_packs.value.loading) refreshManifest()
    }

    fun updateSettings(change: (OrbitSettings) -> OrbitSettings) {
        val before = store.value
        store.update(change)
        if (before.packsBaseUrl != store.value.packsBaseUrl) {
            _packs.update { it.copy(manifest = null, error = null) }
            if (_screen.value == Screen.PACKS) refreshManifest()
        }
        if (before.batterySaver != store.value.batterySaver) updateBrowseLocation()
    }

    fun setRoutingMode(mode: RoutingMode) = routingPrefs.set(mode)

    fun dismissMessage() {
        _message.value = null
    }

    // ---- Packs ---------------------------------------------------------------

    fun refreshManifest() {
        val base = store.value.packsBaseUrl
        _packs.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val m = packStore.fetchManifest(base)
                _packs.update { it.copy(manifest = m, loading = false) }
            } catch (e: Exception) {
                _packs.update { it.copy(loading = false, error = "Could not load the pack list from $base (${e.message ?: e.javaClass.simpleName})") }
            }
        }
    }

    fun download(region: RegionPack) {
        if (region.id in _packs.value.progress) return
        val base = store.value.packsBaseUrl
        _packs.update { it.copy(progress = it.progress + (region.id to 0f), error = null) }
        viewModelScope.launch {
            var lastUi = 0L
            try {
                packStore.install(base, region, PackKind.DEFAULT) { done, total ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUi > 250 || done == total) {
                        lastUi = now
                        val f = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                        _packs.update { it.copy(progress = it.progress + (region.id to f)) }
                    }
                }
                val installed = packStore.installed()
                _packs.update { it.copy(installed = installed, progress = it.progress - region.id) }
                if (activeRegion.value == null || store.value.activeRegion == null) store.update { it.copy(activeRegion = region.id) }
                _message.value = "${region.name} is ready offline"
            } catch (e: Exception) {
                _packs.update {
                    it.copy(progress = it.progress - region.id, installed = packStore.installed(), error = "${region.name}: ${e.message ?: e.javaClass.simpleName}")
                }
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            engine.offlineRouter.release(id)
            packStore.delete(id)
            places.forget(id)
            transitPacks.delete(id)
            transit.forget(id)
            if (features?.first == id) features = null
            val installed = packStore.installed()
            _packs.update { it.copy(installed = installed) }
            if (store.value.activeRegion == id) store.update { it.copy(activeRegion = installed.firstOrNull()?.pack?.id) }
        }
    }

    fun activate(id: String) {
        store.update { it.copy(activeRegion = id) }
        _screen.value = Screen.MAP
    }

    // ---- Search --------------------------------------------------------------

    private suspend fun index(): PlaceIndex? {
        val region = activeRegion.value ?: return null
        return places.index(region.pack.id) { region.file(PackKind.SEARCH) }
    }

    private suspend fun roadFeatures(): RoadFeatures {
        val region = activeRegion.value ?: return RoadFeatures.EMPTY
        features?.let { if (it.first == region.pack.id) return it.second }
        val file = region.file(PackKind.FEATURES) ?: return RoadFeatures.EMPTY
        val f = withContext(Dispatchers.Default) { runCatching { RoadFeatures.parse(file.readText()) }.getOrDefault(RoadFeatures.EMPTY) }
        features = region.pack.id to f
        return f
    }

    /** Warm the index when the search box gets focus, so the first keystroke is instant. */
    fun preloadSearch() {
        viewModelScope.launch { runCatching { index() } }
    }

    fun setQuery(q: String) {
        _query.value = q
        searchJob?.cancel()
        if (PlaceIndex.normalize(q).length < PlaceIndex.MIN_QUERY) {
            _results.value = emptyList()
            return
        }
        searchJob = viewModelScope.launch {
            val idx = index()
            if (idx == null) {
                _results.value = emptyList()
                return@launch
            }
            // Cancelled by the next keystroke; only the latest query's hits are published.
            _results.value = places.search(idx, q, origin())
        }
    }

    /** Where routes start: the GPS fix, else (simulation / no fix yet) the map centre. */
    private fun origin(): LngLat? = _location.value?.let { LngLat(it.longitude, it.latitude) } ?: _mapCenter.value

    // ---- Routing -------------------------------------------------------------

    fun choose(place: Place) {
        _query.value = ""
        _results.value = emptyList()
        _routing.value = RoutingUi(destination = place)
    }

    // ---- Places (places/) ------------------------------------------------------

    /** The place card for [place] (a search result, a long-press, a link); [fly] moves the map there. */
    fun showPlace(place: Place, fly: Boolean = false, zoom: Double? = null) {
        if (_nav.value.active) return
        _query.value = ""
        _results.value = emptyList()
        clearDestination()
        savedPlaces.show(place, fly, zoom)
    }

    /** One tap to route: from a place card, Home, Work, a starred or a recent place. Remembered in recents. */
    fun routeTo(place: Place) {
        savedPlaces.close()
        savedPlaces.closePage()
        savedPlaces.remember(place)
        choose(place)
        requestRoutes()
    }

    /**
     * A map link (`geo:`, `google.navigation:`, a map web link) or text shared
     * from another app, read offline: never fetched or expanded (places/MapLinks).
     */
    fun openLink(uri: String?, text: String?, subject: String?) {
        val ref = origin()
        val target = if (uri != null) MapLinks.parse(uri, ref) else SharedText.resolve(text, subject, ref)
        if (_nav.value.active) {
            _message.value = "End navigation first to open a place from another app."
            return
        }
        _screen.value = Screen.MAP
        savedPlaces.closePage()
        if (transit.ui.value.open) transit.close()
        when (target) {
            null -> _message.value = "Orbit found no place in what was shared."
            is LinkTarget.Unresolved -> _message.value = target.reason
            is LinkTarget.Point -> {
                val p = target.position
                maybeSwitchRegion(p)
                showPlace(Place(target.label ?: "Shared place", null, p), fly = true, zoom = target.zoom)
                if (_packs.value.installed.none { inBbox(it.pack.bbox, p) }) {
                    _message.value = "This place is outside your downloaded regions. Download its region for the map, search and directions there."
                }
            }
            is LinkTarget.Search -> {
                target.near?.let(::maybeSwitchRegion)
                savedPlaces.close()
                clearDestination()
                if (_packs.value.installed.none { it.file(PackKind.SEARCH) != null }) {
                    _message.value = "Download a region to search for “${target.query}” offline."
                    return
                }
                _query.value = target.query
                target.note?.let { _message.value = it }
                // On a cold start from a link the active region is not known for a moment yet.
                viewModelScope.launch {
                    withTimeoutOrNull(2_000) { activeRegion.first { it != null } }
                    if (_query.value == target.query) setQuery(target.query)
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

    fun clearDestination() {
        routeJob?.cancel()
        _routing.value = RoutingUi()
    }

    fun requestRoutes() {
        val dest = _routing.value.destination ?: return
        val from = origin()
        if (from == null) {
            _routing.update { it.copy(error = "No position yet. Wait for GPS or move the map to your start point.") }
            return
        }
        routeJob?.cancel()
        engine.prepareVoice()
        _routing.update { it.copy(loading = true, error = null, routes = emptyList()) }
        routeJob = viewModelScope.launch {
            try {
                val course = _location.value?.takeIf { it.hasBearing() && it.hasSpeed() && it.speed > 2 }?.bearing?.toDouble()
                val routes = engine.routes(from, course, dest.position).take(3).mapIndexed { i, r -> RouteInfo(r, i) }
                if (routes.isEmpty()) error("No route found")
                val plain = routes.map { RouteStats(it.duration, it.length) }
                _routing.update { it.copy(loading = false, routes = routes, stats = plain, tags = RouteOptions.tags(plain), selected = 0) }
                countAlongRoutes(routes)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: OfflineRoutingException) {
                _routing.update { it.copy(loading = false, error = e.message) }
            } catch (e: Exception) {
                val hint = if (engine.mode == RoutingMode.ONLINE) " Check the routing server in Settings." else ""
                _routing.update { it.copy(loading = false, error = "Routing failed: ${e.message ?: e.javaClass.simpleName}.$hint") }
            }
        }
    }

    /** Tolls and speed cameras on each option, from the pack's road features (offline, after the routes show). */
    private suspend fun countAlongRoutes(routes: List<RouteInfo>) {
        val feats = roadFeatures()
        if (feats.all.isEmpty()) return
        val stats = withContext(Dispatchers.Default) {
            routes.map { r ->
                val on = feats.matchRoute(r.line).ahead
                RouteStats(r.duration, r.length, tolls = on.count { it.feature.kind == "toll" }, cameras = on.count { it.feature.kind == "camera" })
            }
        }
        _routing.update { if (it.routes === routes) it.copy(stats = stats, tags = RouteOptions.tags(stats)) else it }
    }

    fun selectRoute(i: Int) {
        _routing.update { if (i in it.routes.indices) it.copy(selected = i) else it }
    }

    fun startNavigation(simulate: Boolean) {
        val r = _routing.value
        val info = r.routes.getOrNull(r.selected) ?: return
        val sim = simulate || store.value.simulate
        _nav.value = NavUi(active = true, route = info, simulating = sim, muted = !store.value.voice)
        engine.muted = !store.value.voice
        _country.value = readCountry(origin())
        lastFixAt = 0L
        navStartedAt = SystemClock.elapsedRealtime()
        lastTravelled = null
        announcedCamera = null
        simWarp = 1
        _parking.value = emptyList()
        updateBrowseLocation()
        guidance = null
        engine.voiceGuidance = null
        viewModelScope.launch {
            val matched = roadFeatures().matchRoute(info.line)
            _routeFeatures.value = matched.ahead
            _parking.value = matched.parking
            guidance = buildGuidance(info, matched.ahead).also { engine.voiceGuidance = it }
        }
        engine.start(info.route, sim, r.destination?.name)
    }

    /**
     * End the trip. The destination stays so the user can ask for directions
     * again from where they are now; the old routes started somewhere else.
     */
    fun stopNavigation() {
        engine.stop()
        _confirmEnd.value = false
        _nav.value = NavUi()
        _routeFeatures.value = emptyList()
        guidance = null
        engine.voiceGuidance = null
        _routing.update { RoutingUi(destination = it.destination) }
        updateBrowseLocation()
    }

    /** Lanes, phrasing, inferred speed limits and junction views for [info] (see guidance/RouteGuidance). */
    private suspend fun buildGuidance(info: RouteInfo, ahead: List<RouteFeature>): RouteGuidance? {
        val region = activeRegion.value
        val density = region?.let { r -> runCatching { places.index(r.pack.id) { r.file(PackKind.SEARCH) } }.getOrNull()?.density }
        val units = RouteGuidance.unitsFor(this.units.value.system == org.orbitmaps.app.format.UnitSystem.IMPERIAL, java.util.Locale.getDefault().country)
        val regions = _packs.value.installed.map { it.pack }
        return withContext(Dispatchers.Default) {
            runCatching {
                RouteGuidance.build(info.route, units, density = density ?: org.orbitmaps.app.search.PlaceDensity.EMPTY, features = ahead.map { it.feature }, regions = regions)
            }.getOrNull()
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

    fun finishArrival() {
        _parking.value = emptyList()
        stopNavigation()
        _routing.value = RoutingUi()
    }

    fun setMuted(muted: Boolean) {
        engine.muted = muted
        _nav.update { it.copy(muted = muted) }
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
                val routeInfo = currentRouteInfo(ui.route) ?: return
                val hud = HudState.from(trip, routeInfo, _routing.value.destination?.name, guidance?.takeIf { it.route === routeInfo.route })
                val now = SystemClock.elapsedRealtime()
                val dt = if (lastFixAt == 0L) 1000L else (now - lastFixAt).coerceIn(100L, 3000L)
                lastFixAt = now
                val raw = trip.userLocation
                val prev = lastTravelled
                lastTravelled = hud.travelled
                val speed = raw.speed?.value
                    ?: if (prev != null) ((hud.travelled - prev).coerceAtLeast(0.0) / (dt / 1000.0)) else 0.0
                // Driven distance: forward progress only (a reroute restarts "travelled" near 0).
                val step = if (prev != null && routeInfo === ui.route) (hud.travelled - prev).coerceIn(0.0, 500.0) else 0.0
                val tripTime = if (ui.simulating) ui.tripTimeS + dt / 1000.0 * simWarp else (now - navStartedAt) / 1000.0
                val loc = Location("orbit").apply {
                    latitude = raw.coordinates.lat
                    longitude = raw.coordinates.lng
                    raw.courseOverGround?.let { bearing = it.degrees.toFloat() }
                }
                _location.value = loc
                val cam = RoadFeatures.next(_routeFeatures.value, hud.travelled, setOf("camera"), 800.0)
                if (cam != null && cam != announcedCamera) {
                    announcedCamera = cam
                    val limit = cam.feature.cameraLimit
                    engine.say(if (limit != null) "Speed camera ahead, limit $limit" else "Speed camera ahead")
                }
                _nav.value = ui.copy(
                    hud = hud,
                    route = routeInfo,
                    arrived = false,
                    recalculating = state.isCalculatingNewRoute,
                    speed = speed.coerceAtLeast(0.0),
                    course = raw.courseOverGround?.degrees?.toDouble(),
                    fixIntervalMs = dt.toInt(),
                    nextCamera = cam,
                    accuracyM = raw.horizontalAccuracy.takeIf { it.isFinite() && it > 0 },
                    drivenM = ui.drivenM + step,
                    tripTimeS = tripTime,
                )
            }
            is TripState.Complete -> {
                engine.stop()
                _confirmEnd.value = false
                _nav.value = ui.copy(arrived = true)
            }
            is TripState.Idle -> {
                // Stopped from outside the app UI (the notification's End button).
                // Ignore the Idle that Ferrostar emits while a session is starting.
                if (!ui.arrived && SystemClock.elapsedRealtime() - navStartedAt > 2_000) {
                    _confirmEnd.value = false
                    _nav.value = NavUi()
                    _routeFeatures.value = emptyList()
                    _routing.update { RoutingUi(destination = it.destination) }
                    updateBrowseLocation()
                }
            }
        }
    }

    /** After an automatic reroute Ferrostar navigates a new route: rebuild the route model for it. */
    private fun currentRouteInfo(known: RouteInfo?): RouteInfo? {
        val r = engine.route.value ?: return known
        if (known != null && known.route === r) return known
        val rebuilt = RouteInfo(r, known?.index ?: 0)
        viewModelScope.launch {
            val ahead = roadFeatures().matchRoute(rebuilt.line).ahead
            _routeFeatures.value = ahead
            guidance = buildGuidance(rebuilt, ahead).also { engine.voiceGuidance = it }
        }
        return rebuilt
    }

    private fun msUntilNextSunEvent(): Long {
        val p = origin() ?: return 3_600_000L
        val now = System.currentTimeMillis()
        val times = Sun.times(now, p.lat, p.lon) ?: return 3_600_000L
        val next = listOf(times.sunriseMs, times.sunsetMs, times.sunriseMs + 86_400_000L).filter { it > now }.minOrNull() ?: return 3_600_000L
        return next - now + 5_000L
    }

    fun distanceTo(p: LngLat): Double? = origin()?.let { haversine(it, p) }

    private fun readCountry(at: LngLat? = null): String? {
        val pack = at?.let { p -> CountryLocator.declaredAt(_packs.value.installed.map { it.pack }, p) }
        val tm = runCatching { getApplication<Application>().getSystemService(TelephonyManager::class.java) }.getOrNull()
        val network = runCatching { tm?.networkCountryIso }.getOrNull()
        val sim = runCatching { tm?.simCountryIso }.getOrNull()
        return RoadSigns.signCountry(pack, network, sim, java.util.Locale.getDefault().country)
    }

    override fun onCleared() {
        engine.shutdown()
        super.onCleared()
    }
}
