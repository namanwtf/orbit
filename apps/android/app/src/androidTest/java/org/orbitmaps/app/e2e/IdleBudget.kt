package org.orbitmaps.app.e2e

import android.os.SystemClock
import org.orbitmaps.app.map.MapTrace

/**
 * Frames drawn over a window in which nothing on screen should move, from the
 * moment the map is at rest ([MapFrames.waitUntilIdle]): MapLibre's own frame
 * counter for the map, `dumpsys gfxinfo` for the app's windows (the panels).
 * The same measurement as the drive test's idle checks, for the scenarios:
 * the route options, a map world, a car standing still during guidance.
 *
 * When map frames are counted, the check says why ([IdleWindow]): when they
 * landed and every change the app sent to the map during and just before the
 * window (debug builds log them, map/MapTrace).
 */
object IdleBudget {
    class Result(val mapFrames: Int?, val uiFrames: Int?, val waitMs: Long)

    /**
     * Measures [seconds] of rest and checks the map frames against [maxMapFrames] and the UI frames
     * against [maxUiFrames]. Metrics go under `idle_<key>_…`; [what] names the checks.
     */
    fun measure(
        report: E2eReport,
        frames: MapFrames?,
        pkg: String,
        key: String,
        what: String,
        seconds: Int,
        maxMapFrames: Int,
        maxUiFrames: Int = maxMapFrames,
        uiDetail: String = "dumpsys gfxinfo",
        restTimeoutMs: Long = 20_000,
        quietMs: Long = 2_000,
    ): Result {
        val waitStart = SystemClock.uptimeMillis()
        val rested = frames?.waitUntilIdle(quietMs, restTimeoutMs)
        val start = SystemClock.uptimeMillis()
        Device.resetUiFrames(pkg)
        val mapFrames = frames?.count { Thread.sleep(seconds * 1000L) }
        val end = SystemClock.uptimeMillis()
        val uiFrames = Device.uiFrames(pkg)
        val changes = MapTrace.between(start, end)
        report.metric("idle_${key}_map_frames", mapFrames)
        report.metric("idle_${key}_ui_frames", uiFrames)
        report.metric("idle_${key}_wait_ms", start - waitStart)
        if (MapTrace.enabled) report.metric("idle_${key}_map_changes", changes.size)
        val ok = mapFrames != null && mapFrames <= maxMapFrames
        val detail = if (ok && changes.isEmpty() && mapFrames == 0) "" else IdleWindow.explain(frames, rested, start, end, changes)
        report.check("battery", "$what: map frames in $seconds s", ok, mapFrames, "≤ $maxMapFrames", detail)
        report.check("battery", "$what: UI frames in $seconds s", uiFrames != null && uiFrames <= maxUiFrames, uiFrames, "≤ $maxUiFrames", uiDetail)
        return Result(mapFrames, uiFrames, start - waitStart)
    }
}
