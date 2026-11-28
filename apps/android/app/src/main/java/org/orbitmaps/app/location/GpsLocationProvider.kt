package org.orbitmaps.app.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import com.stadiamaps.ferrostar.core.location.NavigationLocationProviding
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Location straight from the GNSS chip through the platform LocationManager:
 * no Google Play Services, no network location provider (which on many phones
 * sends Wi-Fi scans to a third party).
 *
 * Updates run only while someone collects [locationUpdates]; the interval is the
 * caller's: 1 s while navigating (Ferrostar), 5–10 s while browsing the map,
 * and nothing at all when the app is in the background and not navigating.
 */
class GpsLocationProvider(private val context: Context) : NavigationLocationProviding {
    private val manager: LocationManager? = context.getSystemService(LocationManager::class.java)

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun isGpsEnabled(): Boolean = manager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true

    override suspend fun lastLocation(): Location? {
        if (!hasPermission()) return null
        return try {
            manager?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
        } catch (_: SecurityException) {
            null
        }
    }

    override fun locationUpdates(intervalMillis: Long): Flow<Location> {
        val lm = manager ?: return emptyFlow()
        if (!hasPermission()) return emptyFlow()
        val interval = intervalMillis.coerceAtLeast(MIN_INTERVAL_MS)
        // Browsing tolerates a few metres of jitter; navigation wants every fix.
        val minDistance = if (interval >= BROWSE_INTERVAL_MS) 5f else 0f
        return callbackFlow {
            // All four methods are implemented: on API < 30 they are abstract on the platform interface.
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    trySend(location)
                }

                override fun onProviderEnabled(provider: String) {}

                override fun onProviderDisabled(provider: String) {}

                @Deprecated("Platform callback, unused")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            }
            try {
                lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { trySend(it) }
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, interval, minDistance, listener, Looper.getMainLooper())
            } catch (e: SecurityException) {
                close(e)
            } catch (e: IllegalArgumentException) {
                close(e) // no GPS provider on this device
            }
            awaitClose { lm.removeUpdates(listener) }
        }
    }

    companion object {
        const val MIN_INTERVAL_MS = 1_000L
        const val BROWSE_INTERVAL_MS = 5_000L
        const val BROWSE_SAVER_INTERVAL_MS = 10_000L
    }
}
