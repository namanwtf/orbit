package org.orbitmaps.app.e2e

import org.orbitmaps.app.map.MapTrace
import java.util.Locale

/**
 * Why the map drew during an idle window: the frames' times, whether the map
 * was at rest when the window opened, and the changes the app sent to MapLibre
 * during the window and just before it (map/MapTrace, debug builds), with a
 * one-line verdict first, for the check's detail (metrics.json and the log).
 */
object IdleWindow {
    /** How far back before the window the app's map changes are listed. */
    const val BEFORE_MS = 10_000L

    /** Longest detail (logcat cuts a line at about 4 KB; metrics.json keeps it all anyway). */
    private const val MAX_CHARS = 3_000

    fun explain(f: MapFrames?, rested: Boolean?, startMs: Long, endMs: Long, during: List<MapTrace.Entry>): String {
        if (!MapTrace.enabled) return "no map change log in this build"
        val before = MapTrace.between(startMs - BEFORE_MS, startMs - 1)
        val earlier = if (before.isEmpty()) MapTrace.lastBefore(startMs - BEFORE_MS) else null
        val times = f?.frameTimes(startMs, endMs).orEmpty()
        val verdict = when {
            during.isNotEmpty() -> "the app changed the map during the window: " + during.map { it.what }.distinct().joinToString(", ")
            rested == false -> "the map never came to rest before the window (MapLibre not idle within the wait): it was still drawing the changes before it"
            before.isNotEmpty() -> "no change during the window; MapLibre was still finishing the changes just before it"
            else -> "no change from the app during or before the window: MapLibre drew on its own (a transition, tiles, a snapshot)"
        }
        val text = buildString {
            append(verdict)
            append(". At rest before the window: ").append(if (rested == true) "yes" else if (rested == false) "no (timed out)" else "unknown")
            append(". Frames at ").append(f?.describeFrames(times, startMs) ?: "n/a")
            append(". During: ").append(MapTrace.describe(during, startMs))
            append(". In the ${BEFORE_MS / 1000} s before: ").append(MapTrace.describe(before, startMs))
            if (earlier != null) {
                append(String.format(Locale.ROOT, ". Last change before that: %s at %+.1f s", earlier.what, (earlier.atMs - startMs) / 1000.0))
            }
            if (f != null) {
                append(". MapLibre's own events during: ").append(f.describeEvents(f.eventsBetween(startMs, endMs), startMs))
                append(". In the ${BEFORE_MS / 1000} s before: ").append(f.describeEvents(f.eventsBetween(startMs - BEFORE_MS, startMs - 1), startMs, max = 10))
            }
        }
        return if (text.length <= MAX_CHARS) text else text.take(MAX_CHARS - 1) + "…"
    }
}
