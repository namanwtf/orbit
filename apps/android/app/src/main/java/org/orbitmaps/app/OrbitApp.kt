package org.orbitmaps.app

import android.app.Application
import android.text.format.DateFormat
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.location.GpsLocationProvider
import org.orbitmaps.app.nav.NavigationEngine
import org.orbitmaps.app.packs.PackStore
import org.orbitmaps.app.settings.SettingsStore
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Process-wide objects. No analytics, crash reporters or Play Services are
 * initialised here, or anywhere: the only network clients are the pack
 * downloader and the routing request, both started by the user.
 */
class OrbitApp : Application() {
    lateinit var settings: SettingsStore
        private set
    lateinit var http: OkHttpClient
        private set
    lateinit var packs: PackStore
        private set
    lateinit var gps: GpsLocationProvider
        private set
    val navigation: NavigationEngine by lazy { NavigationEngine(this, http, gps) }

    override fun onCreate() {
        super.onCreate()
        // Debug builds: disk, network and slow calls on the main thread are written to logcat
        // (tag StrictMode), so they show up while testing and in the emulator test's logs.
        if (BuildConfig.DEBUG) MainThreadPolicy.install()
        instance = this
        settings = SettingsStore(this)
        http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
        packs = PackStore(File(filesDir, "packs"), http)
        gps = GpsLocationProvider(this)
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
