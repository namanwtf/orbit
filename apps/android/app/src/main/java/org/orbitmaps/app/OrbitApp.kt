package org.orbitmaps.app

import android.app.Application
import android.os.SystemClock
import android.text.format.DateFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.location.GpsLocationProvider
import org.orbitmaps.app.nav.NavigationEngine
import org.orbitmaps.app.packs.AndroidStorage
import org.orbitmaps.app.packs.MapUpdatePrefs
import org.orbitmaps.app.packs.MapUpdateScheduler
import org.orbitmaps.app.packs.PackStore
import org.orbitmaps.app.privacy.WentOnlineLog
import org.orbitmaps.app.settings.SettingsStore
import org.orbitmaps.app.settings.VehiclePrefs
import org.orbitmaps.app.trip.ParkedCarStore
import org.orbitmaps.app.trip.TripDiary
import org.orbitmaps.app.trip.TripKeeper
import java.io.File
import java.util.Locale

/**
 * Process-wide objects. No analytics, crash reporters or Play Services are
 * initialised here, or anywhere. Every request the app can make is listed in
 * docs/privacy-charter.md ("Network calls"); [http] carries no cookie jar.
 */
class OrbitApp : Application() {
    lateinit var settings: SettingsStore
        private set
    lateinit var http: OkHttpClient
        private set
    lateinit var packs: PackStore
        private set

    /** Where the packs are kept: the phone or an SD card (Settings, Maps storage). */
    lateinit var storage: AndroidStorage
        private set
    lateinit var gps: GpsLocationProvider
        private set
    val navigation: NavigationEngine by lazy { NavigationEngine(this, http, gps) }

    /** The app's own scope, on the main thread, for what outlives the phone's screen (the trip diary). */
    private val appScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    /** The vehicle for trip cost and the trip diary switches (Settings, Vehicle and trips): one for the phone and the car. */
    val vehiclePrefs: VehiclePrefs by lazy { VehiclePrefs(this) }

    /**
     * The trip diary and the parked car for every trip, whoever started it: the phone's screen,
     * the car, or a trip whose screen went away before it ended (trip/TripKeeper).
     */
    val trips: TripKeeper by lazy {
        TripKeeper(
            scope = appScope,
            diary = TripDiary(appScope, File(filesDir, "trips/trips.jsonl")),
            parked = ParkedCarStore(this),
            settings = settings.settings,
            diaryPrefs = { vehiclePrefs.diary.value },
            vehicle = { vehiclePrefs.vehicle.value },
            elapsedMs = SystemClock::elapsedRealtime,
        )
    }

    override fun onCreate() {
        super.onCreate()
        // Debug builds: disk, network and slow calls on the main thread are written to logcat
        // (tag StrictMode), so they show up while testing and in the emulator test's logs.
        if (BuildConfig.DEBUG) MainThreadPolicy.install()
        instance = this
        settings = SettingsStore(this)
        // Settings › Privacy › Went online: kept in files/, memory only in Private mode.
        WentOnlineLog.install(filesDir) { settings.value.privateMode }
        // One neutral User-Agent on every request, whoever builds it (AppHttp).
        http = AppHttp.client()
        storage = AndroidStorage(this)
        packs = PackStore({ storage.packsRoot() }, http)
        gps = GpsLocationProvider(this)
        // The weekly map-update check (off in Settings → Offline maps, never in Private mode; see packs/MapUpdates).
        MapUpdateScheduler.sync(this, MapUpdatePrefs(this).enabled.value)
        MapLibre.getInstance(this)
    }

    /** Units for the current settings and device region. */
    fun units(): Units {
        val country = Locale.getDefault().country
        return Units(Units.systemFor(settings.value.units, country), country, DateFormat.is24HourFormat(this))
    }

    companion object {
        lateinit var instance: OrbitApp
            private set
    }
}
