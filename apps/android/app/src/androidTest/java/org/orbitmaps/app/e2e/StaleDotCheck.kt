package org.orbitmaps.app.e2e

import android.graphics.Bitmap
import android.graphics.PointF
import android.os.SystemClock
import org.maplibre.android.geometry.LatLng
import org.orbitmaps.app.geo.LngLat
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The browse dot as a person sees it, read back from the screen's pixels where the map draws the
 * position: the old-position dot (map/MapController.puckDotStale) has a grey core and no blue, the
 * live dot (puckDot) a blue core. Only the core is read (the inner 3/4 of its radius), which both
 * dots draw opaque over whatever map is under them, by day and by night.
 */
object StaleDotCheck {
    enum class Kind { BLUE, GREY, OTHER }

    /** The core's colour class: the live dot's blue (#3B82F6), the old dot's slate grey (#6B7280), or anything else. */
    fun classify(argb: Int): Kind {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        return when {
            b >= 180 && b - r >= 90 -> Kind.BLUE
            max - min <= 32 && max in 80..175 -> Kind.GREY
            else -> Kind.OTHER
        }
    }

    /** The core's pixels round (cx, cy) px, [coreRadiusPx] being the dot's core radius. */
    class Result(val grey: Int, val blue: Int, val total: Int) {
        /** Mostly grey and no blue at all: the old-position dot. */
        val stale: Boolean get() = total > 0 && grey * 10 >= total * 6 && blue == 0

        /** Mostly blue: the live dot. */
        val live: Boolean get() = total > 0 && blue * 10 >= total * 6

        fun describe(): String = String.format(Locale.ROOT, "%d px read: %d grey, %d blue", total, grey, blue)
    }

    fun measure(b: Bitmap, cx: Float, cy: Float, coreRadiusPx: Float): Result {
        val r = (coreRadiusPx * 0.75f).roundToInt().coerceAtLeast(1)
        var grey = 0
        var blue = 0
        var total = 0
        for (dy in -r..r) for (dx in -r..r) {
            if (dx * dx + dy * dy > r * r) continue
            val x = (cx + dx).roundToInt()
            val y = (cy + dy).roundToInt()
            if (x !in 0 until b.width || y !in 0 until b.height) continue
            total++
            when (classify(b.getPixel(x, y))) {
                Kind.GREY -> grey++
                Kind.BLUE -> blue++
                Kind.OTHER -> {}
            }
        }
        return Result(grey, blue, total)
    }

    /** The core radius of the browse dot on this screen (px): 0.4 of its 13 dp radius (MapController.puckDot). */
    fun coreRadiusPx(): Float = 13f * 0.4f * Device.instrumentation.targetContext.resources.displayMetrics.density

    /** Where [p] is on the screen now (px), or null without a map. */
    fun onScreen(frames: MapFrames, p: LngLat): PointF? {
        var out: PointF? = null
        Device.instrumentation.runOnMainSync {
            val m = frames.map ?: return@runOnMainSync
            val at = IntArray(2)
            frames.view.getLocationOnScreen(at)
            val s = m.projection.toScreenLocation(LatLng(p.lat, p.lon))
            out = PointF(at[0] + s.x, at[1] + s.y)
        }
        return out
    }

    /** The dot at [p] read from the screen now, or null without a map or a screenshot. */
    fun read(frames: MapFrames, p: LngLat): Pair<PointF, Result>? {
        val at = onScreen(frames, p) ?: return null
        val screen = ScreenColours.grab() ?: return null
        return try {
            at to measure(screen, at.x, at.y, coreRadiusPx())
        } finally {
            screen.recycle()
        }
    }

    /** How long [readUntil] waits for a frame that shows the dot asked for. */
    const val SHOW_WAIT_MS = 30_000L

    /** How often [readUntil] reads the screen again. */
    private const val POLL_MS = 500L

    /** A read of the dot ([read]), made [waitedMs] after the wait began, with the map [frames] drawn in that time. */
    class Reading(val at: PointF, val result: Result, val waitedMs: Long, val frames: Int) {
        fun describeWait(): String = String.format(Locale.ROOT, "read after %.1f s, %d map frame(s) drawn meanwhile", waitedMs / 1000.0, frames)
    }

    /**
     * The dot at [p] read from the screen until a read [shows] what is asked, for at most [timeoutMs]:
     * that read, else the last one (null without a map or a screenshot). The caller judges the result
     * with the same condition; this only waits for the frame that draws it.
     *
     * The puck's new look (old or live again) is in MapLibre's source at once, but it is on the screen
     * only once MapLibre has drawn a frame of it, and on the CI emulator a frame takes seconds, or
     * stays under way for longer than the map's rest wait (E2eUi.settle gives up after 20 s). A single
     * read made right after that wait showed the frame before (job 151804482376: 317 blue px where the
     * old dot was already in the source, and the screenshot a moment later showed it grey).
     */
    fun readUntil(frames: MapFrames, p: LngLat, timeoutMs: Long = SHOW_WAIT_MS, shows: (Result) -> Boolean): Reading? {
        val start = SystemClock.uptimeMillis()
        val drawnBefore = frames.frames.get()
        var last: Pair<PointF, Result>? = null
        Device.waitFor(timeoutMs, POLL_MS) {
            val r = read(frames, p)
            if (r != null) last = r
            r != null && shows(r.second)
        }
        val got = last ?: return null
        return Reading(got.first, got.second, SystemClock.uptimeMillis() - start, frames.frames.get() - drawnBefore)
    }
}
