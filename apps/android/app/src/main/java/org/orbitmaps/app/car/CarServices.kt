package org.orbitmaps.app.car

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.orbitmaps.app.OrbitApp
import org.orbitmaps.app.drive.DriveNotices
import org.orbitmaps.app.drive.FreeDriveService
import org.orbitmaps.app.drive.NotificationCards
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.guidance.RouteGuidance
import org.orbitmaps.app.map.BasemapChoice
import org.orbitmaps.app.map.MapTheme
import org.orbitmaps.app.nav.NavigationEngine
import org.orbitmaps.app.nav.RoutePrep
import org.orbitmaps.app.nav.RouteInfo
import org.orbitmaps.app.nav.RoutingConfig
import org.orbitmaps.app.nav.TravelMode
import org.orbitmaps.app.packs.AssetFiles
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionDownloads
import org.orbitmaps.app.packs.WorldBase
import org.orbitmaps.app.places.PlacesBook
import org.orbitmaps.app.routing.RoutingMode
import org.orbitmaps.app.routing.RoutingPrefs
import org.orbitmaps.app.routing.TravelChoice
import org.orbitmaps.app.routing.TravelRouting
import org.orbitmaps.app.search.PlaceHit
import org.orbitmaps.app.search.PlaceIndex
import org.orbitmaps.app.search.PlaceSearch
import org.orbitmaps.app.search.WorldIndex
import org.orbitmaps.app.search.WorldSearch
import org.orbitmaps.app.settings.OnlineAccess
import org.orbitmaps.app.settings.TravelPrefs
import org.orbitmaps.app.theme.ThemeResolver
import java.io.File
import java.util.Locale
import java.util.TimeZone

/** Routes the car asked for: the route models and the option cards' tags. */
class CarRoutes(val routes: List<RouteInfo>, val tags: List<List<String>>)

/**
 * What the car screens need from the app, without the phone's view model (the car can be connected when
 * the phone app is not open): the same offline search, the same routing engine, the same saved places and
 * the same map style as the phone, all read from the files on the phone. No network call is made here
 * that the phone would not make: search is the offline index only, routing the on-device engine (or the
 * online server when the user picked it in Settings, never in Private mode).
 */
class CarServices(private val app: OrbitApp, private val scope: CoroutineScope) {
    private val engine: NavigationEngine get() = app.navigation
    private val settings get() = app.settings

    /** Home, Work, starred places and recent destinations; the file is read once for this connection. */
    val saved = PlacesBook(scope, File(app.filesDir, "places"), privateMode = { settings.value.privateMode })

    private val places = PlaceSearch(scope)
    private val bundled = AssetFiles(app.assets)
    private val worldBase = lazy(LazyThreadSafetyMode.SYNCHRONIZED) { WorldBase.detect(bundled) }
    private val worldSearch = WorldSearch(loader = { WorldIndex.load(bundled, worldBase.value) })
    private val downloads = RegionDownloads.get(app)

    @Volatile
    private var regions: List<InstalledRegion> = emptyList()

    suspend fun loadRegions(): List<InstalledRegion> {
        val installed = withContext(Dispatchers.IO) { downloads.regionsOnDisk().first }
        regions = installed
        // The phone's view model gives the engine its list while it is open; until it does, this one.
        if (engine.offlineRegions().isEmpty()) engine.offlineRegions = { regions }
        return installed
    }

    private fun activeRegion(installed: List<InstalledRegion>): InstalledRegion? =
        installed.firstOrNull { it.pack.id == settings.value.activeRegion && it.file(PackKind.MAP) != null }
            ?: installed.firstOrNull { it.file(PackKind.MAP) != null }

    // ---- Map style -------------------------------------------------------------------

    /** The phone's own style choice for the car: the downloaded regions, the bundled world map, the online map when allowed. */
    suspend fun style(systemDark: Boolean, near: LngLat?): CarStyle {
        val installed = loadRegions()
        val s = settings.value
        val world = withContext(Dispatchers.IO) { worldBase.value.mapUrl }
        val active = activeRegion(installed)
        val center = near ?: active?.pack?.center?.let { LngLat(it[0], it[1]) }
        val tiles = allowedTiles()
        val basemap = BasemapChoice.choose(center, CarCamera.BROWSE_ZOOM, installed, active, tiles, world)
        val dark = CarStyleRules.isDark(s.theme, systemDark, System.currentTimeMillis(), center ?: zoneGuess())
        return CarStyle(if (dark) MapTheme.NIGHT else MapTheme.DAY, basemap, OnlineAccess.userGlyphs(s))
    }

    /** The online tiles the car map may use now ([CarStyleRules.tiles]). */
    fun allowedTiles(): String? = CarStyleRules.tiles(settings.value, downloads.prefs.onboardingSeen.value)

    /** What the car map's style is made from; a change restyles it ([CarEnv]). */
    val styleInputs: Flow<CarStyleRules.Inputs> =
        combine(settings.settings, downloads.prefs.onboardingSeen) { s, seen -> CarStyleRules.inputs(s, seen) }.distinctUntilChanged()

