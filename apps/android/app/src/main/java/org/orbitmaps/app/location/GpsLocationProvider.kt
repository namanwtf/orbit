package org.orbitmaps.app.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.stadiamaps.ferrostar.core.location.NavigationLocationProviding
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Location straight from the GNSS chip through the platform LocationManager:
 * no Google Play Services, no network location provider (which on many phones
 * sends Wi-Fi scans to a third party). The one exception is the user's own tap
 * on "Use Wi-Fi & mobile network" while the map waits for GPS: one network
 * position, asked for once (location/NetworkLocation, location/NetworkFix).
 *
 * Updates run only while someone collects [locationUpdates] or [browseUpdates];
 * the interval is the caller's: 1 s while navigating (Ferrostar), 5–10 s while
 * browsing the map, and nothing at all when the app is in the background and
 * neither navigating nor recording a track, or on a screen that does not show
 * the position ([browseWanted]). Browsing keeps one GPS request for as long as
 * it wants the position: never dropped and asked for again because the shown
 * position turned old or current (location/BrowseRequest).
 *
 * While browsing, [passiveUpdates] also listens to the passive provider: it
 * hears the fixes other apps or the system obtained anyway (a maps app's fix
 * indoors, where the GPS sees no sky). Listening starts no scan, wakes no
 * radio, costs no battery and sends nothing anywhere; Orbit itself still asks
 * the GPS alone for positions.
 */
class GpsLocationProvider(private val context: Context) : NavigationLocationProviding {
    private val manager: LocationManager? = context.getSystemService(LocationManager::class.java)

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Precise, approximate only, or no location allowed (location/LocationAccess). */
    fun access(): LocationAccess = LocationAccess.of(
        fine = hasPermission(),
        coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED,
    )

    fun isGpsEnabled(): Boolean = manager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true

    private val enabledFlow = MutableStateFlow(true)

    /**
     * Whether the phone's location (GPS) is on, as last seen: read again by [refreshEnabled]
     * (a trip starting), and kept current while a stream runs (the platform reports the
     * provider being switched off and on to every listener).
     */
    val enabled: StateFlow<Boolean> = enabledFlow.asStateFlow()

    /** Reads the location switch now; returns it. */
    fun refreshEnabled(): Boolean = isGpsEnabled().also { enabledFlow.value = it }

    override suspend fun lastLocation(): Location? {
        if (!hasPermission()) return null
        return try {
            manager?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
        } catch (_: SecurityException) {
            null
        }
    }

    /**
     * The freshest cached fix across every provider (GPS, passive, network),
     * or null, for an instant first position before a live fix has arrived.
     *
     * This only READS last-known positions that other components already
     * obtained — it starts no scan and sends nothing off the device, so it
     * stays within the GPS-only, never-shared stance of [locationUpdates]
     * (which still requests GPS alone). The passive provider in particular is
     * a recent fix from whichever app last used location, at no extra cost.
     * Stale fixes (older than [maxAgeMs]) are ignored; the live stream refines
     * whatever this returns.
     */
    fun lastKnown(maxAgeMs: Long = LAST_KNOWN_MAX_AGE_MS): Location? {
        val lm = manager ?: return null
        if (!hasPermission()) return null
        val now = System.currentTimeMillis()
        return try {
            LAST_KNOWN_PROVIDERS
                .mapNotNull { provider -> runCatching { lm.getLastKnownLocation(provider) }.getOrNull() }
                .filter { now - it.time in 0..maxAgeMs }
                .maxByOrNull { it.time }
        } catch (_: SecurityException) {
            null
        }
    }

    @Volatile
    private var lastAltitude: AltitudeSample? = null

    /**
     * The altitude (m) of the live GPS fix taken at about [timeMs], or null: the shown position
     * built from that fix gets it, so a recorded track has elevation (tracks/). In memory only.
     */
    fun altitudeAt(timeMs: Long): Double? = AltitudeSample.near(lastAltitude, timeMs)

    /**
     * GPS fixes every [intervalMillis] (navigation, the car screen), through [minDistanceM]'s distance filter.
     * This stream prefers the device's sensor-fused provider where it offers one ([navProvider]): it blends the
     * GNSS chip with the phone's motion sensors, so navigation rides through brief GPS dropouts on weaker phones
     * instead of losing the signal. Where there is no fused provider it uses raw GPS, exactly as the browse stream.
     */
    override fun locationUpdates(intervalMillis: Long): Flow<Location> = gpsUpdates(flowOf(intervalMillis), preferFused = true) { minDistanceM(it) }

    /**
     * The browse map's GPS fixes, at the interval [intervals] holds (5 s, 10 s in battery saver), for as
     * long as this is collected: ONE request for the whole time browsing wants the position
     * (location/BrowseRequest). A new interval changes the running request in place (the same listener
     * registered again, which the platform replaces in one step), so the GPS never has a moment without
     * Orbit's request and never starts a new search for it. No distance filter: every fix comes, and the
     * browse stream skips the ones a few metres from the last itself (location/SameSpot), so the request
     * need not change when the shown position turns old and the first fix at the same spot must come
     * through. The platform wakes the phone for each GPS fix whether or not it hands it to Orbit; handing
     * it over is one callback every 5 s.
     */
    fun browseUpdates(intervals: Flow<Long>): Flow<Location> = gpsUpdates(intervals, preferFused = false) { 0f }

