package org.orbitmaps.app.e2e

import android.content.Context
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Fixes for the platform GPS provider from inside the test, the way a phone's
 * GNSS chip would deliver them: LocationManager's test provider replaces
 * "gps" for every app on the device, so the app's own path runs unchanged
 * (GpsLocationProvider → DeadReckoningProvider → Ferrostar's off-route
 * detection and reroute). The test runs in the app's process, so the app's
 * package is made the mock-location app (`appops set … android:mock_location
 * allow`, which the shell user may do) for the duration of the test only.
 *
 * One fix per second from a background thread: the queued fixes of [follow]
 * in order, then the last position again (speed 0) so the app never sees a
 * GPS outage while the test waits on the UI, unless the test asks for one
 * ([silence]: no fix at all, as indoors, until [resume]).
 */
class MockGps(private val context: Context) : AutoCloseable {
    private val lm: LocationManager? = context.getSystemService(LocationManager::class.java)
    private val queue = ArrayDeque<TestFix>()
    @Volatile private var last: TestFix? = null
    @Volatile private var running = false
    @Volatile private var silent = false
    private var worker: Thread? = null
    private var added = false
    val sent = AtomicInteger()
    @Volatile var lastError: String? = null

    /** Starts feeding [at]. Returns null on success, else why the test provider could not be set up. */
    fun start(at: TestFix): String? {
        val manager = lm ?: return "no LocationManager"
        val pkg = context.packageName
        val op = Device.sh("appops set $pkg android:mock_location allow").trim()
        try {
            runCatching { manager.removeTestProvider(LocationManager.GPS_PROVIDER) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                manager.addTestProvider(
                    LocationManager.GPS_PROVIDER,
                    ProviderProperties.Builder()
                        .setHasNetworkRequirement(false)
                        .setHasSatelliteRequirement(true)
                        .setHasCellRequirement(false)
                        .setHasMonetaryCost(false)
                        .setHasAltitudeSupport(true)
                        .setHasSpeedSupport(true)
                        .setHasBearingSupport(true)
                        .setPowerUsage(ProviderProperties.POWER_USAGE_HIGH)
                        .setAccuracy(ProviderProperties.ACCURACY_FINE)
                        .build(),
                )
            } else {
                @Suppress("DEPRECATION")
                manager.addTestProvider(LocationManager.GPS_PROVIDER, false, true, false, false, true, true, true, Criteria.POWER_HIGH, Criteria.ACCURACY_FINE)
            }
            added = true
            manager.setTestProviderEnabled(LocationManager.GPS_PROVIDER, true)
        } catch (e: SecurityException) {
            return "test provider refused (appops said \"$op\"): $e"
        } catch (e: IllegalArgumentException) {
            return "test provider not added: $e"
        }
        last = at
        push(at)
        running = true
        worker = thread(name = "mock-gps", isDaemon = true) {
            while (running) {
                try {
                    Thread.sleep(1_000)
                } catch (_: InterruptedException) {
                    break
                }
                if (!running) break
                if (silent) continue
                val next = synchronized(queue) { queue.removeFirstOrNull() } ?: last?.copy(speedMps = 0.0)
                if (next != null) push(next)
            }
        }
        return null
    }

    /** Drives through [fixes], one per second, then holds the last one. Replaces what was queued. */
    fun follow(fixes: List<TestFix>) {
        synchronized(queue) {
            queue.clear()
            queue.addAll(fixes)
        }
    }

    /** Stops the car where it is: drops what is queued, so the last fix sent is held (speed 0). */
    fun stop() = follow(emptyList())

    /** No fix at all from now on (the GPS sees no sky), until [resume]. */
    fun silence() {
        silent = true
    }

    /** Fixes again, from the last position. */
    fun resume() {
        silent = false
    }

    /** Fixes still queued. */
    fun remaining(): Int = synchronized(queue) { queue.size }

    /** The position last sent. */
    fun position(): TestFix? = last

    private fun push(f: TestFix) {
        val manager = lm ?: return
        val loc = Location(LocationManager.GPS_PROVIDER).apply {
            latitude = f.position.lat
            longitude = f.position.lon
            altitude = 2.0
            accuracy = 4f
            speed = f.speedMps.toFloat()
            f.bearing?.let { bearing = it.toFloat() }
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                verticalAccuracyMeters = 3f
                speedAccuracyMetersPerSecond = 0.5f
                if (f.bearing != null) bearingAccuracyDegrees = 8f
            }
        }
        try {
            manager.setTestProviderLocation(LocationManager.GPS_PROVIDER, loc)
            last = f
            sent.incrementAndGet()
        } catch (e: RuntimeException) {
            lastError = e.toString()
            Log.w(Device.TAG, "mock fix not accepted: $e")
        }
    }

    /** Stops feeding and gives "gps" back to the emulator (its own position, `adb emu geo fix`). */
    override fun close() {
        running = false
        worker?.interrupt()
        worker?.join(3_000)
        if (added) runCatching { lm?.removeTestProvider(LocationManager.GPS_PROVIDER) }
        added = false
        runCatching { Device.sh("appops set ${context.packageName} android:mock_location default") }
    }
}
