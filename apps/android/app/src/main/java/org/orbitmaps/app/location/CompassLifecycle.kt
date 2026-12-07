package org.orbitmaps.app.location

import org.orbitmaps.app.location.fusion.CompassReading

/** A heading sensor that can be switched on and off (the rotation-vector sensor in the app, a fake in tests). */
interface CompassSensor {
    fun available(): Boolean

    /** Registers the sensor; readings go to [onReading] until the returned handle is closed (which unregisters it). */
    fun start(onReading: (CompassReading) -> Unit): AutoCloseable
}

/** Runs [block] once after [delayMs] unless the returned handle is closed first. */
fun interface Timer {
    fun schedule(delayMs: Long, block: () -> Unit): AutoCloseable
}

/**
 * When the rotation-vector compass is registered during navigation, and the
 * latest reading it gave.
 *
 * The view model calls [update] at every navigation fix with whether the
 * compass may run at all ([update]'s `active`: navigating, screen on, not
 * simulating, not arrived) and whether the positioning pipeline wants it now
 * (off the route and slow; on foot, whenever below running pace). It is registered while wanted and kept for
 * [lingerMs] after the last want, so it is not switched on and off at every
 * fix. The linger is timed by a [Timer] of its own, so the sensor is released
 * even when no fix follows (GPS lost, trip ended).
 *
 * Every path that ends or pauses navigation (arrival, the notification's End,
 * the app going to the background, ending the trip in the app) calls
 * [release] or [update] with `active = false`: the sensor is unregistered at
 * once and the last reading is forgotten.
 *
 * Not thread-safe: call it from one thread (the main thread in the app).
 */
class CompassLifecycle(
    private val sensor: CompassSensor,
    private val timer: Timer,
    /** Monotonic milliseconds. */
    private val clock: () -> Long,
    val lingerMs: Long = LINGER_MS,
) {
    private var handle: AutoCloseable? = null
    private var expiry: AutoCloseable? = null
    private var wantedAt = 0L

    @Volatile private var latest: Pair<CompassReading, Long>? = null

    /** The sensor is registered now. */
    val registered: Boolean get() = handle != null

    /**
     * @param active the compass may run (navigating with the screen on, not simulated, not arrived).
     * @param wanted positioning would use a compass reading for this fix.
     */
    fun update(active: Boolean, wanted: Boolean) {
        if (!active) {
            release()
            return
        }
        val now = clock()
        if (wanted) wantedAt = now
        val want = wantedAt > 0 && now - wantedAt < lingerMs
        if (!want) {
            stop()
            return
        }
        if (handle == null) {
            if (!sensor.available()) return
            handle = sensor.start { r -> latest = r to clock() }
        }
        armExpiry(now)
    }

    /** Unregister now and forget the last want and reading (end of a trip, background). */
    fun release() {
        wantedAt = 0L
        stop()
    }

    /** The latest reading if it arrived within [maxAgeMs] (monotonic), else null. */
    fun reading(maxAgeMs: Long = MAX_AGE_MS): CompassReading? {
        val (r, at) = latest ?: return null
        return r.takeIf { clock() - at <= maxAgeMs }
    }

    private fun stop() {
        expiry?.close()
        expiry = null
        handle?.close()
        handle = null
        latest = null
    }

    /** One pending check at the end of the linger; re-armed from there while the want is renewed. */
    private fun armExpiry(now: Long) {
        if (expiry != null) return
        val left = (wantedAt + lingerMs - now).coerceAtLeast(1L)
        expiry = timer.schedule(left) {
            expiry = null
            val t = clock()
            if (handle == null) return@schedule
            if (t - wantedAt >= lingerMs) stop() else armExpiry(t)
        }
    }

    companion object {
        /** Kept on this long after the last fix that wanted it. */
        const val LINGER_MS = 10_000L

        /** A reading older than this is not used for a fix (GNSS time and the phone clock can disagree). */
        const val MAX_AGE_MS = 3_000L
    }
}
