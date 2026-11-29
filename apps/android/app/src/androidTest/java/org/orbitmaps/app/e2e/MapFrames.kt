package org.orbitmaps.app.e2e

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import org.maplibre.android.maps.MapView
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Counts the frames MapLibre renders, through the map's own
 * did-finish-rendering-frame callback. dumpsys gfxinfo does not see these: the
 * map draws into its own surface, outside the app's view hierarchy.
 */
class MapFrames private constructor(val view: MapView) {
    val frames = AtomicInteger()
    val styleLoads = AtomicInteger()
    val errors: MutableList<String> = CopyOnWriteArrayList()
    private val lastFrameAt = AtomicLong(0)

    private fun attach() {
        view.addOnDidFinishRenderingFrameListener(
            MapView.OnDidFinishRenderingFrameListener { _, _, _ ->
                frames.incrementAndGet()
                lastFrameAt.set(System.nanoTime())
            },
        )
        view.addOnDidFinishLoadingStyleListener { styleLoads.incrementAndGet() }
        view.addOnDidFailLoadingMapListener { msg -> errors.add("map failed to load: $msg") }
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

    /** Waits until no frame has been rendered for [quietMs]; false on timeout. */
    fun waitUntilIdle(quietMs: Long = 2_000, timeoutMs: Long = 30_000): Boolean =
        Device.waitFor(timeoutMs, 100) { frames.get() > 0 && quietMs() >= quietMs }

    /** Frames rendered while [block] runs. */
    fun count(block: () -> Unit): Int {
        val before = frames.get()
        block()
        return frames.get() - before
    }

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