    /** How long until the car map's style is chosen again on its own (the next sunrise or sunset with Auto). */
    fun nextRestyleMs(near: LngLat?): Long {
        val center = near ?: activeRegion(regions)?.pack?.center?.let { LngLat(it[0], it[1]) } ?: zoneGuess()
        return CarStyleRules.nextRestyleMs(settings.value.theme, System.currentTimeMillis(), center)
    }

    private fun zoneGuess(): LngLat = ThemeResolver.zoneGuess(TimeZone.getDefault().rawOffset)

    // ---- Search ----------------------------------------------------------------------

    /** Offline hits: the active region's index, then the bundled world index's places it does not answer. Nothing is sent. */
    suspend fun search(query: String, near: LngLat?): List<PlaceHit> {
        if (PlaceIndex.normalize(query).length < PlaceIndex.MIN_QUERY) return emptyList()
        val installed = regions.ifEmpty { loadRegions() }
        val region = activeRegion(installed)
        val local = region?.let { r -> places.index(r.pack.id) { r.searchFile() } }?.let { places.search(it, query, near) }.orEmpty()
        val world = try {
            worldSearch.search(query, near)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        if (world.isEmpty()) return local
        val searched = listOfNotNull(region?.takeIf { it.searchFile() != null })
        return WorldSearch.merge(local, world, WorldSearch.coveredBy(searched))
    }

    // ---- Routing and trips -----------------------------------------------------------

    /** Driving, with the route options the user last picked for driving on the phone. */
    private fun choice(): TravelChoice {
        val picked = TravelPrefs(app).choice.value
        return if (picked.mode.motorised) picked else TravelChoice(TravelMode.DRIVE, picked.options)
    }

    private fun routingConfig(choice: TravelChoice): RoutingConfig {
        val s = settings.value
        val mode = if (s.privateMode) RoutingMode.ON_DEVICE else RoutingPrefs(app).mode.value
        return RoutingConfig(s.valhallaUrl, Units.systemFor(s.units, Locale.getDefault().country), mode, choice.costing)
    }

    /** Up to three routes from [from] to [to], ready to show (models built off the main thread). */
    suspend fun routes(from: LngLat, courseDeg: Double?, to: LngLat): CarRoutes {
        loadRegions()
        val choice = choice()
        TravelRouting.current = choice
        engine.prepareVoice()
        engine.configure(routingConfig(choice))
        val found = engine.routes(from, courseDeg, to)
        if (found.isEmpty()) error("No route found")
        val ready = withContext(Dispatchers.Default) { RoutePrep.prepare(found, choice.mode) }
        return CarRoutes(ready.routes, ready.tags)
    }

    /** Begin guidance on [info]: the same engine, voice and foreground notification as the phone. */
    fun startTrip(info: RouteInfo, destination: String?) {
        val s = settings.value
        // A free drive (the car's or the phone's) ends first: its notification and service would hide
        // the trip's, and the trip's end would stop the service under it.
        DriveNotices.requestStop()
        TravelRouting.current = choice()
        engine.start(info.route, s.simulate, destination, info.mode.navigationFixIntervalMs, info.mode)
        // The car's from here on (the engine's start clears whoever had the last trip).
        if (engine.route.value === info.route) {
            CarTrips.begin(info.mode)
            // No phone screen follows a car's trip: the app writes its diary entry and parking spot when it ends.
            app.trips.beginDetached(info.mode, s.simulate, destination.orEmpty(), org.orbitmaps.app.trip.TripKeeper.engineSteps(engine.state, engine.route, info.mode))
        }
        scope.launch {
            // The same phrasing the phone speaks; until it is built Valhalla's own text is spoken.
            val units = RouteGuidance.unitsFor(Units.systemFor(s.units, Locale.getDefault().country) == org.orbitmaps.app.format.UnitSystem.IMPERIAL, Locale.getDefault().country)
            val built = withContext(Dispatchers.Default) {
                runCatching {
                    RouteGuidance.build(
                        info.route, units, regions = regions.map { it.pack }, thenWindowM = info.mode.thenWindowM,
                        // Same language as the phone (ui/AppLocale sets Locale.getDefault); English fallback.
                        phrasebook = org.orbitmaps.guidance.phrasing.Phrasebooks.of(Locale.getDefault().language),
                    )
                }.getOrNull()
            }
            if (built != null && engine.route.value === info.route) engine.voiceGuidance = built
        }
    }

    fun stopTrip() {
        CarTrips.end()
        engine.voiceGuidance = null
        engine.stop()
    }

    /** Voice, Alerts only or Mute: the same mode as the phone's speaker button and the notification's. */
    var soundMode: org.orbitmaps.app.nav.SoundMode
        get() = engine.soundMode
        set(value) {
            engine.soundMode = value
        }

    // ---- Free drive ------------------------------------------------------------------

    /** Free drive from the car: the guidance foreground service and its notification, no route. */
    fun startFreeDrive() {
        CarTrips.beginFreeDrive()
        engine.prepareVoice()
        DriveNotices.set(NotificationCards.freeDrive("", null))
        DriveNotices.onStop { stopFreeDrive() }
        FreeDriveService.start(app)
    }

    fun stopFreeDrive() {
        CarTrips.endFreeDrive()
        DriveNotices.set(null)
        DriveNotices.onStop(null)
        FreeDriveService.stop(app)
    }
}