    /**
     * Fixes from the GPS provider at the intervals [intervals] holds, each through [minDistance]'s filter
     * (m, for that interval), while collected. A new interval re-registers the same listener: the platform
     * replaces the request in place, with no moment in between without it. Every registration and removal
     * is counted ([GpsRequests]), and so is each fix that reaches Orbit.
     */
    private fun gpsUpdates(intervals: Flow<Long>, preferFused: Boolean = false, minDistance: (Long) -> Float): Flow<Location> {
        val lm = manager ?: return emptyFlow()
        if (!hasPermission()) return emptyFlow()
        // Chosen once for the life of the stream. The navigation stream prefers the device's fused provider
        // where it exists ([navProvider]); the browse stream always stays on raw GPS, unchanged. Everything
        // below (seed, request, provider-on/off checks) follows this one choice.
        val chosenProvider = if (preferFused) {
            val providers = runCatching { lm.allProviders.toSet() }.getOrDefault(emptySet())
            navProvider(Build.VERSION.SDK_INT, providers)
        } else {
            LocationManager.GPS_PROVIDER
        }
        return callbackFlow {
            // All four methods are implemented: on API < 30 they are abstract on the platform interface.
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    GpsRequests.fix(SystemClock.elapsedRealtime())
                    if (location.hasAltitude()) lastAltitude = AltitudeSample(location.time, location.altitude)
                    trySend(location)
                }

                override fun onProviderEnabled(provider: String) {
                    if (provider == chosenProvider) enabledFlow.value = true
                }

                // Location switched off in quick settings: no fix will come until it is back on.
                override fun onProviderDisabled(provider: String) {
                    if (provider == chosenProvider) enabledFlow.value = false
                }

                @Deprecated("Platform callback, unused")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            }
            var registered = false
            try {
                // A cached fix only when it is recent: an old one would start a trip (or the map) from where the phone was hours ago.
                // Seed from the chosen provider's cache; if the fused one has nothing yet, fall back to the GPS cache.
                val seed = lm.getLastKnownLocation(chosenProvider)
                    ?: if (chosenProvider != LocationManager.GPS_PROVIDER) lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) else null
                seed?.takeIf { seedIsFresh(it.elapsedRealtimeNanos, SystemClock.elapsedRealtimeNanos()) }
                    ?.let { trySend(it) }
            } catch (e: SecurityException) {
                Log.w(TAG, "GPS cache unavailable: ${e.message}")
            }
            val requests = launch {
                intervals.map { it.coerceAtLeast(MIN_INTERVAL_MS) }.distinctUntilChanged().collect { interval ->
                    try {
                        lm.requestLocationUpdates(chosenProvider, interval, minDistance(interval), listener, Looper.getMainLooper())
                        GpsRequests.requested(listener, SystemClock.elapsedRealtime())
                        registered = true
                    } catch (e: SecurityException) {
                        // Permission revoked while starting, or no GPS provider on this device (below): the stream just
                        // ends without positions. Closing it with the exception would throw in every collector, and a
                        // collector without a catch would take the app down.
                        Log.w(TAG, "GPS updates unavailable: ${e.message}")
                        close()
                    } catch (e: IllegalArgumentException) {
                        Log.w(TAG, "No GPS provider: ${e.message}")
                        close()
                    }
                }
            }
            awaitClose {
                requests.cancel()
                runCatching { lm.removeUpdates(listener) }
                if (registered) GpsRequests.removed(listener)
            }
        }
    }

    /**
     * The fixes other apps or the system obtain anyway, heard through the passive provider while
     * someone collects this (the browse stream's lifetime), at most one per interval [intervals] holds
     * (a new one changes the listener's request in place). It only listens: no scan, no radio woken,
     * nothing sent. The GPS's own fixes are left out (the GPS stream delivers them), so what arrives is
     * another app's or the system's fix: a fused or network one where the GPS sees no sky.
     */
    fun passiveUpdates(intervals: Flow<Long>): Flow<Location> {
        val lm = manager ?: return emptyFlow()
        if (!hasPermission()) return emptyFlow()
        return callbackFlow {
            // All four methods are implemented: on API < 30 they are abstract on the platform interface.
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (passiveWanted(location.provider)) trySend(location)
                }

                override fun onProviderEnabled(provider: String) {}

                override fun onProviderDisabled(provider: String) {}

                @Deprecated("Platform callback, unused")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            }
            val requests = launch {
                intervals.map { it.coerceAtLeast(BROWSE_INTERVAL_MS) }.distinctUntilChanged().collect { interval ->
                    try {
                        lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, interval, 0f, listener, Looper.getMainLooper())
                    } catch (e: SecurityException) {
                        Log.w(TAG, "passive updates unavailable: ${e.message}")
                        close()
                    } catch (e: IllegalArgumentException) {
                        Log.w(TAG, "No passive provider: ${e.message}")
                        close()
                    }
                }
            }
            awaitClose {
                requests.cancel()
                runCatching { lm.removeUpdates(listener) }
            }
        }
    }

    companion object {
        private const val TAG = "OrbitGps"

        /**
         * The distance filter of a GPS request at [intervalMs] through [locationUpdates]: the car screen
         * (5 s) tolerates a few metres of jitter (5 m), navigation wants every fix (0). The browse map has
         * none on its request and filters in the app ([browseUpdates], location/SameSpot). The filter only
         * thins what is delivered to Orbit; the GPS works the same either way.
         */
        fun minDistanceM(intervalMs: Long): Float = if (intervalMs >= BROWSE_INTERVAL_MS) 5f else 0f

        /** Whether a fix the passive provider heard from [provider] is one [passiveUpdates] passes on: not the GPS's own. */
        fun passiveWanted(provider: String?): Boolean = provider != LocationManager.GPS_PROVIDER

        /**
         * The provider the navigation stream requests, given the phone's API level [sdkInt] and the set of
         * [providers] it offers. On API 31+ where the device offers the fused provider, that one: it blends the
         * GNSS chip with the phone's own motion sensors on the device itself, so it carries navigation through
         * brief GPS dropouts on weaker phones instead of leaving the dash blank. Everywhere else (API < 31, or no
         * fused provider) the raw GPS provider, exactly as before. The fused provider is a platform provider that
         * uses the same fine-location permission already held — no Play Services, nothing sent off the phone.
         *
         * [LocationManager.FUSED_PROVIDER] is a compile-time string constant from API 31; the module's compileSdk
         * is well past that, so naming it compiles cleanly, and this function only ever returns it when [sdkInt]
         * shows the running phone is API 31+.
         */
        fun navProvider(sdkInt: Int, providers: Set<String>): String =
            if (sdkInt >= Build.VERSION_CODES.S && LocationManager.FUSED_PROVIDER in providers) {
                LocationManager.FUSED_PROVIDER
            } else {
                LocationManager.GPS_PROVIDER
            }

        /** How old the GPS provider's cached fix may be and still open a live stream (30 s). */
        const val STREAM_SEED_MAX_AGE_MS = 30_000L

        /**
         * Whether a cached fix taken at [fixElapsedNanos] (its elapsed-realtime stamp; 0 when unknown) is
         * recent enough at [nowElapsedNanos] to be the first position of a live stream.
         */
        fun seedIsFresh(fixElapsedNanos: Long, nowElapsedNanos: Long, maxAgeMs: Long = STREAM_SEED_MAX_AGE_MS): Boolean {
            if (fixElapsedNanos <= 0L) return false
            val ageNanos = nowElapsedNanos - fixElapsedNanos
            return ageNanos >= 0 && ageNanos <= maxAgeMs * 1_000_000L
        }

        const val MIN_INTERVAL_MS = 1_000L
        const val BROWSE_INTERVAL_MS = 5_000L
        const val BROWSE_SAVER_INTERVAL_MS = 10_000L

        /**
         * The browse map's GPS interval once the user has been standing still for a while (30 s):
         * widened from the 5–10 s above to save battery while the position is not changing, and
         * only while browsing, never navigating (location/BrowseStill). Snaps back the moment a
         * move resumes.
         */
        const val BROWSE_STILL_INTERVAL_MS = 30_000L

        /** How old a cached last-known fix may be and still seed the first position (6 h). */
        const val LAST_KNOWN_MAX_AGE_MS = 6 * 60 * 60 * 1_000L

        /**
         * Providers read for [lastKnown], in no particular order (the freshest
         * wins). Passive returns the last fix any app obtained; network may hold
         * a coarse one. Reading these caches sends nothing and triggers no scan.
         */
        private val LAST_KNOWN_PROVIDERS = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
        )

        /**
         * Browsing wants a GPS stream only while the app is visible, not
         * navigating (navigation runs its own 1 s stream), and location is
         * allowed. The first-run onboarding relies on this starting the instant
         * permission is granted while its overlay is up.
         *
         * Off the map ([onMap] false: Settings, Offline regions) nothing follows
         * the position: the stream runs there only while a track is being
         * [recording], or until there is a first position at all ([hasPosition]:
         * Offline regions orders its list by where you are, to about 1 km).
         *
         * In the background (screen off, another app on top) the stream runs only
         * while a track is [capturing]: then the recording's location foreground
         * service (tracks/RecordingService, started from the screen when recording
         * starts) keeps Orbit allowed to use the position, at the same 5–10 s
         * interval, fixes within 5 m of the last skipped (location/SameSpot).
         */
        fun browseWanted(
            foreground: Boolean,
            navigating: Boolean,
            hasPermission: Boolean,
            onMap: Boolean = true,
            recording: Boolean = false,
            hasPosition: Boolean = false,
            capturing: Boolean = false,
        ): Boolean {
            if (navigating || !hasPermission) return false
            if (!foreground) return capturing
            return onMap || recording || !hasPosition
        }
    }
}
