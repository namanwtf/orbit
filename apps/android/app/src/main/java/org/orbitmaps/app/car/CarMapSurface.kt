package org.orbitmaps.app.car

import android.app.Presentation
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.view.ViewGroup
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.lifecycle.Lifecycle
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.map.Basemap
import org.orbitmaps.app.map.MapController
import org.orbitmaps.app.map.TurnArrowDrawer
import org.orbitmaps.app.map.TurnArrowPlan
import org.orbitmaps.app.map.MapGate
import org.orbitmaps.app.map.MapPuck
import org.orbitmaps.app.map.MapTheme
import org.orbitmaps.app.map.MapViewLifecycle
import org.orbitmaps.app.nav.RouteInfo
import kotlin.math.ln

/** What the car map shows. Kept by [CarMapSurface] and drawn whenever the surface (and the style) is ready. */
data class CarScene(
    val routes: List<RouteInfo> = emptyList(),
    val selected: Int = 0,
    val destination: LngLat? = null,
    val puck: MapPuck? = null,
    /** Follow this pose; null leaves the camera where it is (panning, or nothing to follow yet). */
    val pose: CarCamera.Pose? = null,
    /** Fit these points in the free part of the surface (the route overview); wins over [pose]. */
    val fit: List<LngLat>? = null,
    /** Bumped to re-run [fit]/[pose] when nothing else changed (the host's visible area moved). */
    val serial: Int = 0,
    /** The trip's turn arrows (map/TurnArrows) and the maneuver whose arrow shows (-1: none). */
    val arrowPlan: TurnArrowPlan? = null,
    val arrowAt: Int = -1,
    val arrowFrom: Double = -1.0,
)

/** The style to draw: the phone's own (map/OrbitStyle, the downloaded regions, the bundled world map). */
data class CarStyle(val theme: MapTheme, val basemap: Basemap, val glyphsUrl: String)

/**
 * Draws the phone's MapLibre map onto the car's surface: the host hands over a [android.view.Surface]
 * ([SurfaceCallback]), a virtual display is bound to it and a [Presentation] on that display holds a
 * [MapView]. The map is the same [MapController], style and offline packs as the phone's; nothing is
 * fetched for the car that the phone would not fetch.
 *
 * The map is driven from the session's lifecycle ([MapViewLifecycle]): while the car screen is not in
 * front, the map is stopped and draws nothing. Everything runs on the main thread (the host calls the
 * surface callbacks there).
 */
class CarMapSurface(private val car: CarContext) : SurfaceCallback {
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var driver: MapViewLifecycle? = null
    private var controller: MapController? = null
    private var arrows: TurnArrowDrawer? = null
    private var width = 0
    private var height = 0
    private var visible: Rect? = null

    private var style: CarStyle? = null
    private var appliedStyle: CarStyle? = null
    private var scene = CarScene()
    private var appliedScene: CarScene? = null
    private var appliedCamera: Triple<Any?, CarCamera.Insets, Boolean>? = null
    private var lowerCar = false
    private var started = false

    /** Called when a pinch or drag moved the camera (the driver is looking around). */
    var onUserMoved: (() -> Unit)? = null

    /** Whether the host's pan mode is on: drags and pinches then move the map. */
    var panning = false

    val hasSurface: Boolean get() = display != null

    /** The style last given to the map (null before the first). */
    val currentStyle: CarStyle? get() = style

    fun setStyle(style: CarStyle) {
        this.style = style
        applyStyle()
    }

    fun setScene(next: CarScene, lowerCar: Boolean) {
        scene = next
        this.lowerCar = lowerCar
        applyScene()
    }

