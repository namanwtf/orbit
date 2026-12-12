package org.orbitmaps.app.e2e

import android.app.Activity
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Counts the frames MapLibre renders, through the map's own
 * did-finish-rendering-frame callback. dumpsys gfxinfo does not see these: the
 * map draws into its own surface, outside the app's view hierarchy.
 *
 * Also notes when MapLibre reports itself idle (did-become-idle: the last
 * frame needed no further one, every tile in view is loaded), and when each
 * recent frame landed ([SystemClock.uptimeMillis], the clock of the app's map
 * change log, map/MapTrace), for the idle checks' reports.
 *
 * A camera move asked for since that idle (MapLibre's camera-will-change,
 * delivered on the main thread as the move is made) means the map is not at
 * rest, even before it has drawn a frame of it: without that, a check made
 * right after the app moved the camera found the last idle still standing and
 * passed at once (seen on CI: the route preview's screenshot taken before the
 * fit to the route was drawn).
 *
 * Nor is it at rest while a frame is under way (will-start-rendering-frame
 * with no did-finish since, [MapRest]): MapLibre can begin one more frame
 * right after the frame that said idle, and on the CI emulator a frame of a
 * map world takes 2 to 6 s, longer than the quiet time, so that frame and the
 * one after it landed in the idle window (the worlds' "1 or 2 frames at rest").
 */
class MapFrames private constructor(val view: MapView) {
    val frames = AtomicInteger()
    val styleLoads = AtomicInteger()
    val errors: MutableList<String> = CopyOnWriteArrayList()

    /**
     * What MapLibre reported loading for the symbol layers since [attach]:
     * glyph ranges and sprite sheets loaded or failed, shaders compiled or
     * failed (by MapLibre's shader number). For the labels check's report.
     */
    val resources: MutableList<String> = CopyOnWriteArrayList()
    private val lastFrameAt = AtomicLong(0)

    /** When the latest frame began ([SystemClock.uptimeMillis], will-start-rendering-frame), and whether none has finished since. */
    private val lastStartAt = AtomicLong(0)
    @Volatile private var startedSinceDone = false

    /** When the latest finished frame began ([SystemClock.uptimeMillis]), 0 before the first. */
    private val lastDoneStartAt = AtomicLong(0)

    /** [frames] when MapLibre last said it was idle (-1 before that). */
    private val idleAtFrame = AtomicInteger(-1)

    /** Camera moves asked for (camera-will-change), and their count when MapLibre last said it was idle. */
    private val cameraChanges = AtomicInteger()
    private val cameraChangesAtIdle = AtomicInteger(-1)

    /** The map, once MapLibre has handed it over (main thread only). */
    var map: MapLibreMap? = null
        private set
    private val frameTimes = ArrayDeque<Long>()

    /**
     * What MapLibre itself reported, with when ([SystemClock.uptimeMillis]):
     * each frame's start and end, tile work, missing images, glyph and sprite
     * requests and loads, camera moves, idle. For the idle checks' reports.
     */
    private val events = ArrayDeque<Pair<Long, String>>()

    private fun event(what: String) = synchronized(events) {
        events.addLast(SystemClock.uptimeMillis() to what)
        while (events.size > 2_000) events.removeFirst()
    }

    private fun attach() {
        view.addOnDidFinishRenderingFrameListener(
            MapView.OnDidFinishRenderingFrameListener { fully, encoding, rendering ->
                frames.incrementAndGet()
                lastFrameAt.set(System.nanoTime())
                synchronized(frameTimes) {
                    frameTimes.addLast(SystemClock.uptimeMillis())
                    while (frameTimes.size > 200) frameTimes.removeFirst()
                }
                startedSinceDone = false
                lastDoneStartAt.set(lastStartAt.get())
                event(String.format(Locale.ROOT, "frame done%s (encoding %.1f, rendering %.1f)", if (fully) "" else ", partial", encoding, rendering))
            },
        )
        view.addOnWillStartRenderingFrameListener {
            lastStartAt.set(SystemClock.uptimeMillis())
            startedSinceDone = true
            event("frame starts")
        }
        view.addOnTileActionListener { op, x, y, z, wrap, overscaledZ, source -> event("tile $op $source $z/$x/$y${if (overscaledZ != z) " oz$overscaledZ" else ""}${if (wrap != 0) " w$wrap" else ""}") }
        view.addOnStyleImageMissingListener { id -> event("image missing $id") }
        view.addOnSourceChangedListener { id -> event("source changed $id") }
        view.addOnGlyphsRequestedListener { stack, from, to -> event("glyphs requested ${stack.joinToString(",")} $from-$to") }
        view.addOnSpriteRequestedListener { id, url -> event("sprite requested $id $url") }
        view.addOnGlyphsLoadedListener { stack, from, to -> event("glyphs loaded ${stack.joinToString(",")} $from-$to") }
        view.addOnGlyphsErrorListener { stack, from, to -> event("glyphs failed ${stack.joinToString(",")} $from-$to") }
        view.addOnSpriteLoadedListener { id, _ -> event("sprite loaded $id") }
        view.addOnSpriteErrorListener { id, _ -> event("sprite failed $id") }
        // Delivered on the main thread after the frame that left nothing to do, so it follows that frame's callback.
        view.addOnCameraWillChangeListener { animated ->
            cameraChanges.incrementAndGet()
            event("camera will change${if (animated) " (animated)" else ""}")
        }
        view.addOnDidBecomeIdleListener {
            idleAtFrame.set(frames.get())
            cameraChangesAtIdle.set(cameraChanges.get())
            event("idle")
        }
        view.getMapAsync { m -> map = m }
        view.addOnDidFinishLoadingStyleListener { styleLoads.incrementAndGet() }
        view.addOnDidFailLoadingMapListener { msg -> errors.add("map failed to load: $msg") }
        view.addOnGlyphsLoadedListener { stack, from, to -> resources.add("glyphs ${stack.joinToString(",")} $from-$to") }
        view.addOnGlyphsErrorListener { stack, from, to -> resources.add("GLYPHS FAILED ${stack.joinToString(",")} $from-$to") }
        view.addOnSpriteLoadedListener { id, url -> resources.add("sprite $id $url") }
        view.addOnSpriteErrorListener { id, url -> resources.add("SPRITE FAILED $id $url") }
        view.addOnPostCompileShaderListener { shader, backend, _ -> resources.add("shader $shader/$backend") }
        view.addOnShaderCompileFailedListener { shader, backend, defines -> resources.add("SHADER FAILED $shader/$backend ${defines.take(120)}") }
        view.addOnRenderErrorListener(
            object : MapView.OnRenderErrorListener {
                override fun onRenderError() {
                    errors.add("render error")
                }

                override fun onRenderError(message: String) {
                    errors.add("render error: $message")
                }
            },
        )
    }

    /** Milliseconds since the last rendered frame (Long.MAX_VALUE before the first). */
    fun quietMs(): Long {
        val t = lastFrameAt.get()
        return if (t == 0L) Long.MAX_VALUE else (System.nanoTime() - t) / 1_000_000
    }

    /**
     * MapLibre said it was idle after its latest frame (nothing pending: tiles,
     * fades, camera, data), no camera move has been asked for since, and no
     * frame has begun since ([MapRest.underWay]).
     */
    fun idle(): Boolean =
        idleAtFrame.get() == frames.get() && cameraChangesAtIdle.get() == cameraChanges.get() &&
            !MapRest.underWay(startedSinceDone, lastStartAt.get(), SystemClock.uptimeMillis())

    /** A frame has begun and not finished yet ([MapRest.underWay]); read on the main thread, with [frames], for one moment. */
    fun frameUnderWay(): Boolean = MapRest.underWay(startedSinceDone, lastStartAt.get(), SystemClock.uptimeMillis())

    /**
     * When the latest finished frame began ([SystemClock.uptimeMillis], will-start-rendering-frame), 0
     * before the first. MapLibre lays out and fades its symbols at the start of a frame, so a frame
     * that began some time after a moment has every name placed by then faded in further.
     */
    fun lastDoneFrameStart(): Long = lastDoneStartAt.get()

    /** Uptime of the latest rendered frame ([SystemClock.uptimeMillis]), 0 before the first. */
    fun lastFrameUptime(): Long = synchronized(frameTimes) { frameTimes.lastOrNull() ?: 0L }

    /**
     * Waits until the map is at rest: no frame for [quietMs] and MapLibre idle
     * after its last frame; false on timeout. The quiet time alone is not
     * enough on a slow emulator, where one frame can take longer than that
     * (MapLibre's render thread stuck for seconds in vkWaitForFences on
     * SwiftShader): the gap between two frames of the same burst then looks
     * like rest.
     */
    fun waitUntilIdle(quietMs: Long = 2_000, timeoutMs: Long = 30_000): Boolean =
        Device.waitFor(timeoutMs, 100) { frames.get() > 0 && quietMs() >= quietMs && idle() }

    /** Frames rendered while [block] runs. */
    fun count(block: () -> Unit): Int {
        val before = frames.get()
        block()
        return frames.get() - before
    }

    /** Uptimes of the frames rendered in [fromMs, toMs]. */
    fun frameTimes(fromMs: Long, toMs: Long): List<Long> = synchronized(frameTimes) { frameTimes.filter { it in fromMs..toMs } }

    /** MapLibre's own events in [fromMs, toMs], oldest first. */
    fun eventsBetween(fromMs: Long, toMs: Long): List<Pair<Long, String>> = synchronized(events) { events.filter { it.first in fromMs..toMs } }

    /**
     * [list] for a report: how many of each kind first (a tile's operation
     * and source, without its id), then each at its time relative to
     * [originMs], the first [max] of them.
     */
    fun describeEvents(list: List<Pair<Long, String>>, originMs: Long, max: Int = 30, latest: Boolean = false): String {
        if (list.isEmpty()) return "none"
        fun kind(s: String) = if (s.startsWith("tile ")) s.split(' ').take(3).joinToString(" ") else s
        val counts = list.groupingBy { kind(it.second) }.eachCount().entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key} ×${it.value}" }
        val shown = if (latest) list.takeLast(max) else list.take(max)
        val each = shown.joinToString("; ") { String.format(Locale.ROOT, "%+.3f s %s", (it.first - originMs) / 1000.0, it.second) }
        val cut = list.size > max
        return "${list.size}: $counts — ${if (cut && latest) "…; " else ""}$each${if (cut && !latest) "; …" else ""}"
    }

    /** "+0.412 s, +2.950 s" relative to [originMs]. */
    fun describeFrames(times: List<Long>, originMs: Long): String =
        times.joinToString(", ") { String.format(Locale.ROOT, "%+.3f s", (it - originMs) / 1000.0) }.ifEmpty { "none" }

    companion object {
        /** Finds the MapView in [activity] and starts counting (on the main thread). */
        fun attach(activity: Activity): MapFrames? {
            var result: MapFrames? = null
            Device.instrumentation.runOnMainSync {
                val map = find(activity.window.decorView)
                if (map != null) result = MapFrames(map).also { it.attach() }
            }
            return result
        }

        private fun find(v: View): MapView? {
            if (v is MapView) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
            return null
        }
    }
}
