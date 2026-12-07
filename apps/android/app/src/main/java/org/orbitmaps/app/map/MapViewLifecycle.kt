package org.orbitmaps.app.map

import androidx.lifecycle.Lifecycle

/**
 * Drives MapLibre's MapView from the activity lifecycle, and the [gate] with
 * it. Each MapView call is made once and in order (start, resume, pause,
 * stop, destroy), whatever the order of the events it is given: a lifecycle
 * observer added late catches up, the composition can be disposed before or
 * after ON_DESTROY, and [destroy] stops a map that is still running first.
 *
 * MapView.onStop pauses MapLibre's render thread: with it the map cannot draw
 * a frame. The gate closes just before it, so a change made while the map is
 * stopping (a camera-idle callback, a coroutine still running in the
 * composition) waits for the next start instead of reaching MapLibre; it
 * opens just after MapView.onStart, so what waited lands on a live map.
 *
 * With [applyBeforeStart] (the car screen's map) the gate opens just before
 * MapView.onStart instead: what waited (a style without the online map after
 * Private mode was turned on in the background) is in place before MapLibre
 * renders or fetches anything again, so the old style is not drawn for a
 * frame and asks for no tiles.
 */
class MapViewLifecycle(private val view: Target, val gate: MapGate = MapGate(), private val applyBeforeStart: Boolean = false) {
    /** The MapView calls (an interface so the order can be tested without a device). */
    interface Target {
        fun onStart()
        fun onResume()
        fun onPause()
        fun onStop()
        fun onDestroy()
        fun onLowMemory()
    }

    private var started = false
    private var resumed = false

    var destroyed = false
        private set

    fun handle(event: Lifecycle.Event) {
        when (event) {
            Lifecycle.Event.ON_START -> start()
            Lifecycle.Event.ON_RESUME -> resume()
            Lifecycle.Event.ON_PAUSE -> pause()
            Lifecycle.Event.ON_STOP -> stop()
            Lifecycle.Event.ON_DESTROY -> destroy()
            else -> Unit
        }
    }

    private fun start() {
        if (destroyed || started) return
        started = true
        if (applyBeforeStart) {
            gate.open()
            view.onStart()
        } else {
            view.onStart()
            gate.open()
        }
    }

    private fun resume() {
        start()
        if (destroyed || resumed) return
        resumed = true
        view.onResume()
        gate.resumed = true
    }

    private fun pause() {
        if (!resumed) return
        resumed = false
        gate.resumed = false
        view.onPause()
    }

    /** Stopped (also when the composition leaves while the activity still runs). */
    fun stop() {
        pause()
        if (!started) return
        started = false
        gate.close()
        view.onStop()
    }

    fun destroy() {
        if (destroyed) return
        stop()
        destroyed = true
        gate.clear()
        view.onDestroy()
    }

    /** The system is short of memory: MapLibre drops its caches. */
    fun lowMemory() {
        if (!destroyed) view.onLowMemory()
    }

    companion object {
        // ComponentCallbacks2 levels (the constants are deprecated from API 34, the values stay).
        private const val TRIM_MEMORY_RUNNING_CRITICAL = 15
        private const val TRIM_MEMORY_MODERATE = 60

        /**
         * onTrimMemory levels at which the map gives its caches back: the
         * system is critically low while the app runs, or the app is in the
         * background and next in line to be killed. Not on UI_HIDDEN alone:
         * coming back would then reload every tile on screen.
         */
        fun releasesMemory(level: Int): Boolean =
            level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_MODERATE
    }
}
