package org.orbitmaps.app.location

import android.location.Location
import android.os.SystemClock
import com.stadiamaps.ferrostar.core.location.NavigationLocationProviding
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.location.fusion.DeadReckoner
import org.orbitmaps.app.location.fusion.Fix
import org.orbitmaps.app.location.fusion.RouteLine
import uniffi.ferrostar.Route

/**
 * The GPS stream Ferrostar navigates with, plus short-outage bridging: real
 * fixes pass through untouched; when none has arrived for
 * [DeadReckoner.OUTAGE_AFTER_MS] (a tunnel), estimated positions along the
 * route follow at the fix interval, from [DeadReckoner], until the next real
 * fix or the reckoner gives up. Nothing runs while nobody navigates: the
 * timer exists only inside an active collection and is re-armed by each fix,
 * so with GPS working it never fires.
 *
 * Estimated fixes carry provider [PROVIDER] and an accuracy Ferrostar ignores
 * for step advance and rerouting; [isEstimated] tells the view model which of
 * Ferrostar's user locations were estimated (Ferrostar keeps the fix time).
 */
class DeadReckoningProvider(
    private val upstream: NavigationLocationProviding,
    /** The route being navigated (replaced on reroute). */
    private val route: () -> Route?,
    private val reckoner: DeadReckoner = DeadReckoner(),
    private val monoClock: () -> Long = { SystemClock.elapsedRealtime() },
) : NavigationLocationProviding {
    @Volatile private var line: Pair<Route, RouteLine>? = null
    private val estimatedTimes = LongArray(RECENT)
    private var estimatedNext = 0

    override suspend fun lastLocation(): Location? = upstream.lastLocation()

    override fun locationUpdates(intervalMillis: Long): Flow<Location> = channelFlow {
        reckoner.clear()
        var timer: Job? = null
        val step = intervalMillis.coerceAtLeast(1_000L)
        // At a 2 s interval (on foot) two missed fixes take longer than at 1 s.
        val outageAfter = outageAfterMs(reckoner.outageAfterMs, step)
        upstream.locationUpdates(intervalMillis).collect { loc ->
            timer?.cancel()
            val now = monoClock()
            val taken = if (loc.elapsedRealtimeNanos > 0) loc.elapsedRealtimeNanos / 1_000_000 else now
            reckoner.onFix(currentLine(), loc.toFix(), taken, now)
            send(loc)
            timer = launch {
                delay(outageAfter)
                while (isActive) {
                    val e = reckoner.estimate(currentLine(), monoClock()) ?: break
                    remember(e.timeMs)
                    send(
                        Location(PROVIDER).apply {
                            latitude = e.position.lat
                            longitude = e.position.lon
                            accuracy = e.accuracyM.toFloat()
                            speed = e.speedMps.toFloat()
                            bearing = e.bearing.toFloat()
                            time = e.timeMs
                            elapsedRealtimeNanos = monoClock() * 1_000_000
                        },
                    )
                    delay(step)
                }
            }
        }
    }

    /** Was the fix Ferrostar stamped [timeMs] one of ours (estimated)? */
    @Synchronized
    fun isEstimated(timeMs: Long): Boolean = estimatedTimes.any { it == timeMs && it != 0L }

    @Synchronized
    private fun remember(timeMs: Long) {
        estimatedTimes[estimatedNext] = timeMs
        estimatedNext = (estimatedNext + 1) % RECENT
    }

    private fun currentLine(): RouteLine? {
        val r = route() ?: return null
        line?.let { if (it.first === r) return it.second }
        return RouteLine.of(r).also { line = r to it }
    }

    companion object {
        const val PROVIDER = "orbit-estimated"
        private const val RECENT = 8

        /**
         * How long without a fix counts as an outage at [intervalMs]: the reckoner's
         * own threshold (2.5 s, made for 1 s fixes), or two missed fixes and a quarter
         * at a slower interval (4.5 s at 2 s), so a walk's late fix is not bridged.
         */
        fun outageAfterMs(base: Long, intervalMs: Long): Long = maxOf(base, intervalMs * 2 + intervalMs / 4)
    }
}

/** A platform fix as the positioning pipeline sees it. */
fun Location.toFix(estimated: Boolean = provider == DeadReckoningProvider.PROVIDER): Fix = Fix(
    position = LngLat(longitude, latitude),
    timeMs = time,
    accuracyM = if (hasAccuracy()) accuracy.toDouble() else null,
    speedMps = if (hasSpeed()) speed.toDouble() else null,
    courseDeg = if (hasBearing()) bearing.toDouble() else null,
    courseAccuracyDeg = if (hasBearingAccuracy()) bearingAccuracyDegrees.toDouble() else null,
    estimated = estimated,
)
