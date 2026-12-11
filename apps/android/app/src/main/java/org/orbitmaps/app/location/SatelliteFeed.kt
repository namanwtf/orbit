package org.orbitmaps.app.location

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/**
 * One satellite status as the platform reports it (a [android.location.GnssStatus], or a
 * fake in tests), read in place: counting the satellites in the fix builds nothing.
 */
interface StatusReading {
    val satelliteCount: Int
    fun usedInFix(index: Int): Boolean

    /** The per-satellite snapshot: built only while the satellite panel is open. */
    fun snapshot(): GnssSnapshot
}

/**
 * Where satellite status comes from. [register] starts the status callback and closing
 * the handle stops it; null when it cannot run (no precise location permission).
 */
fun interface StatusSource {
    fun register(onStatus: (StatusReading) -> Unit): AutoCloseable?
}

/** What the turn card's satellite chip shows: satellites in the fix, and whether any is in view at all. */
data class SatCount(val used: Int, val anyInView: Boolean)

/**
 * Satellite status for the drive screen, split by what it costs.
 *
 * - [counts]: the chip's count. Every status is counted in place (no allocation) and a
 *   value goes out only when the count changes, so a steady fix wakes nobody and
 *   recomposes nothing; the status callback runs off the main thread where the
 *   platform allows it (see [GnssMonitor]).
 * - [details]: the per-satellite snapshot (sky plot and table), built once a second,
 *   only while someone collects it: the satellite panel is open ([detailsWhile]).
 *
 * Both share one platform callback, registered while either is collected and released
 * when neither is. The last status is kept (a reference, the platform's status is
 * immutable) so the panel has its satellites the moment it opens ([latest]), as before.
 *
 * Positioning (location/fusion, location/roads) does not use any of this: it works from
 * the fixes alone.
 */
class SatelliteFeed(private val source: StatusSource) {
    private val lock = Any()
    private var handle: AutoCloseable? = null
    private val countSinks = ArrayList<(SatCount) -> Unit>()
    private val detailSinks = ArrayList<(GnssSnapshot) -> Unit>()
    private var count: SatCount? = null
    private var last: StatusReading? = null

    /** The chip's count: the current one first (when known), then only changes. */
    fun counts(): Flow<SatCount> = callbackFlow {
        val sink: (SatCount) -> Unit = { trySend(it) }
        // The current count goes out under the lock, so a status arriving meanwhile cannot be overtaken by it.
        synchronized(lock) {
            attach(countSinks, sink)
            count?.let { trySend(it) }
        }
        awaitClose { synchronized(lock) { detach(countSinks, sink) } }
    }.conflate()

    /** The per-satellite snapshot of each new status, about once a second, while collected (see [latest] for the current one). */
    fun details(): Flow<GnssSnapshot> = callbackFlow {
        val sink: (GnssSnapshot) -> Unit = { trySend(it) }
        synchronized(lock) { attach(detailSinks, sink) }
        awaitClose { synchronized(lock) { detach(detailSinks, sink) } }
    }.conflate()

    /** The snapshot of the latest status while the feed runs (for the panel's first frame), null otherwise. */
    fun latest(): GnssSnapshot? = synchronized(lock) { last }?.snapshot()

    /** The chip's count on a real drive; none while simulating (GPS is off). */
    fun countsWhile(simulating: Boolean): Flow<SatCount>? = if (simulating) null else counts()

    /** The details on a real drive with the satellite panel open; otherwise none, and nothing is built for them. */
    fun detailsWhile(simulating: Boolean, panelOpen: Boolean): Flow<GnssSnapshot>? =
        if (simulating || !panelOpen) null else details()

    private fun onStatus(reading: StatusReading) {
        val n = reading.satelliteCount
        var used = 0
        for (i in 0 until n) if (reading.usedInFix(i)) used++
        val anyInView = n > 0
        val detailed: List<(GnssSnapshot) -> Unit>?
        synchronized(lock) {
            // A status already on its way when the last collector stopped.
            if (countSinks.isEmpty() && detailSinks.isEmpty()) return
            last = reading
            val c = count
            if (c == null || c.used != used || c.anyInView != anyInView) {
                val changed = SatCount(used, anyInView)
                count = changed
                for (sink in countSinks) sink(changed)
            }
            detailed = if (detailSinks.isEmpty()) null else detailSinks.toList()
        }
        if (detailed != null) {
            val snapshot = reading.snapshot()
            for (sink in detailed) sink(snapshot)
        }
    }

    private fun <T> attach(sinks: MutableList<T>, sink: T) {
        sinks += sink
        if (handle == null) handle = source.register(::onStatus)
    }

    private fun <T> detach(sinks: MutableList<T>, sink: T) {
        sinks -= sink
        if (countSinks.isEmpty() && detailSinks.isEmpty()) {
            handle?.close()
            handle = null
            count = null
            last = null
        }
    }
}
