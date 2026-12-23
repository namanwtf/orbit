package org.orbitmaps.app.map

/**
 * Holds back changes to the map while the screen is not started (below
 * Lifecycle STARTED: the app is in the background or the screen is off).
 *
 * Every MapController mutation (a GeoJSON source, a layer's visibility or
 * gradient, a style, a camera move) goes through [submit] under a key. While
 * the gate is open it runs at once. While it is closed only the latest change
 * per key is kept (a puck that moved ten times in the background is one
 * update), and [open] applies them in the order they were last submitted.
 * Nothing touches MapLibre in the background, so nothing there can ask for a
 * frame, and coming back costs one update per key instead of a replay.
 *
 * [resumed] is the stricter state the gate's owner also tracks (between
 * ON_RESUME and ON_PAUSE): reads that force MapLibre to render a frame, such
 * as a snapshot for the frosted panels, are only worth it then.
 *
 * Plain Kotlin, main thread only (like the map itself); see MapViewLifecycle
 * for who opens and closes it.
 */
class MapGate {
    private val pending = LinkedHashMap<String, () -> Unit>()

    /** True between ON_START and ON_STOP: changes apply at once. */
    var isOpen: Boolean = false
        private set

    /** True between ON_RESUME and ON_PAUSE. */
    var resumed: Boolean = false
        internal set

    /** Keys with a change waiting for [open], oldest first. */
    val pendingKeys: List<String> get() = pending.keys.toList()

    /** Apply [change] now, or keep it (replacing an older one under [key]) until [open]. */
    fun submit(key: String, change: () -> Unit) {
        pending.remove(key)
        if (isOpen) change() else pending[key] = change
    }

    /** Started: apply what waited, in submission order. A change that submits another applies it at once. */
    fun open() {
        if (isOpen) return
        isOpen = true
        while (pending.isNotEmpty()) {
            val key = pending.keys.first()
            val change = pending.remove(key) ?: continue
            change()
            if (!isOpen) return // closed again from inside a change
        }
    }

    /** Stopped: from now on changes wait. */
    fun close() {
        isOpen = false
        resumed = false
    }

    /** Destroyed: drop what waited; nothing will apply it. */
    fun clear() {
        close()
        pending.clear()
    }

    companion object {
        const val STYLE = "style"

        /** The view's tile sources changed: re-pointed in place (MapController.restack). */
        const val SOURCES = "sources"
        const val CAMERA = "camera"
        const val NAVIGATION_POIS = "navigation-pois"

        /** 3D buildings on or off (MapController.setBuildings3d). */
        const val BUILDINGS = "buildings"

        /** Bridge shadows on or off (MapController.setFlyoverShadows). */
        const val FLYOVERS = "flyovers"

        /** The country borders' view (MapController.setBorders). */
        const val BORDERS = "borders"

        /** The route's speed colours on its whole line (MapController.setRoutes). */
        const val ROUTE_GRADIENT = "route-gradient"

        /** Where the driven part ends and the see-through route starts, under the car (MapController.setTrail). */
        const val ROUTE_AHEAD = "route-ahead"

        /** The route's one colour while navigating (map/RouteInk), after the trip's route changes travel mode. */
        const val ROUTE_INK = "route-ink"
        const val TRANSIT = "transit"

        /** The route's ribbon on a flyover's deck (MapController.applyRibbon). */
        const val RIBBON = "ribbon"

        /** The follow car dimmed while it passes under an overhead flyover deck (MapController, map/CarUnderDeck). */
        const val PUCK_FADE = "puck-fade"
        fun source(id: String) = "source:$id"
    }
}