    /** The session went to the foreground or background: run or stop the map. */
    fun setStarted(on: Boolean) {
        started = on
        driver?.handle(if (on) Lifecycle.Event.ON_RESUME else Lifecycle.Event.ON_STOP)
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        release()
        val surface = surfaceContainer.surface ?: return
        width = surfaceContainer.width
        height = surfaceContainer.height
        val dpi = surfaceContainer.dpi.takeIf { it > 0 } ?: 160
        val manager = car.getSystemService(DisplayManager::class.java) ?: return
        val virtual = runCatching {
            manager.createVirtualDisplay(
                "orbit-car-map", width, height, dpi, surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION,
            )
        }.getOrNull() ?: return
        display = virtual
        val shown = Presentation(car, virtual.display)
        presentation = shown
        // A TextureView: a SurfaceView inside a presentation window does not composite onto the virtual display.
        val options = MapLibreMapOptions.createFromAttributes(shown.context)
            .textureMode(true)
            .attributionEnabled(false)
            .logoEnabled(false)
            .compassEnabled(false)
        val view = MapView(shown.context, options).apply { onCreate(null) }
        shown.setContentView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        shown.show()
        val lifecycle = MapViewLifecycle(
            object : MapViewLifecycle.Target {
                override fun onStart() = view.onStart()
                override fun onResume() = view.onResume()
                override fun onPause() = view.onPause()
                override fun onStop() = view.onStop()
                override fun onDestroy() = view.onDestroy()
                override fun onLowMemory() = view.onLowMemory()
            },
            // A style change that waited while the car screen was in the background (Private mode) lands
            // before the map renders or fetches again ([CarEnv.onStart]).
            applyBeforeStart = true,
        )
        driver = lifecycle
        lifecycle.handle(Lifecycle.Event.ON_START)
        if (started) lifecycle.handle(Lifecycle.Event.ON_RESUME)
        view.getMapAsync { map ->
            if (lifecycle.destroyed) return@getMapAsync
            val c = MapController(shown.context, view, map, lifecycle.gate)
            c.setMaxFps(30)
            controller = c
            arrows = TurnArrowDrawer(c)
            appliedStyle = null
            appliedScene = null
            appliedCamera = null
            applyStyle()
            applyScene()
        }
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) = release()

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        visible = Rect(visibleArea)
        appliedScene = null
        appliedCamera = null
        applyScene()
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        if (!panning) return
        onUserMoved?.invoke()
        controller?.update(MapGate.CAMERA) { it.scrollBy(distanceX, distanceY, 0L) }
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        if (!panning || scaleFactor <= 0f) return
        onUserMoved?.invoke()
        val delta = ln(scaleFactor.toDouble()) / ln(2.0)
        controller?.update(MapGate.CAMERA) { it.moveCamera(CameraUpdateFactory.zoomBy(delta, android.graphics.Point(focusX.toInt(), focusY.toInt()))) }
    }

    private fun applyStyle() {
        val c = controller ?: return
        val s = style ?: return
        if (s == appliedStyle) return
        appliedStyle = s
        c.setStyle(s.theme, s.basemap, s.glyphsUrl)
    }

    private fun applyScene() {
        val c = controller ?: return
        val s = scene
        if (s == appliedScene) return
        val before = appliedScene
        appliedScene = s
        if (before == null || before.routes !== s.routes || before.selected != s.selected) c.setRoutes(s.routes, s.selected)
        if (before == null || before.destination != s.destination) c.setDestination(s.destination)
        if (before == null || before.puck != s.puck) c.setPuck(s.puck)
        // Drawn at once on the car screen: new data only when the next turn changes.
        if (before == null || before.arrowPlan !== s.arrowPlan || before.arrowAt != s.arrowAt || before.arrowFrom != s.arrowFrom) {
            arrows?.place(s.arrowPlan, s.arrowAt, s.arrowFrom)
        }
        val insets = insets()
        val fit = s.fit
        val pose = s.pose
        // The camera moves only when what it follows changed: a puck update must not re-fit a route overview
        // the driver is looking at, nor undo a pan.
        val camera = Triple(fit ?: pose, insets, lowerCar)
        if (camera == appliedCamera) return
        appliedCamera = camera
        when {
            fit != null && fit.isNotEmpty() ->
                c.fit(fit, intArrayOf(insets.left + FIT_MARGIN_PX, insets.top + FIT_MARGIN_PX, insets.right + FIT_MARGIN_PX, insets.bottom + FIT_MARGIN_PX), 600)
            pose != null && !panning -> c.update(MapGate.CAMERA) { map ->
                val next = CameraPosition.Builder()
                    .target(LatLng(pose.center.lat, pose.center.lon))
                    .bearing(pose.bearing)
                    .zoom(pose.zoom)
                    .tilt(pose.tilt)
                    .padding(insets.left.toDouble(), insets.top.toDouble(), insets.right.toDouble(), insets.bottom.toDouble())
                    .build()
                map.easeCamera(CameraUpdateFactory.newCameraPosition(next), FOLLOW_MS, false)
            }
        }
    }

    private fun insets(): CarCamera.Insets {
        val v = visible ?: return CarCamera.Insets(0, 0, 0, 0)
        return CarCamera.insets(v.left, v.top, v.right, v.bottom, width, height, lowerCar)
    }

    /** Stop and free the map, the presentation and the virtual display (the surface is going away, or the session ends). */
    fun release() {
        controller = null
        arrows = null
        appliedStyle = null
        appliedScene = null
        appliedCamera = null
        driver?.destroy()
        driver = null
        runCatching { presentation?.dismiss() }
        presentation = null
        display?.release()
        display = null
    }

    private companion object {
        const val FIT_MARGIN_PX = 48
        const val FOLLOW_MS = 1000
    }
}
