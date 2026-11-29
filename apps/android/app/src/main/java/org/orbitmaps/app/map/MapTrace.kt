package org.orbitmaps.app.map

import android.os.SystemClock
import android.util.Log
import org.orbitmaps.app.BuildConfig
import java.util.Locale

/**
 * Debug builds only: a log of every change Orbit makes to the MapLibre map
 * at the moment it reaches MapLibre (a GeoJSON source set, a layer or image
 * added, a layout or paint property, a style load or in-place restack, a
 * camera move, the frame-rate cap, a snapshot), so a map frame drawn while
 * nothing should change can be traced to its cause.
 *
 * Each entry goes to logcat under [TAG] (info level, kept by the CI job's
 * log filter) and into a small in-memory ring the end-to-end test reads in
 * the app's own process: when an idle check counts frames, it prints the
 * changes made during and just before its window (OrbitE2ETest.measureIdle).
 *
 * In release builds [record] is a constant-false branch: nothing is built or
 * kept (the detail is a lambda, inlined behind BuildConfig.DEBUG).
 */
object MapTrace {
    const val TAG = "OrbitMapTrace"

    /** Entries kept for the test (a few minutes of driving at a change or two per fix). */
    const val CAPACITY = 600

    /** One change: when ([SystemClock.uptimeMillis]), what (a gate key such as `source:orbit-puck`), and its detail. */
    data class Entry(val atMs: Long, val what: String, val detail: String)

    val enabled: Boolean get() = BuildConfig.DEBUG

    /** The clock entries are stamped with: uptime, the e2e test's clock too. Replaced in unit tests. */
    internal var clock: () -> Long = { SystemClock.uptimeMillis() }

    /** Also written to logcat (off in unit tests, where android.util.Log is a stub). */
    internal var log: Boolean = true

    private val ring = ArrayDeque<Entry>()

    /** A change has just been sent to MapLibre; [detail] is only built in debug builds. */
    inline fun record(what: String, detail: () -> String = { "" }) {
        if (BuildConfig.DEBUG) add(what, detail())
    }

    @PublishedApi
    internal fun add(what: String, detail: String) {
        val e = Entry(clock(), what, detail)
        synchronized(ring) {
            ring.addLast(e)
            while (ring.size > CAPACITY) ring.removeFirst()
        }
        if (log) Log.i(TAG, "@${e.atMs} $what${if (detail.isEmpty()) "" else " $detail"}")
    }

    /** Entries stamped in [fromMs, toMs] (uptime), oldest first. */
    fun between(fromMs: Long, toMs: Long): List<Entry> = synchronized(ring) { ring.filter { it.atMs in fromMs..toMs } }

    /** The latest entry stamped before [ms], if any. */
    fun lastBefore(ms: Long): Entry? = synchronized(ring) { ring.lastOrNull { it.atMs < ms } }

    fun clear() = synchronized(ring) { ring.clear() }

    /**
     * [entries] for a test report, times relative to [originMs] (`+1.250 s`,
     * `-0.300 s` before it), with how many of each kind first:
     * `3 changes: source:orbit-crow-fly ×2, camera ×1 — +0.120 s …`.
     */
    fun describe(entries: List<Entry>, originMs: Long): String {
        if (entries.isEmpty()) return "no map changes"
        val counts = entries.groupingBy { it.what }.eachCount().entries.sortedByDescending { it.value }
            .joinToString(", ") { "${it.key} ×${it.value}" }
        val lines = entries.joinToString("; ") { e ->
            val s = (e.atMs - originMs) / 1000.0
            String.format(Locale.ROOT, "%+.3f s %s%s", s, e.what, if (e.detail.isEmpty()) "" else " (${e.detail})")
        }
        return "${entries.size} change${if (entries.size == 1) "" else "s"}: $counts — $lines"
    }

    /** A short fingerprint of a GeoJSON string for the log: its length and a hash, so equal data reads equal. */
    fun fingerprint(json: String): String = String.format(Locale.ROOT, "%d B #%08x", json.length, json.hashCode())
}
