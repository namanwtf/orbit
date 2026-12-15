package org.orbitmaps.app.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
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
import kotlinx.coroutines.flow.emptyFlow

/**
 * Location straight from the GNSS chip through the platform LocationManager:
 * no Google Play Services, no network location provider (which on many phones
 * sends Wi-Fi scans to a third party). The one exception is the user's own tap
 * on "Use Wi-Fi & mobile network" while the map waits for GPS: one network
 * position, asked for once (location/NetworkLocation, location/NetworkFix).
 *
 * Updates run only while someone collects [locationUpdates]; the interval is the
 * caller's: 1 s while navigating (Ferrostar), 5–10 s while browsing the map,
 * and nothing at all when the app is in the background and neither navigating
 * nor recording a track, or on a screen that does not show the position
 * ([browseWanted]).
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

    override fun locationUpdates(intervalMillis: Long): Flow<Location> = locationUpdates(intervalMillis, everyFix = false)

    /**
     * GPS fixes every [intervalMillis]. Browsing skips those within a few metres of the last one
     * ([minDistanceM]) unless [everyFix]: while the shown position is old (location/PositionAge), the
     * first fix the GPS gets must come through even where the phone was, or the dot would stay grey.
     */
    fun locationUpdates(intervalMillis: Long, everyFix: Boolean): Flow<Location> {
        val lm = manager ?: return emptyFlow()
        if (!hasPermission()) return emptyFlow()
        val interval = intervalMillis.coerceAtLeast(MIN_INTERVAL_MS)
        val minDistance = minDistanceM(interval, everyFix)
        return callbackFlow {
            // All four methods are implemented: on API < 30 they are abstract on the platform interface.
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (location.hasAltitude()) lastAltitude = AltitudeSample(location.time, location.altitude)
                    trySend(location)
                }

                override fun onProviderEnabled(provider: String) {
                    if (provider == LocationManager.GPS_PROVIDER) enabledFlow.value = true
                }

                // Location switched off in quick settings: no fix will come until it is back on.
                override fun onProviderDisabled(provider: String) {
                    if (provider == LocationManager.GPS_PROVIDER) enabledFlow.value = false
                }

                @Deprecated("Platform callback, unused")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            }
            try {
                // A cached fix only when it is recent: an old one would start a trip (or the map) from where the phone was hours ago.
                lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?.takeIf { seedIsFresh(it.elapsedRealtimeNanos, SystemClock.elapsedRealtimeNanos()) }
                    ?.let { trySend(it) }
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, interval, minDistance, listener, Looper.getMainLooper())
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
            awaitClose { runCatching { lm.removeUpdates(listener) } }
        }
    }

    /**
     * The fixes other apps or the system obtain anyway, heard through the passive provider while
     * someone collects this (the browse stream's lifetime), at most one per [intervalMillis]. It only
     * listens: no scan, no radio woken, nothing sent. The GPS's own fixes are left out (the GPS stream
     * delivers them), so what arrives is another app's or the system's fix: a fused or network one
     * where the GPS sees no sky.
     */
    fun passiveUpdates(intervalMillis: Long): Flow<Location> {
        val lm = manager ?: return emptyFlow()
        if (!hasPermission()) return emptyFlow()
        val interval = intervalMillis.coerceAtLeast(BROWSE_INTERVAL_MS)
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
            try {
                lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, interval, 0f, listener, Looper.getMainLooper())
            } catch (e: SecurityException) {
                Log.w(TAG, "passive updates unavailable: ${e.message}")
                close()
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "No passive provider: ${e.message}")
                close()
            }
            awaitClose { runCatching { lm.removeUpdates(listener) } }
        }
    }

    companion object {
        private const val TAG = "OrbitGps"

        /**
         * The GPS request's distance filter: browsing tolerates a few metres of jitter (5 m), navigation
         * wants every fix (0), and so does browsing while the shown position is old ([everyFix]). The
         * filter only thins what is delivered to Orbit; the GPS works the same either way.
         */
        fun minDistanceM(intervalMs: Long, everyFix: Boolean): Float = if (intervalMs >= BROWSE_INTERVAL_MS && !everyFix) 5f else 0f

        /** Whether a fix the passive provider heard from [provider] is one [passiveUpdates] passes on: not the GPS's own. */
        fun passiveWanted(provider: String?): Boolean = provider != LocationManager.GPS_PROVIDER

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
         * interval and 5 m distance filter.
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
