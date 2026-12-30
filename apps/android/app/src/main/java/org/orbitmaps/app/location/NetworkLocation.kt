package org.orbitmaps.app.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * One position from the phone's network location provider (Wi-Fi and cell towers), and only when
 * the user taps "Use Wi-Fi & mobile network" ([NetworkFix]). Nothing here runs on its own: no
 * stream, no background request, no retry. [once] makes a single request, which ends with the
 * first position or after its timeout, and the listener is gone either way.
 *
 * Orbit sends nothing. The platform's network location service works the position out; on many
 * phones it looks the Wi-Fi and cell towers up online.
 */
class NetworkLocation(private val context: Context) {
    private val manager: LocationManager? = context.getSystemService(LocationManager::class.java)

    /** Whether this phone has a network location provider at all, and whether it is on now. */
    fun availability(): NetworkFix.Availability {
        val lm = manager ?: return NetworkFix.Availability.MISSING
        val has = runCatching { LocationManager.NETWORK_PROVIDER in lm.allProviders }.getOrDefault(false)
        if (!has) return NetworkFix.Availability.MISSING
        val on = runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
        return if (on) NetworkFix.Availability.READY else NetworkFix.Availability.OFF
    }

    private fun allowed(): Boolean = listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    /**
     * One network position within [timeoutMs], or null (none came in time, or the request was
     * refused). Cancelling the caller cancels the request.
     */
    suspend fun once(timeoutMs: Long = NetworkFix.TIMEOUT_MS): Location? {
        val lm = manager ?: return null
        if (!allowed()) return null
        return withTimeoutOrNull(timeoutMs) { request(lm) }
    }

    private suspend fun request(lm: LocationManager): Location? = suspendCancellableCoroutine { cont ->
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val signal = CancellationSignal()
                cont.invokeOnCancellation { runCatching { signal.cancel() } }
                lm.getCurrentLocation(LocationManager.NETWORK_PROVIDER, signal, ContextCompat.getMainExecutor(context)) { loc ->
                    if (cont.isActive) cont.resume(loc)
                }
            } else {
                // All four methods are implemented: on API < 30 they are abstract on the platform interface.
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        runCatching { lm.removeUpdates(this) }
                        if (cont.isActive) cont.resume(location)
                    }

                    override fun onProviderEnabled(provider: String) {}

                    override fun onProviderDisabled(provider: String) {}

                    @Deprecated("Platform callback, unused")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                }
                cont.invokeOnCancellation { runCatching { lm.removeUpdates(listener) } }
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 0L, 0f, listener, Looper.getMainLooper())
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "network location refused: ${e.message}")
            if (cont.isActive) cont.resume(null)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "no network location provider: ${e.message}")
            if (cont.isActive) cont.resume(null)
        }
    }

    private companion object {
        const val TAG = "OrbitNetFix"
    }
}
