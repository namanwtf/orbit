package org.orbitmaps.app.e2e

import android.content.Context
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.SystemClock
import android.util.Log
import org.orbitmaps.app.geo.LngLat
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * The phone's network location ("network": Wi-Fi and cell towers) from inside the test, through
 * LocationManager's test provider, the way [MockGps] feeds "gps". The AOSP emulator image has no
 * network location of its own; [start] adds one, on and silent, so the app sees a phone with a
 * network location and offers "Use Wi-Fi & mobile network". Nothing is sent until [answer]: the
 * app's passive listener must not hear a network fix before the user's tap. [answer] then sends
 * the same rough fix once a second until [close], so the app's one request (getCurrentLocation)
 * gets it whenever it asks. The app's package must already be the mock-location app ([MockGps.start]).
 */
class MockNetworkLocation(private val context: Context) : AutoCloseable {
    private val lm: LocationManager? = context.getSystemService(LocationManager::class.java)
    @Volatile private var running = false
    private var worker: Thread? = null
    private var added = false
    val sent = AtomicInteger()
    @Volatile var lastError: String? = null

    /** Adds the network provider, on. Returns null on success, else why it could not be added. */
    fun start(): String? {
        val manager = lm ?: return "no LocationManager"
        try {
            runCatching { manager.removeTestProvider(LocationManager.NETWORK_PROVIDER) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                manager.addTestProvider(
                    LocationManager.NETWORK_PROVIDER,
                    ProviderProperties.Builder()
                        .setHasNetworkRequirement(true)
                        .setHasSatelliteRequirement(false)
                        .setHasCellRequirement(true)
                        .setHasMonetaryCost(false)
                        .setHasAltitudeSupport(false)
                        .setHasSpeedSupport(false)
                        .setHasBearingSupport(false)
                        .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
                        .setAccuracy(ProviderProperties.ACCURACY_COARSE)
                        .build(),
                )
            } else {
                @Suppress("DEPRECATION")
                manager.addTestProvider(LocationManager.NETWORK_PROVIDER, true, false, true, false, false, false, false, Criteria.POWER_LOW, Criteria.ACCURACY_COARSE)
            }
            added = true
            manager.setTestProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        } catch (e: SecurityException) {
            return "network test provider refused: $e"
        } catch (e: IllegalArgumentException) {
            return "network test provider not added: $e"
        }
        return null
    }

    /** From now on, a fix at [at], [accuracyM] rough, once a second (the first at once). */
    fun answer(at: LngLat, accuracyM: Float) {
        if (running) return
        running = true
        worker = thread(name = "mock-network", isDaemon = true) {
            while (running) {
                push(at, accuracyM)
                try {
                    Thread.sleep(1_000)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
    }

    /** No more fixes (the provider stays, silent). */
    fun quiet() {
        running = false
        worker?.interrupt()
        worker?.join(3_000)
        worker = null
    }

    private fun push(at: LngLat, accuracyM: Float) {
        val manager = lm ?: return
        val loc = Location(LocationManager.NETWORK_PROVIDER).apply {
            latitude = at.lat
            longitude = at.lon
            accuracy = accuracyM
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        try {
            manager.setTestProviderLocation(LocationManager.NETWORK_PROVIDER, loc)
            sent.incrementAndGet()
        } catch (e: RuntimeException) {
            lastError = e.toString()
            Log.w(Device.TAG, "mock network fix not accepted: $e")
        }
    }

    /** Stops feeding and removes the test provider. */
    override fun close() {
        quiet()
        if (added) runCatching { lm?.removeTestProvider(LocationManager.NETWORK_PROVIDER) }
        added = false
    }
}
