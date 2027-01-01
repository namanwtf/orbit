package org.orbitmaps.app.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.gestures.RotateGestureDetector
import org.maplibre.android.gestures.ShoveGestureDetector
import org.maplibre.android.gestures.StandardScaleGestureDetector
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point as GeoPoint
import org.maplibre.geojson.Polygon
import org.orbitmaps.app.Place
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.lanes.LaneGeoJson
import org.orbitmaps.app.nav.CameraPose
import org.orbitmaps.app.nav.CarPuckLook
import org.orbitmaps.app.nav.PoseSmoother
import org.orbitmaps.app.nav.RouteInfo
import java.util.Locale

/** What the user did with a map gesture ([FollowGestures]): dragged the map, or zoomed/tilted/rotated it in place. */
enum class MapGesture {
    /** A drag (one finger, or two that travelled together): in navigation, leave follow for free look. */
    PAN,

    /** A pinch-zoom, two-finger tilt or rotate while following: it turns about the car, so keep following. */
    ZOOM_TILT,
}

/**
 * The single owner of the MapLibre map: style (theme + pack), runtime data
 * (route, alternates, destination, puck, road features) and the camera.
 * Data is kept here and re-applied after a style switch. Nothing animates
 * unless something changed: MapLibre renders on demand, and while navigating
 * the camera eases once per location fix.
 *
 * Navigation map mode ([setNavigationPois]): while navigating, the style's
 * minor point-of-interest layers are hidden by a layout change (never a
 * style reload) and shown again afterwards; a style loaded meanwhile (a theme
 * switch at sunset) comes up in the same mode. The same switch turns on the
 * driving version of the map ([DrivingMap]: fewer labels, grey roads, softer
 * buildings) and draws the route in its one colour ([RouteInk]), with the
 * preview's expected-speed colours kept as a band down its middle.
 *
 * 3D buildings ([setBuildings3d], [Buildings]): the primary source's
 * extruded buildings or its flat footprints, one of the two visible, by a
 * layout change on those two layers (never a style reload); off in battery
 * saver. A style loaded or re-stacked meanwhile comes up the same way.
 * The bridge shadow ([setFlyoverShadows], [Flyovers]) works the same way,
 * on one layer: drawn unless battery saver is on. So do the country borders
 * ([setBorders], [Borders]): the chosen view's border layers, on every source.
 *
 * Tile sources ([setStyle], [MapStacking]): the map draws a stack of vector
 * sources chosen for the view's real bounds (the world base, the online map
 * where allowed and needed, every downloaded region in view), with one full
 * layer set on the best source and lighter sets on the others ([OrbitStyle]).
 * Only a theme or glyph change reloads the style; a new stack (the camera
 * crossed a region's edge or zoom 5, a region was installed, Private mode)
 * is applied in place ([StylePlan]): sources and layers are added and
 * removed, the camera, route, puck and other layers stay, so nothing
 * flashes. The stack is decided when the camera comes to rest, and at most
 * every [RESTACK_MS] while it moves (the navigation camera eases from fix to
 * fix and may not rest for a whole trip); it is applied only when it changed.
 *
 * Background: every change to MapLibre goes through [gate]. While the screen
 * is stopped the data is still recorded here, but nothing is sent to the map
 * (no source update, layer flip, style load or camera move that could ask for
 * a frame); the latest change per source, layer and camera is applied when
 * the screen starts again. Snapshots are refused unless the screen is resumed.
 *
 * Debug builds log each change as it reaches MapLibre ([MapTrace], under the
 * gate's key), so a frame drawn while nothing should change can be traced.
 */
class MapController(
    private val context: Context,
    val view: MapView,
    private val map: MapLibreMap,
    private val gate: MapGate,
) {
    /** Theme and glyph URL of the loaded style: a change is a reload. */
    private var styleKey: String? = null
    private var style: Style? = null
    private var theme = MapTheme.NIGHT

    /** The map style ([MapLook]) of the loaded style; Auto draws the theme's own colours. */
    private var look: MapLook = MapLooks.AUTO
    private var glyphs = OrbitStyle.BUNDLED_GLYPHS
    private val templates = HashMap<MapTheme, JSONObject>()
    private var inputs = MapInputs.NONE

    /** The stack the view needs (decided), and the composition the live style holds (applied). */
    private var wanted: MapStack? = null
    private var applied: OrbitStyle.Composed? = null
    private var cameraKnown = false
    private var lastRestack = 0L

    /** When the gliding follow camera last moved the map ([followFrame]); 0 for never. */
    private var lastFollowFrame = 0L

    /** When the camera-idle work last ran in full ([cameraIdle]). */
    private var lastIdleWork = 0L
    private var idleWorkPending = false
    private val idleWork = Runnable {
        idleWorkPending = false
        // Not once the screen has stopped or the map is gone (the gate is closed then).
        if (gate.isOpen) cameraIdle()
    }
    private val data = HashMap<String, String>()

    /** The selected route's line gradient ([routeGradient]), given to the whole line's layers ([OrbitStyle.GRADIENT_IDS]). */
    private var gradient: Expression? = null

    /** What [gradient] was built from (the selected route's colour stops): the same route sets it once. */
    private var gradientOf: Any? = null
    private var maxFps = 0
    private var pois = NavigationPois.EMPTY
    private var navigationPois = false

    /** The selected route is a car or two-wheeler route: drawn in the one route colour while navigating ([RouteInk]). */
    private var routeMotorised = true

    /** 3D buildings shown ([Buildings.shown]); the exported style starts with them on. */
    private var buildings3d = true

    /** The browse camera's lean with the zoom, or flat, for the 3D map switch ([setBrowseTilt], [Map3d]). */
    private val lean = BrowseTilt()
    private var leanAnimated = true

    /** Bridge shadows shown ([Flyovers.shown]); the exported style starts with them on. */
    private var flyoverShadows = true

    /** The country borders drawn ([Borders]): the setting as it is now, so the first style already has it. */
    private var borders: BorderView = BorderPrefs.get(context).view.value

    /** The route being driven, cut into cells (map/RouteTrail), its line, and what its layers should show ([setTrail]). */
    private var trail = RouteTrail.EMPTY
    private var trailLine: List<LngLat>? = null
    private var trailPlan = TrailPlan(RouteTrail.EMPTY)
    private val trailApplied = TrailLayers.Applied()

    /** The car's progress at the last fix ([trailFix]), NaN before one. */
    private var trailFixAlong = Double.NaN

    /** The on-map puck car's layer is dimmed now because it is under an overhead deck ([updateCarFade], map/CarUnderDeck). */
    private var carFaded = false

    /**
     * The visible car is under an overhead deck it is not driving on, so its marker should read as
     * beneath the bridge. While the follow camera tracks, the car is a Compose overlay drawn over the
     * 3D map (ui/MainScreen), not the map-puck layer, so it can never be occluded by a deck: the
     * overlay observes this and dims itself ([setFollowCar], map/CarUnderDeck). False with the 3D
     * buildings off or off every overhead deck.
     */
    private val _carUnderDeck = MutableStateFlow(false)
    val carUnderDeck: StateFlow<Boolean> = _carUnderDeck.asStateFlow()

    /**
     * Where the under-deck scan last ran, so it reruns only once the car has moved ([CAR_FADE_RESCAN_M]);
     * null before any. One gate shared by the map-puck fade ([updateCarFade]) and the follow-car overlay
     * ([setFollowCar]): in any one fix only the path that owns the visible car carries a position, so the
     * gate is advanced by that path alone and the other leaves it be (docs/battery.md).
     */
    private var carFadeScanAt: LngLat? = null

    /** The driven route's bridges and the ribbon found on their decks (map/RouteRibbon), and its line's distances. */
    private var ribbon = RouteRibbon.Tracker(emptyList())
    private var trailCum = DoubleArray(0)

    /** The gliding follow camera draws the car along the line ([trailFrame]): fixes do not move the split. */
    private var trailGlides = false

    /** Terrain (hillshade, contour lines) of the regions that have it, and the unit of heights ([Terrain]). */
    private var relief = ReliefStyle.NONE

    /** Whether the applied stack has an online source ([MapStack.online]). */
    private var onlineTiles = false

    /** The applied stack, after every change (online or not from the real view, for the credit line). */
    var onStackChanged: ((MapStack) -> Unit)? = null

    /** The stack the live style draws (null before the first style). */
    val stack: MapStack? get() = applied?.stack
    private var loading = false

    /** A style is loaded and drawing (false before the first one and while a new one loads). */
    val styleReady: Boolean get() = style != null

    /**
     * Called once after each style load with its theme: the panels keep the
     * old theme until then, so a day/night switch lands on the panels and the
     * map together (ui/ThemeHold).
     */
    var onStyleLoaded: ((MapTheme) -> Unit)? = null

    /**
     * Online map only: true from a style load, and while MapLibre draws
     * partial frames (tiles in view still loading), until a full frame or
     * idle (every tile in view loaded or failed), for the "loading online
     * map" indicator. Never true over a downloaded region.
     */
    var onLoadingChanged: ((Boolean) -> Unit)? = null

    /**
     * Called while the user works the map with their fingers ([FollowGestures]),
     * with the kind of gesture and the live zoom. A [MapGesture.PAN] fires once
     * per drag, at its first move and before the map has moved, still on the
     * touch event: the listener lets go of follow and puts the free-look car
     * down where the following car was drawn ([freeLookStart]). A
     * [MapGesture.ZOOM_TILT] fires on each step of a pinch, twist or tilt while
     * following, so the follow can keep the zoom the user set.
     */
    var onUserGesture: ((kind: MapGesture, zoom: Double) -> Unit)? = null

    private val fingers = FollowGestures()

    /** The follow focal fraction ([setFollowFocus]); null while the camera is not following the car. */
    private var followFocusY: Float? = null

    /** MapLibre's own move threshold, restored after a pinch or twist raised it. */
    private var defaultMoveThreshold = 0f
    /**
     * Camera moves the user started with their fingers so far (a drag, pinch, twist, tilt,
     * double-tap or fling, as MapLibre reports them): the route preview stops re-fitting the
     * route once this changes (ui/RoutePreviewFit).
     */
    var userCameraMoves: Int = 0
        private set

    var onCameraChanged: ((bearing: Double, pitch: Double, zoom: Double) -> Unit)? = null

    /**
     * Called after each frame MapLibre drew, while set: the drive screen sets it only while the
     * follow camera comes back to the car (map/FollowHandover), and clears it after. Setting it
     * asks for one frame (through the [gate], so not in the background), so a map that has nothing
     * to redraw still reports where it stands.
     */
    var onFrameDrawn: (() -> Unit)? = null
        set(value) {
            field = value
            if (value != null) gate.submit(FRAME_ASK) { runCatching { map.triggerRepaint() } }
        }
    var onCameraIdle: ((center: LngLat, zoom: Double) -> Unit)? = null
    var onLongPress: ((LngLat) -> Unit)? = null

    /**
     * A single tap on a named map feature (a POI, a place label, a named
     * landuse or building): the resolved [Place] for the most specific one
     * under the finger ([MapFeatureTap]), so the browse map can open its place
     * card the way a search result does. A tap on empty map hits nothing and
     * this does not fire.
     */
    var onPlaceTap: ((Place) -> Unit)? = null

    /**
     * A single tap on one of the alternative route lines of a route preview:
     * the index of that route in the list given to [setRoutes], so the map
     * picks a route as its card below does. Checked before [onPlaceTap], with
     * a generous touch tolerance ([RouteLineTap]); a tap on the selected line
     * or off every line goes on to the place tap.
     */
    var onRouteTap: ((Int) -> Unit)? = null

    /**
     * A single tap on a category pin ([CategoryPinMarkers]): the pin's index in
     * the list drawn and its position. Checked after the route lines and
     * before [onPlaceTap], so a pin over a map POI opens the pin's place.
     */
    var onCategoryPinTap: ((index: Int, at: LngLat) -> Unit)? = null

    /** The lines last given to [setRoutes] and which one is selected, for [onRouteTap]. */
    private var tapLines: List<List<LngLat>> = emptyList()
    private var tapSelected = 0

    init {
        // Before the first style: MapLibre's HTTP client, with the bundled glyph ranges answered locally.
        MapHttp.install(context)
        // MapLibre renders a frame "fully" once every tile in view is loaded (or failed): only a
        // partial frame means tiles are still on their way, so a moving camera over cached tiles
        // (the follow camera while navigating) does not flip the indicator. No extra frames are drawn.
        // The same frames tell the driven part's plan when its filters are drawn (map/TrailPlan):
        // a slot left behind is armed for a cell ahead only then. A counter while nothing waits.
        view.addOnDidFinishRenderingFrameListener(
            MapView.OnDidFinishRenderingFrameListener { fully, _, _ ->
                setLoading(onlineTiles && !fully)
                if (trailPlan.rendered(fully, SystemClock.uptimeMillis())) gate.submit(MapGate.ROUTE_AHEAD) { style?.let(::applyTrail) }
                onFrameDrawn?.invoke()
            },
        )
        view.addOnDidBecomeIdleListener { setLoading(false) }
        // Off the screen for good (the phone's map left, the car screen's display went away): this map
        // no longer asks for glyphs, so it does not keep online glyphs allowed for another map.
        view.addOnAttachStateChangeListener(
            object : android.view.View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: android.view.View) = MapHttp.onlineMaps.set(this@MapController, onlineTiles)
                override fun onViewDetachedFromWindow(v: android.view.View) = MapHttp.onlineMaps.set(this@MapController, false)
            },
        )
        map.uiSettings.apply {
            isCompassEnabled = false
            isLogoEnabled = false
            isAttributionEnabled = false // Orbit draws its own OpenStreetMap credit.
            isRotateVelocityAnimationEnabled = false
            isFlingVelocityAnimationEnabled = true
        }
        map.setMaxPitchPreference(60.0)
        listenToFingers()
        map.addOnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) userCameraMoves++
        }
        map.addOnCameraMoveListener {
            val c = map.cameraPosition
            onCameraChanged?.invoke(c.bearing, c.tilt, c.zoom)
            // The on-map car reads as a 3D vehicle or lies flat by the camera (map/CarPuckLook); only
            // rewritten when the look bucket changes, not per frame.
            refreshCarLook()
            // Not per frame: at most every RESTACK_MS, and a change only when the decision changed.
            val now = SystemClock.uptimeMillis()
            if (cameraKnown && now - lastRestack >= RESTACK_MS) {
                lastRestack = now
                restack()
            }
        }
        map.addOnCameraIdleListener {
            val c = map.cameraPosition
            onCameraChanged?.invoke(c.bearing, c.tilt, c.zoom)
            refreshCarLook()
            // Every frame of the gliding follow camera ends in an idle: the work runs at most once
            // every FOLLOW_IDLE_MS meanwhile, and once more after the last frame.
            val now = SystemClock.uptimeMillis()
            if (now - lastFollowFrame < FOLLOW_IDLE_MS && now - lastIdleWork < FOLLOW_IDLE_MS) {
                if (!idleWorkPending) {
                    idleWorkPending = true
                    view.postDelayed(idleWork, FOLLOW_IDLE_MS)
                }
                return@addOnCameraIdleListener
            }
            cameraIdle()
        }
        map.addOnMapLongClickListener { p ->
            onLongPress?.invoke(LngLat(p.longitude, p.latitude))
            onLongPress != null
        }
        // A single confirmed tap (MapLibre fires this after the double-tap timeout, so
        // double-tap-to-zoom is untouched): open the card for a named feature under the
        // finger, and leave an empty-map tap alone. Long-press still drops a pin above.
        map.addOnMapClickListener { p -> handleTap(p) }
    }

    /**
     * Query the rendered POI, place-label, landuse and building layers in a
     * small box around the tap and, if a named feature is there, open its place
     * card ([MapFeatureTap] picks the most specific). Returns whether a card was
     * opened, so an empty-map tap is not consumed. Only when [onPlaceTap] is
     * set (the browse map; MainScreen leaves it unset or ignores it while
     * navigating).
     */
    private fun handleTap(p: LatLng): Boolean {
        if (handleRouteTap(p)) return true
        val pinTap = onCategoryPinTap
        val tap = onPlaceTap
        if (tap == null && pinTap == null) return false
        val s = style ?: return false
        val screen: PointF = runCatching { map.projection.toScreenLocation(LatLng(p.latitude, p.longitude)) }.getOrNull() ?: return false
        val slop = (TAP_SLOP_DP * density(context)).toFloat()
        val box = RectF(screen.x - slop, screen.y - slop, screen.x + slop, screen.y + slop)
        if (pinTap != null && data[CategoryPinMarkers.SOURCE].let { it != null && it != CategoryPinMarkers.EMPTY }) {
            CategoryPinMarkers.hit(map, s, box)?.let { (i, at) ->
                pinTap(i, at)
                return true
            }
        }
        if (tap == null) return false
        val hits = ArrayList<MapFeatureTap.Tapped>()
        for ((group, ids) in layerGroups(s)) {
            if (ids.isEmpty()) continue
            val features = runCatching { map.queryRenderedFeatures(box, *ids.toTypedArray()) }.getOrDefault(emptyList())
            for (f in features) tapped(group, f)?.let(hits::add)
        }
        val place = MapFeatureTap.resolve(hits, LngLat(p.longitude, p.latitude)) ?: return false
        tap(place)
        return true
    }

    /**
     * A tap on an alternative route line (route preview, [onRouteTap] set and
     * more than one route shown): select that route and consume the tap, so
     * it wins over a place under the same finger. The lines are projected to
     * the screen only on a tap; nothing runs per frame.
     */
    private fun handleRouteTap(p: LatLng): Boolean {
        val pick = onRouteTap ?: return false
        val lines = tapLines
        if (lines.size < 2) return false
        val proj = map.projection
        val screen: PointF = runCatching { proj.toScreenLocation(p) }.getOrNull() ?: return false
        val projected = lines.map { line ->
            val out = FloatArray(line.size * 2)
            line.forEachIndexed { k, q ->
                val at = proj.toScreenLocation(LatLng(q.lat, q.lon))
                out[2 * k] = at.x
                out[2 * k + 1] = at.y
            }
            out
        }
        val tolerance = RouteLineTap.TOLERANCE_DP * density(context)
        val hit = RouteLineTap.pick(projected, tapSelected, screen.x, screen.y, tolerance.toFloat()) ?: return false
        if (hit == tapSelected) return false
        pick(hit)
        return true
    }

    /** The present style layer ids grouped by what they draw, so each group is queried on its own (most specific first). */
    private fun layerGroups(s: Style): List<Pair<MapFeatureTap.Group, List<String>>> {
        val byGroup = HashMap<MapFeatureTap.Group, MutableList<String>>()
        for (layer in runCatching { s.layers }.getOrDefault(emptyList())) {
            val id = layer.id
            // Edge sources name their layers "<source>/<template id>"; the primary source uses the template id itself.
            val base = id.substringAfterLast('/')
            val group = TAP_GROUP_OF_BASE[base] ?: continue
            byGroup.getOrPut(group) { ArrayList() }.add(id)
        }
        return MapFeatureTap.Group.entries.map { it to (byGroup[it] ?: emptyList()) }
    }

    private fun tapped(group: MapFeatureTap.Group, f: Feature): MapFeatureTap.Tapped? {
        val geometry = geometryOf(f) ?: return null
        val props = HashMap<String, String?>()
        for (key in TAP_PROP_KEYS) if (f.hasProperty(key)) props[key] = runCatching { f.getStringProperty(key) }.getOrNull()
        return MapFeatureTap.Tapped(group, props, geometry)
    }

    /** The feature's geometry as the resolver needs it: a point, or the outer ring/line of an area. */
    private fun geometryOf(f: Feature): MapFeatureTap.Geometry? = when (val g = f.geometry()) {
        is GeoPoint -> MapFeatureTap.Geometry.At(LngLat(g.longitude(), g.latitude()))
        is Polygon -> ring(g.coordinates().firstOrNull())
        is MultiPolygon -> ring(g.coordinates().firstOrNull()?.firstOrNull())
        is LineString -> ring(g.coordinates())
        is MultiLineString -> ring(g.coordinates().firstOrNull())
        else -> null
    }

    private fun ring(points: List<GeoPoint>?): MapFeatureTap.Geometry? =
        points?.takeIf { it.isNotEmpty() }?.let { pts -> MapFeatureTap.Geometry.Area(pts.map { LngLat(it.longitude(), it.latitude()) }) }

    /**
     * Fingers on the map ([FollowGestures]): the raw touch stream (seen before
     * MapLibre's detectors, never consumed) counts the fingers and raises the
     * move threshold for a pinch or twist while following; MapLibre's move
     * callbacks report a drag the moment it begins; its scale, rotate and tilt
     * callbacks report a zoom, twist or tilt while following.
     */
    private fun listenToFingers() {
        val moves = map.gesturesManager.moveGestureDetector
        defaultMoveThreshold = moves.moveThreshold
        fun apply(t: FollowGestures.Threshold) {
            moves.moveThreshold = when (t) {
                FollowGestures.Threshold.DEFAULT -> defaultMoveThreshold
                FollowGestures.Threshold.MULTI_FINGER -> FollowGestures.MULTI_FINGER_MOVE_DP * density(context)
            }
        }
        view.setOnTouchListener { _, e ->
            fingers.onTouch(e.actionMasked, e.pointerCount, following = followFocusY != null)?.let(::apply)
            false
        }
        map.addOnMoveListener(
            object : MapLibreMap.OnMoveListener {
                override fun onMoveBegin(detector: MoveGestureDetector) {
                    if (!fingers.onMoveBegin(detector.pointersCount, following = followFocusY != null)) {
                        apply(fingers.threshold)
                        return
                    }
                    // A drag: the follow is over before the map has moved a pixel.
                    freeLookStart = followFocusY?.let(::onFocus)
                    setFollowFocus(null)
                    onUserGesture?.invoke(MapGesture.PAN, map.cameraPosition.zoom)
                }

                override fun onMove(detector: MoveGestureDetector) {
                    if (fingers.interruptPending) {
                        fingers.interrupted()
                        detector.interrupt()
                    }
                }

                override fun onMoveEnd(detector: MoveGestureDetector) = Unit
            },
        )
        fun inPlace() {
            if (followFocusY != null) onUserGesture?.invoke(MapGesture.ZOOM_TILT, map.cameraPosition.zoom)
        }
        map.addOnScaleListener(
            object : MapLibreMap.OnScaleListener {
                override fun onScaleBegin(detector: StandardScaleGestureDetector) = Unit
                override fun onScale(detector: StandardScaleGestureDetector) = inPlace()
                override fun onScaleEnd(detector: StandardScaleGestureDetector) = inPlace()
            },
        )
        map.addOnRotateListener(
            object : MapLibreMap.OnRotateListener {
                override fun onRotateBegin(detector: RotateGestureDetector) = Unit
                override fun onRotate(detector: RotateGestureDetector) = inPlace()
                override fun onRotateEnd(detector: RotateGestureDetector) = Unit
            },
        )
        map.addOnShoveListener(
            object : MapLibreMap.OnShoveListener {
                override fun onShoveBegin(detector: ShoveGestureDetector) = Unit
                override fun onShove(detector: ShoveGestureDetector) = inPlace()
                override fun onShoveEnd(detector: ShoveGestureDetector) = Unit
            },
        )
        view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyFollowFocus() }
    }

    /**
     * While the drive camera follows the car, the car sits at [focalY] of the
     * view height (null: not following). A pinch, twist or double-tap zoom then
     * turns and zooms the map about the car, not about the fingers, so the car
     * stays on its spot on the road through them; and a drag lets go of follow
     * at its first move ([FollowGestures]).
     */
    fun setFollowFocus(focalY: Float?) {
        if (focalY == followFocusY) return
        followFocusY = focalY
        applyFollowFocus()
    }

    private fun applyFollowFocus() {
        val f = followFocusY
        map.uiSettings.focalPoint = if (f == null || view.width <= 0 || view.height <= 0) null else PointF(view.width / 2f, FollowFocus.px(f, view.height).toFloat())
    }

    /**
     * Where on the map the following car was drawn when the latest drag let go
     * of follow (the ground under the follow focal point at that instant), or
     * null when that drag did not end a follow. Read in [onUserGesture]'s
     * [MapGesture.PAN]: the free-look car goes down exactly there.
     */
    var freeLookStart: LngLat? = null
        private set

    /** The ground under the follow focal point [focalY] (the following car's spot on screen); null while the view has no size. */
    fun groundAtFocus(focalY: Float): LngLat? = onFocus(focalY)

    /** The ground under the follow focal point [focalY] (the following car's spot on screen). */
    private fun onFocus(focalY: Float): LngLat? {
        if (view.width <= 0 || view.height <= 0) return null
        val p = runCatching { map.projection.fromScreenLocation(PointF(view.width / 2f, FollowFocus.px(focalY, view.height).toFloat())) }.getOrNull() ?: return null
        return LngLat(p.longitude, p.latitude)
    }

    fun setMaxFps(fps: Int) {
        if (fps == maxFps) return
        maxFps = fps
        MapTrace.record("fps") { "$fps" }
        view.setMaximumFps(fps)
    }

    /** [change] through the [gate] under [key], logged ([MapTrace]) when it reaches MapLibre. */
    private inline fun submit(key: String, crossinline detail: () -> String, crossinline change: () -> Unit) =
        gate.submit(key) {
            MapTrace.record(key) { detail() }
            change()
        }

    private fun setLoading(on: Boolean) {
        if (on == loading) return
        loading = on
        onLoadingChanged?.invoke(on)
    }

    /**
     * The theme, what the map may draw from ([Basemap.inputs]) and the glyph
     * setting. A new theme or glyph URL reloads the style; anything else (a
     * region installed or removed, Private mode, the region under the
     * camera) only re-decides the stack, applied in place when it changed.
     * Waits for the screen to start. Returns whether a new style is loading:
     * only then does [onStyleLoaded] report back; otherwise the style the map
     * has (or is loading) stays.
     */
    fun setStyle(theme: MapTheme, basemap: Basemap, glyphsUrl: String, look: MapLook = MapLooks.AUTO): Boolean {
        inputs = basemap.inputs
        val g = OrbitStyle.glyphs(inputs.onlineTiles, glyphsUrl)
        // A recoloured look is part of the key; Auto and the two classics draw the same style (no reload between them).
        val key = "${theme.id}|$g" + look.styleKey.let { if (it.isEmpty()) "" else "|$it" }
        if (key == styleKey) {
            restack()
            return false
        }
        styleKey = key
        this.theme = theme
        this.look = look
        glyphs = g
        wanted = decide()
        submit(MapGate.STYLE, { "load $key" }) { loadStyle(key) }
        return true
    }

    private fun template(theme: MapTheme): JSONObject = templates.getOrPut(theme) { OrbitStyle.template(context, theme) }

    /** The style for [stack], with the lane view's source and layers ([LaneLayers]). */
    private fun compose(stack: MapStack): OrbitStyle.Composed =
        OrbitStyle.compose(template(theme), theme, stack, glyphs, navigating = navigationPois, buildings3d = buildings3d, flyoverShadows = flyoverShadows, look = look, borders = borders)
            .also { LaneLayers.insert(it.style, theme) }
            .also { Terrain.insert(it.style, theme, relief) }

    /** The stack for the camera's real view (none known before the camera first rests). */
    private fun decide(): MapStack {
        if (!cameraKnown) return MapStacking.decide(null, null, null, inputs)
        val c = map.cameraPosition
        val center = c.target?.let { LngLat(it.longitude, it.latitude) }
        return MapStacking.decide(visibleBox(), center, c.zoom, inputs)
    }

    /** The visible map, tilt and rotation included (null while the view has no size). */
    private fun visibleBox(): Box? {
        if (view.width <= 0 || view.height <= 0) return null
        val b = runCatching { map.projection.visibleRegion.latLngBounds }.getOrNull() ?: return null
        return Box.view(b.longitudeWest, b.latitudeSouth, b.longitudeEast, b.latitudeNorth)
    }

    /** The visible map's bounds, tilt and rotation included (null while the view has no size); across the antimeridian, the world's width. */
    fun visibleBounds(): Box? = visibleBox()

    /** Re-decide the stack; apply it (in place) only when it changed. */
    private fun restack() {
        if (styleKey == null) return
        val next = decide()
        if (next == wanted) return
        wanted = next
        submit(MapGate.SOURCES, { "restack" }) { reconcile() }
    }

    private fun loadStyle(key: String) {
        if (key != styleKey) return
        style = null
        applied = null
        val composed = compose(wanted ?: decide())
        pois = composed.navigationPois
        stackApplied(composed.stack)
        val builder = Style.Builder().fromJson(composed.json)
            .withImage(OrbitStyle.PUCK_ARROW, puckArrow(context))
            .withImage(OrbitStyle.PUCK_DOT, puckDot(context))
            .withImage(OrbitStyle.PUCK_DOT_STALE, puckDotStale(context))
            .withImage(OrbitStyle.PUCK_CAR, puckCar(context))
        // The keep-out boxes' transparent images (map/LabelKeepOut): a few kilobytes in all.
        for ((wide, tall) in LabelKeepOut.IMAGES) builder.withImage(LabelKeepOut.imageName(wide, tall), keepOutImage(wide, tall))
        // The map-puck car is drawn as the flat ground-plane car at every tilt and orbit (nav/CarPuckLook):
        // it lies on the road and turns with its bearing, so it needs no per-camera frame. The old upright
        // chase billboard — the pitch×relative-yaw grid (map/OrbitStyle PUCK_CAR_CHASE_LAYER) — is retired,
        // so those ~192 pre-rendered frames are no longer decoded and scaled into the style at load time.
        // The chase layer stays defined but dormant; if it is ever re-enabled, register its frames here.
        LaneLayers.addTo(builder, context)
        // A world's textures (map/MapWorld), drawn in code, come with the style like the sprites.
        PatternBitmaps.addTo(builder, context, look)
        // The route extras' sprites come with the style: an image added to the loaded style
        // would be one more change to it (and a new symbol layout) right after the load.
        val loadTheme = theme
        RouteExtras.addImages(builder, context, loadTheme)
        TurnArrowLayers.addImages(builder, context, arrowInk())
        SavedPins.addImages(builder, context)
        StopMarkers.addImages(builder, context)
        CategoryPinMarkers.addImages(builder, context)
        ParkedPin.addImages(builder, context)
        map.setStyle(builder) { loaded ->
            if (styleKey != key) return@setStyle
            style = loaded
            applied = composed
            // The signboards' stretchable panels (map/LaneLayers.install): the builder would drop their stretch zones.
            runCatching { LaneLayers.install(loaded, context) }.onFailure { Log.w(TAG, "Signboard panels not added", it) }
            // Chevrons, driven part, line to the destination, pin (map/RouteExtras); their data follows below.
            runCatching { RouteExtras.install(loaded, loadTheme, context) }.onFailure { Log.w(TAG, "Route extras not added", it) }
            // The turn arrow at the next maneuver (map/TurnArrowLayers), over the chevrons on each level.
            val arrowInk = arrowInk().also { arrowPainted = it }
            runCatching { TurnArrowLayers.install(loaded, arrowInk, context) }.onFailure { Log.w(TAG, "Turn arrow not added", it) }
            // Saved-place pins (map/SavedPins); their data follows below like the route extras'.
            runCatching { SavedPins.install(loaded, loadTheme, context) }.onFailure { Log.w(TAG, "Saved pins not added", it) }
            // Numbered stop markers of a multi-stop route (map/StopMarkers); data follows below.
            runCatching { StopMarkers.install(loaded, context) }.onFailure { Log.w(TAG, "Stop markers not added", it) }
            // The picked category chip's places (map/CategoryPinMarkers); data follows below.
            runCatching { CategoryPinMarkers.install(loaded, loadTheme, context) }.onFailure { Log.w(TAG, "Category pins not added", it) }
            // The "Your car" marker (map/ParkedPin).
            runCatching { ParkedPin.install(loaded, loadTheme, context) }.onFailure { Log.w(TAG, "Parked pin not added", it) }
            // The shown recorded/imported track (map/TrackLine); its data follows below too.
            runCatching { TrackLine.install(loaded, loadTheme) }.onFailure { Log.w(TAG, "Track line not added", it) }
            // Every runtime source starts empty in a fresh style: only data is sent again.
            val restored = restoreAfterLoad(data)
            for ((id, json2) in restored) loaded.getSourceAs<GeoJsonSource>(id)?.setGeoJson(json2)
            MapTrace.record("style:loaded") { "$key; data again for ${restored.keys.sorted().joinToString(",").ifEmpty { "no source" }}" }
            // Built for the mode at the time; it may have changed while the style loaded.
            applyPois(loaded)
            applyDriving(loaded, trail = false)
            applyBuildings(loaded)
            applyFlyovers(loaded)
            applyBorders(loaded)
            trailApplied.forget()
            trailPlan.restyled()
            applyTrail(loaded)
            applyGradient(loaded)
            applyCarFade(loaded)
            // The camera may have crossed into another region while it loaded.
            if (wanted != composed.stack) reconcile()
            onStyleLoaded?.invoke(loadTheme)
        }
    }

    /**
     * Bring the live style to [wanted] without a reload: add the new
     * sources, re-point layers (MapLibre has no setter for a layer's source,
     * so a re-pointed layer is removed and added again from its JSON) and
     * remove what is no longer drawn. Anything unexpected falls back to a
     * reload.
     */
    private fun reconcile() {
        val s = style ?: return // still loading: the load catches up when it is done
        val current = applied ?: return
        val target = wanted ?: return
        if (current.stack == target) return
        val next = compose(target)
        val plan = StylePlan.of(current.layers, current.sources, next.layers, next.sources)
        // Online glyphs are let through before an online source is added (and held back once it is gone).
        MapHttp.onlineMaps.set(this, target.online)
        val ok = plan.sourcesAreTiles &&
            runCatching { apply(s, plan) }.onFailure { Log.w(TAG, "In-place source change failed", it) }.getOrDefault(false)
        if (!ok) {
            MapTrace.record("style:reload") { "in-place restack failed" }
            styleKey?.let { loadStyle(it) }
            return
        }
        MapTrace.record("sources:applied") {
            "+${plan.addSources.size} sources -${plan.removeSources.size}, +${plan.addLayers.size} layers -${plan.removeLayers.size}"
        }
        applied = next
        pois = next.navigationPois
        stackApplied(target)
        applyPois(s)
        applyDriving(s, trail = false)
        applyBuildings(s)
        applyFlyovers(s)
        applyBorders(s)
        trailApplied.forget()
        applyTrail(s)
        // A layer the plan re-created starts without it.
        applyGradient(s)
        applyCarFade(s)
    }

    private fun apply(s: Style, plan: StylePlan): Boolean {
        for (id in plan.removeLayers) s.removeLayer(id)
        for (id in plan.removeSources) s.removeSource(id)
        for ((id, json) in plan.addSources) s.addSource(VectorSource(id, json.getString("url")))
        for ((spec, below) in plan.addLayers) {
            val layer = StyleLayers.create(spec) ?: return false
            if (below != null && s.getLayer(below) != null) s.addLayerBelow(layer, below) else s.addLayer(layer)
        }
        return true
    }

    private fun stackApplied(stack: MapStack) {
        val wasOnline = onlineTiles
        onlineTiles = stack.online
        MapHttp.onlineMaps.set(this, stack.online)
        // Online tiles are on their way until a frame renders fully (or the map rests).
        if (stack.online && !wasOnline) setLoading(true)
        if (!stack.online) setLoading(false)
        onStackChanged?.invoke(stack)
    }

    /**
     * Navigation map mode on or off: hide the style's minor point-of-interest
     * layers ([NavigationPois]; fuel, charging and parking stay) or restore
     * them. A no-op when nothing changes.
     */
    fun setNavigationPois(navigating: Boolean) {
        if (navigating == navigationPois) return
        navigationPois = navigating
        // The flip after a trip is a layout change: in the background it waits for the next start.
        submit(MapGate.NAVIGATION_POIS, { if (navigating) "navigation" else "browsing" }) {
            style?.let {
                applyPois(it)
                applyDriving(it)
            }
        }
    }

    /** The turn arrow's colours ([TurnArrowInk]): from the route's colour while navigating (a walking or cycling route's own plain one). */
    private fun arrowInk(): TurnArrowInk {
        val fill = ink()?.fill ?: if (routeMotorised) RouteInk.fill(look, theme) else (org.orbitmaps.app.nav.SpeedRun.PLAIN and 0xFFFFFF).toInt()
        return TurnArrowInk.of(fill, theme)
    }

    /** The colours the turn arrow's layers have now (null: not set since the last style load). */
    private var arrowPainted: TurnArrowInk? = null

    /** The route's colours now: its one colour while navigating, else null (the preview's speed colours). */
    private fun ink(): RouteInk? = if (navigationPois) RouteInk.driving(look, theme, routeMotorised) else null

    /**
     * The driving map ([DrivingMap]) and the route's colours ([RouteInk]) for the navigation map
     * mode: at the start and the end of a trip and after a style change, never per frame. [trail]:
     * repaint the driven part's slots too (a style load or restack does that itself afterwards).
     */
    private fun applyDriving(s: Style, trail: Boolean = true) {
        applied?.driving?.show(s, navigationPois)
        val ink = ink()
        val casing = ink?.let { LookPalette.hex(it.casing) } ?: OrbitStyle.routeCasing(theme)
        for (id in OrbitStyle.CASING_IDS) s.getLayerAs<LineLayer>(id)?.setProperties(PropertyFactory.lineColor(casing))
        val fill = ink?.fill?.let { Expression.color(TrailGradient.opaque(it)) } ?: Expression.Converter.convert(OrbitStyle.PIECE_COLOR)
        for (id in OrbitStyle.PIECE_IDS) s.getLayerAs<LineLayer>(id)?.setProperties(PropertyFactory.lineColor(fill))
        // The speed colours stay while driving, as a band down the middle of the one colour (map/RouteExtras).
        val band = if (ink?.speedBand == true) Property.VISIBLE else Property.NONE
        for (id in RouteExtras.SPEED_BAND_IDS) s.getLayer(id)?.let { if (it.visibility.value != band) it.setProperties(PropertyFactory.visibility(band)) }
        // The turn arrow in the route's colours (map/TurnArrowInk): again only when they changed.
        val arrow = arrowInk()
        if (arrow != arrowPainted) {
            arrowPainted = arrow
            runCatching { TurnArrowLayers.paint(s, arrow, context) }
        }
        applyGradient(s)
        if (!trail) return
        trailApplied.forget()
        applyTrail(s)
    }

    private fun applyPois(s: Style) {
        for ((id, visibility) in pois.visibility(navigationPois)) {
            val layer = s.getLayer(id) ?: continue
            if (layer.visibility.value != visibility) {
                MapTrace.record("layer:$id") { "visibility $visibility" }
                layer.setProperties(PropertyFactory.visibility(visibility))
            }
        }
    }

    /**
     * 3D buildings on or off ([Buildings.shown]: the setting, off in battery
     * saver): a visibility flip on the primary source's two building layers,
     * no style reload. A no-op when nothing changes.
     */
    fun setBuildings3d(on: Boolean) {
        if (on == buildings3d) return
        buildings3d = on
        submit(MapGate.BUILDINGS, { if (on) "3d" else "flat" }) { style?.let(::applyBuildings) }
        // Off: no decks drawn, so the car never reads as beneath one — clear any fade and the overlay
        // state, and rescan from the next fix. On: re-decide the map-puck car now; the follow overlay
        // follows from the next fix's setFollowCar.
        if (!on) { carFadeScanAt = null; setCarFaded(false); setCarUnderDeck(false) } else lastPuck?.let(::updateCarFade)
    }

    /**
     * The 3D map switch on the browse map ([Map3d.mode]): the camera leans in with the zoom, is left
     * alone (driving, a route preview), or is held flat with the tilt gesture off. The lean is decided
     * when the camera comes to rest ([BrowseTilt]): one eased move, in one step when not [animated].
     */
    fun setBrowseTilt(mode: Map3d.Mode, animated: Boolean) {
        leanAnimated = animated
        if (mode == lean.mode) return
        map.uiSettings.isTiltGesturesEnabled = Map3d.tiltGestures(mode)
        val c = map.cameraPosition
        lean.setMode(mode, c.zoom, c.tilt)?.let(::leanTo)
    }

    private fun leanTo(pitch: Double) = camera({ "lean p${f1(pitch)}${if (leanAnimated) " ${Map3d.EASE_MS}ms" else ""}" }) {
        if (leanAnimated) map.easeCamera(CameraUpdateFactory.tiltTo(pitch), Map3d.EASE_MS)
        else map.moveCamera(CameraUpdateFactory.tiltTo(pitch))
    }

    /**
     * Bridge shadows on or off ([Flyovers.shown]: off in battery saver): a
     * visibility flip on the primary source's one shadow layer, no style
     * reload. A no-op when nothing changes.
     */
    fun setFlyoverShadows(on: Boolean) {
        if (on == flyoverShadows) return
        flyoverShadows = on
        submit(MapGate.FLYOVERS, { if (on) "shadows" else "no shadows" }) { style?.let(::applyFlyovers) }
    }

    /**
     * The country borders' view ([Borders]: Settings > Map > Borders): a
     * visibility flip on the border layers of every source, no style reload.
     * A no-op when nothing changes.
     */
    fun setBorders(view: BorderView) {
        if (view == borders) return
        borders = view
        submit(MapGate.BORDERS, { view.id }) { style?.let(::applyBorders) }
    }

    /**
     * Terrain on the map and the unit of peak and contour heights ([Terrain]): part of the composed style,
     * so a change reloads it (a user's toggle or a download finishing, not something that repeats).
     */
    fun setRelief(next: ReliefStyle) {
        if (next == relief) return
        relief = next
        if (styleKey == null) return // the first load carries it
        submit(MapGate.STYLE, { "relief ${next.sources.size} regions${if (next.feet) " ft" else ""}" }) { styleKey?.let(::loadStyle) }
    }

    /**
     * The route being driven ([route]; null: none, the route options or browsing), so the driven
     * part ends right under the car and the see-through route starts there (map/RouteTrail,
     * [TrailLayers]): its cells are sent once, and the split is moved by [trailFrame] each frame
     * the gliding follow camera draws, else by [trailFix] once per fix. A new route starts with
     * nothing driven; no route shows every see-through stretch and nothing grey.
     */
    fun setTrail(route: RouteInfo?) {
        val t = route?.trail ?: RouteTrail.EMPTY
        if (t === trail) return
        trail = t
        trailLine = route?.line
        trailPlan = TrailPlan(t)
        trailFixAlong = Double.NaN
        trailGlides = false
        put(RouteExtras.TRAVELLED, route?.trailGeoJson ?: EMPTY)
        ribbon = RouteRibbon.Tracker(route?.levels ?: emptyList())
        trailCum = route?.cum ?: DoubleArray(0)
        put(RouteRibbon.SOURCE, EMPTY)
        submit(MapGate.RIBBON, { "${ribbon.bridges.size} bridges" }) { style?.let(::applyRibbon) }
        submit(MapGate.ROUTE_AHEAD, { "${t.cells.size} cells" }) { style?.let(::applyTrail) }
    }

    /** A fix: the car [travelled] metres along [line]. Moves the split unless the glide draws the car. */
    fun trailFix(line: List<LngLat>?, travelled: Double) {
        if (line == null || line !== trailLine) return
        trailFixAlong = travelled
        if (!trailGlides) trailMoved(travelled)
        ribbonAhead(line, travelled)
    }

    /**
     * The bridges ahead due a lookup (map/RouteRibbon.Tracker: near, not found yet): their decks
     * read from the tiles loaded now, matched along the route, and the ribbon sent when one is
     * found. With the 3D buildings only; at most once per fix while a bridge is due, else nothing.
     */
    private fun ribbonAhead(line: List<LngLat>, along: Double) {
        if (!buildings3d) return
        val due = ribbon.due(along)
        if (due.isEmpty()) return
        val s = style ?: return
        val decks = runCatching { deckOutlines(s) }.onFailure { Log.w(TAG, "Deck lookup failed", it) }.getOrNull() ?: return
        var changed = false
        for (i in due) {
            val r = ribbon.bridges[i]
            if (ribbon.found(i, along, RouteRibbon.match(line, trailCum, r.start, r.end, decks))) changed = true
        }
        MapTrace.record("ribbon") { "${due.size} bridges looked up, ${decks.size} decks, ${ribbon.all.size} pieces" }
        if (!changed) return
        put(RouteRibbon.SOURCE, RouteRibbon.geoJson(line, trailCum, ribbon.all))
        submit(MapGate.RIBBON, { "${ribbon.ids.size} bridges" }) { style?.let(::applyRibbon) }
    }

    /** The flyover decks in the tiles loaded now (the deck layer's source, its flyover_deck features). */
    private fun deckOutlines(s: Style): List<RouteRibbon.Deck> {
        val layer = s.getLayerAs<FillExtrusionLayer>(Buildings.DECK) ?: return emptyList()
        val source = s.getSourceAs<VectorSource>(layer.sourceId) ?: return emptyList()
        // The deck layer draws only from the primary source; read its ramp share at that pack's scale,
        // the same scale the layer is drawn at ([DeckHeight.applyRampUnits]), so the ribbon and the
        // follow car sit on the deck's top. An older pack that declares none reads at V4_RAMP_UNITS.
        val scale = DeckHeight.rampUnits(applied?.stack?.primary?.deckRampUnits)
        val out = ArrayList<RouteRibbon.Deck>()
        for (f in source.querySourceFeatures(arrayOf(layer.sourceLayer), null)) {
            val cls = if (f.hasProperty("class")) runCatching { f.getStringProperty("class") }.getOrNull() else null
            val level = if (f.hasProperty("level")) runCatching { f.getNumberProperty("level").toInt() }.getOrDefault(1) else 1
            val ramp = if (f.hasProperty("ramp")) runCatching { f.getNumberProperty("ramp").toInt() }.getOrDefault(scale) else scale
            val top = DeckHeight.topM(cls, level, ramp, scale)
            val key = "$cls/$level"
            val polygons = when (val g = f.geometry()) {
                is Polygon -> listOf(g.coordinates())
                is MultiPolygon -> g.coordinates()
                else -> emptyList()
            }
            for (rings in polygons) {
                val flat = rings.map { r -> DoubleArray(r.size * 2) { k -> if (k % 2 == 0) r[k / 2].longitude() else r[k / 2].latitude() } }
                if (flat.isNotEmpty()) out.add(RouteRibbon.Deck(flat, top, key))
            }
        }
        return out
    }

    /**
     * The ribbon with the 3D buildings (shown, in the route's colour, and the flat raised route
     * faint under it) or without them (hidden, the flat route as it was). At a style load, the
     * 3D switch and a ribbon change; never per frame.
     */
    private fun applyRibbon(s: Style) {
        val on = buildings3d && s.getLayer(Buildings.DECK) != null
        s.getLayerAs<FillExtrusionLayer>(RouteRibbon.LAYER)?.let { l ->
            val v = if (on) Property.VISIBLE else Property.NONE
            if (l.visibility.value != v) l.setProperties(PropertyFactory.visibility(v))
            val fill = ink()?.fill?.let(TrailGradient::opaque) ?: (RouteInk.DAY or 0xFF000000.toInt())
            l.setProperties(PropertyFactory.fillExtrusionColor(fill))
        }
        val ids = if (on) ribbon.ids else emptyList()
        for ((id, base, icon) in RouteRibbon.dimmed(theme == MapTheme.NIGHT)) {
            val layer = s.getLayer(id) ?: continue
            val e = if (ids.isEmpty()) Expression.literal(base.toFloat()) else Expression.Converter.convert(RouteRibbon.dimmedOpacity(base, ids))
            layer.setProperties(if (icon) PropertyFactory.iconOpacity(e) else PropertyFactory.lineOpacity(e))
        }
    }

    /** How far up the screen (px) the follow car rides on a flyover's deck at [pose] (map/RouteRibbon, [DeckHeight]); 0 off one or without 3D. */
    private fun carLift(pose: CameraPose): Double {
        if (!buildings3d || ribbon.all.isEmpty() || pose.along.isNaN()) return 0.0
        val top = RouteRibbon.liftAt(ribbon.all, pose.along)
        if (top <= 0) return 0.0
        return DeckHeight.carLiftPx(top, pose.zoom, pose.pitch, pose.center.lat, density(context).toDouble())
            .coerceAtMost(view.height * MAX_LIFT_SHARE)
    }

    /**
     * One frame of the gliding follow camera: the car drawn [along] metres along [line] (null off
     * the line, where the last fix's progress counts). Only frames the glide sends (never while the
     * car stands or the map is hidden), and the split moves only for [TrailPlan.MIN_STEP_M] or more.
     */
    fun trailFrame(line: List<LngLat>?, along: Double?) {
        if (line == null || along == null || line !== trailLine) {
            trailGlideOff()
            return
        }
        trailGlides = true
        trailMoved(along)
    }

    /** The glide no longer draws the car (not following, animations off, the map covered): fixes move the split again. */
    fun trailGlideOff() {
        if (!trailGlides) return
        trailGlides = false
        if (trailFixAlong.isFinite()) trailMoved(trailFixAlong)
    }

    private fun trailMoved(along: Double) {
        if (!trailPlan.update(along)) return
        // Straight through the gate, not logged: up to one per frame would flood the change log.
        gate.submit(MapGate.ROUTE_AHEAD) { style?.let(::applyTrail) }
    }

    /** Where the driven part ends now, in metres along the route line (0 for none), as last given to the map. */
    val trailEnd: Double get() = trailPlan.greyEnd

    private fun applyTrail(s: Style) {
        TrailLayers.apply(s, trail, trailPlan, TrailLayers.argb(RouteExtras.travelledColor(theme)), trailApplied, ink()?.fill)
        trailPlan.sent(SystemClock.uptimeMillis())
    }

    private fun applyFlyovers(s: Style) {
        // The turn arrow's glow is a blurred line too: dropped with the bridge shadows in battery saver.
        TurnArrowLayers.setGlow(s, flyoverShadows)
        for ((id, visibility) in Flyovers.visibilities(flyoverShadows, Flyovers.IDS.filter { s.getLayer(it) != null }.toSet())) {
            val layer = s.getLayer(id) ?: continue
            if (layer.visibility.value != visibility) {
                MapTrace.record("layer:$id") { "visibility $visibility" }
                layer.setProperties(PropertyFactory.visibility(visibility))
            }
        }
    }

    private fun applyBorders(s: Style) {
        for ((id, visibility) in Borders.visibility(borders, s.layers.map { it.id })) {
            val layer = s.getLayer(id) ?: continue
            if (layer.visibility.value != visibility) {
                MapTrace.record("layer:$id") { "visibility $visibility" }
                layer.setProperties(PropertyFactory.visibility(visibility))
            }
        }
    }

    private fun applyBuildings(s: Style) {
        val present = Buildings.IDS.filter { s.getLayer(it) != null }.toSet()
        for ((id, visibility) in Buildings.visibility(buildings3d, present)) {
            val layer = s.getLayer(id) ?: continue
            if (layer.visibility.value != visibility) {
                MapTrace.record("layer:$id") { "visibility $visibility" }
                layer.setProperties(PropertyFactory.visibility(visibility))
            }
        }
        applyRibbon(s)
    }

    private fun put(source: String, geojson: String) {
        if (data[source] == geojson) return
        data[source] = geojson
        // Recorded now (a style loaded later uses it); sent to the map now or at the next start.
        submit(MapGate.source(source), { data[source]?.let(MapTrace::fingerprint).orEmpty() }) {
            data[source]?.let { style?.getSourceAs<GeoJsonSource>(source)?.setGeoJson(it) }
        }
    }

    /**
     * A change to the current style made outside this class (the transit
     * journey layer): through the same [gate], the latest per [key].
     */
    fun update(key: String, change: (MapLibreMap) -> Unit) = submit(key, { "" }) { change(map) }

    fun setRoutes(routes: List<RouteInfo>, selected: Int) {
        val main = routes.getOrNull(selected)
        tapLines = routes.map { it.line }
        tapSelected = selected
        // The lines' GeoJSON text (the whole line, the stretches drawn on their own level and their
        // coloured pieces, the see-through stretches) was built with the routes, off the main thread
        // (RouteInfo.levelsGeoJson, RouteInfo.xrayGeoJson, RouteInfo.alternateFeatures). The same route
        // again (a recomposition, the trip starting on the chosen option) is the same text: no change.
        put(OrbitStyle.ROUTE, main?.levelsGeoJson ?: EMPTY)
        put(OrbitStyle.ROUTE_XRAY, main?.xrayGeoJson ?: EMPTY)
        put(OrbitStyle.ALTERNATES, collection(routes.filterIndexed { i, _ -> i != selected }.map { it.alternateFeatures }.filter { it.isNotEmpty() }))
        // The other options' "+3 min" badges (route preview; one route while navigating: none).
        put(RouteBadges.SOURCE, if (routes.size < 2) EMPTY else RouteBadges.geoJson(routes.map { it.line }, routes.map { it.duration }, selected))
        // A walking or cycling trip keeps its own colour while navigating; a car trip gets the route colour.
        val motorised = main?.mode?.motorised ?: true
        if (motorised != routeMotorised) {
            routeMotorised = motorised
            if (navigationPois) submit(MapGate.ROUTE_INK, { "route colour" }) { style?.let { applyDriving(it) } }
        }
        // The whole line's speed colours: one paint property, set again only for other colours.
        val of = main?.colorStops
        if (of == gradientOf) return
        gradientOf = of
        val g = of?.let(::routeGradient)
        gradient = g
        if (g == null) return
        submit(MapGate.ROUTE_GRADIENT, { "${of?.size ?: 0} stops" }) { style?.let(::applyGradient) }
    }

    private fun applyGradient(s: Style) {
        // While navigating, one colour along the whole line with the expected-speed colours as a band
        // down its middle (map/RouteExtras); else the whole line in the expected-speed colours.
        gradient?.let { speed -> for (id in RouteExtras.SPEED_BAND_WHOLE) s.getLayerAs<LineLayer>(id)?.setProperties(PropertyFactory.lineGradient(speed)) }
        val g = ink()?.fill?.let(::solidGradient) ?: gradient ?: return
        for (id in OrbitStyle.GRADIENT_IDS) s.getLayerAs<LineLayer>(id)?.setProperties(PropertyFactory.lineGradient(g))
    }

    /** The lane view around the next maneuver (lanes/LaneView; GeoJSON from LaneGeoJson), or null for none. */
    fun setLaneView(geojson: String?) = put(LaneLayers.SOURCE, geojson ?: EMPTY)

    /**
     * A GeoJSON source of a runtime layer added outside this class
     * ([RouteExtras]): kept, sent through the gate and re-applied after a
     * style reload like the route's own. A no-op when the data is unchanged.
     */
    fun setRuntimeSource(id: String, geojson: String) = put(id, geojson)

    /**
     * One frame of a one-shot animation of runtime source [id] (map/TurnArrowDrawer): straight
     * through the gate, not logged (a frame each would flood the change log), and not kept: a
     * style loaded meanwhile restores nothing for [id] until [setRuntimeSource] gives the data the
     * animation ends on (which it always does, so the last frame is never what stays).
     */
    fun sendRuntimeFrame(id: String, geojson: String) {
        data.remove(id)
        gate.submit(MapGate.source(id)) { style?.getSourceAs<GeoJsonSource>(id)?.setGeoJson(geojson) }
    }

    fun setDestination(p: LngLat?) = put(OrbitStyle.DESTINATION, if (p == null) EMPTY else pointFeature(p, null))

    /** The map puck last set, and the look its car is drawn with now, so a camera turn can re-skin it ([refreshCarLook]). */
    private var lastPuck: MapPuck? = null
    private var lastPuckKeepOut: LabelKeepOut.At? = null
    private var lastCarLook: CarPuckLook? = null

    /**
     * Position puck on the map (browsing, or navigating while the user looks around); [puck] null hides it.
     * With [keepOut], the same source also holds the invisible boxes the map's names keep off while the
     * drive camera follows (map/LabelKeepOut): one write per change, as before.
     *
     * A car puck is the flat ground-plane car (nav/CarPuckLook): it lies on the road and turns with its
     * bearing, so the GPU re-projects it correctly as the camera orbits or tilts with no per-move rewrite
     * ([refreshCarLook] then has nothing to change). The look is still routed through [carLookFor] so the
     * one selection point stays in place for the dormant chase path.
     */
    fun setPuck(puck: MapPuck?, keepOut: LabelKeepOut.At? = null) {
        lastPuck = puck
        lastPuckKeepOut = keepOut
        lastCarLook = carLookFor(puck)
        put(OrbitStyle.PUCK, puckGeoJson(puck, keepOut, lastCarLook))
        updateCarFade(puck)
    }

    /**
     * Dim the on-map puck car while it passes under a flyover deck it is not driving on, so the bridge
     * reads as overhead (map/CarUnderDeck): the panned-away or browsing car, drawn as the map-puck layer.
     * Only a car puck with the 3D buildings on; it shares the throttled scan with the follow-car overlay
     * ([underDeckAt], [setFollowCar]). No car to show here leaves the shared gate alone (the follow path
     * may own it this fix) and only clears this layer's fade.
     */
    private fun updateCarFade(puck: MapPuck?) {
        if (style == null || puck == null || !puck.car || !buildings3d) {
            setCarFaded(false)
            return
        }
        underDeckAt(puck.position)?.let(::setCarFaded)
    }

    /**
     * The following car's position each fix (ui/MainScreen), null while the map puck shows the car or the
     * follow car is not drawn. While the follow camera tracks, the visible car is a Compose overlay over
     * the 3D map, not the map-puck layer, so it can never be occluded by a deck: the overlay watches
     * [carUnderDeck] and dims itself. Shares the one throttled scan with the map-puck fade ([underDeckAt]):
     * never per frame, only once the car has moved [CAR_FADE_RESCAN_M] since the last scan (docs/battery.md).
     * An explicit null (no follow car, or the 3D buildings off) clears the state; it leaves the shared gate
     * untouched so the map-puck path keeps its movement throttle, and the UI combines this with the
     * GPS-lost dim so the car stays dimmed under a bridge even if a fix drops.
     */
    fun setFollowCar(pos: LngLat?) {
        if (pos == null || !buildings3d || style == null) {
            setCarUnderDeck(false)
            return
        }
        underDeckAt(pos)?.let(::setCarUnderDeck)
    }

    /**
     * Whether the car at [pos] is under an overhead deck it is not driving on, or null when the scan is
     * throttled (the car has not moved [CAR_FADE_RESCAN_M] since the last one) and the caller should keep
     * its last decision. The one scan both the map-puck fade and the follow overlay share: the decks loaded
     * now ([deckOutlines]), the car's own driving surface ([RouteRibbon.liftAt], 0 on the ground) and a
     * point-in-polygon per deck above it ([CarUnderDeck.under]). Advances the shared gate only when it scans.
     */
    private fun underDeckAt(pos: LngLat): Boolean? {
        val s = style ?: return null
        carFadeScanAt?.let {
            if (haversine(it, pos) < CAR_FADE_RESCAN_M) {
                lastFadeDebug = "throttled moved=${haversine(it, pos).toInt()}m<${CAR_FADE_RESCAN_M.toInt()} faded=$carFaded under=${_carUnderDeck.value} at=${pos.lon},${pos.lat}"
                return null
            }
        }
        carFadeScanAt = pos
        val decks = runCatching { deckOutlines(s) }.onFailure { Log.w(TAG, "Deck fade lookup failed", it) }.getOrNull().orEmpty()
        // The car's own driving surface: the top of the deck it rides on (map/RouteRibbon.liftAt), 0 on the ground.
        val surface = RouteRibbon.liftAt(ribbon.all, trailFixAlong)
        val containing = decks.filter { it.contains(pos.lon, pos.lat) }
        val under = CarUnderDeck.under(decks, pos.lon, pos.lat, surface)
        lastFadeDebug = "scan decks=${decks.size} contain=${containing.size} maxTop=${"%.1f".format(containing.maxOfOrNull { it.topM } ?: 0.0)} surf=${"%.1f".format(surface)} under=$under at=${pos.lon},${pos.lat}"
        return under
    }

    private fun setCarFaded(faded: Boolean) {
        if (faded == carFaded) return
        carFaded = faded
        submit(MapGate.PUCK_FADE, { if (faded) "under deck" else "clear" }) { style?.let(::applyCarFade) }
    }

    /** The follow-car overlay's under-deck state (map/CarUnderDeck); also mirrored for the e2e ([lastUnderDeck]). */
    private fun setCarUnderDeck(under: Boolean) {
        lastUnderDeck = under
        _carUnderDeck.value = under
    }

    /** The car layers' icon opacity for whether the car is under an overhead deck ([carFaded]); re-asserted on a style load. */
    private fun applyCarFade(s: Style) {
        val opacity = CarUnderDeck.opacity(carFaded)
        for (id in listOf(OrbitStyle.PUCK_CAR_LAYER, OrbitStyle.PUCK_CAR_CHASE_LAYER)) {
            s.getLayer(id)?.setProperties(PropertyFactory.iconOpacity(opacity))
        }
    }

    /** The map-puck car's look for where the camera is now, or null when the puck is not a directional car. */
    private fun carLookFor(puck: MapPuck?): CarPuckLook? {
        if (puck == null || !puck.car) return null
        val carBearing = puck.bearing ?: return null
        val c = map.cameraPosition
        return CarPuckLook.of(c.tilt, c.bearing, carBearing)
    }

    /**
     * Re-skin the on-map car for the camera as it moves (nav/CarPuckLook). The flat ground-plane car
     * does not depend on the camera, so the look never changes and the source is never rewritten while
     * the map orbits or tilts — the GPU re-projects the one flat icon on its own (docs/battery.md). Kept
     * so the dormant chase path, were it re-enabled, would re-skin here without the caller re-setting the puck.
     */
    private fun refreshCarLook() {
        val puck = lastPuck ?: return
        val look = carLookFor(puck) ?: return
        if (look == lastCarLook) return
        lastCarLook = look
        put(OrbitStyle.PUCK, puckGeoJson(puck, lastPuckKeepOut, look))
    }

    fun setFeatures(features: List<RouteFeature>) = put(
        OrbitStyle.FEATURES,
        collection(
            features.filter { it.feature.kind == "camera" || it.feature.kind == "toll" || it.feature.kind == "services" || it.feature.kind == "rest_area" || it.feature.kind in org.orbitmaps.app.features.WalkFeatures.KINDS }
                .map { pointFeature(it.feature.position, null, it.feature.kind) },
        ),
    )

    // ---- Camera ------------------------------------------------------------

    val bearing: Double get() = map.cameraPosition.bearing
    val center: LngLat get() = map.cameraPosition.target?.let { LngLat(it.longitude, it.latitude) } ?: LngLat(0.0, 0.0)
    val zoom: Double get() = map.cameraPosition.zoom

    /**
     * Camera moves wait for the next start while the screen is stopped; only
     * the last one is made then (a follow ease, a fly-to, a fit).
     */
    private inline fun camera(crossinline detail: () -> String, crossinline move: () -> Unit) = submit(MapGate.CAMERA, detail, move)

    /**
     * Heading-up follow camera: the car sits at [focalY] of the view height.
     *
     * [durationMs] is the gap to the last fix; the ease runs a little longer
     * ([PoseSmoother.followDurationMs]) so the map is still gliding when the
     * next fix lands instead of finishing early and standing still on a late
     * fix. The interpolator is linear on purpose: each fix re-issues this ease
     * from where the camera is now, and a linear move carries its speed across
     * that hand-off so the scroll stays continuous (an ease-in-out would slow
     * to a crawl at every fix, a 1 Hz stutter) and, having no overshoot, never
     * swings past the new pose when a fix is late. The bearing is already eased
     * fix-to-fix in [FollowCamera], so a turn glides rather than snaps.
     */
    /** The work of a camera at rest: the source stack for what is on screen, the 3D lean, the view model's camera. */
    private fun cameraIdle() {
        lastIdleWork = SystemClock.uptimeMillis()
        val c = map.cameraPosition
        cameraKnown = true
        lastRestack = lastIdleWork
        restack()
        if (!fingers.fingersDown) lean.onRest(c.zoom, c.tilt)?.let(::leanTo)
        c.target?.let { onCameraIdle?.invoke(LngLat(it.longitude, it.latitude), c.zoom) }
    }

    /** Fingers are on the map (a pinch, twist or drag): the follow camera makes no move of its own. */
    val fingersDown: Boolean get() = fingers.fingersDown

    /** Where the camera is now (its focal point while following), or null before the map has a camera. */
    fun cameraPose(): CameraPose? {
        val c = map.cameraPosition
        val t = c.target ?: return null
        return CameraPose(LngLat(t.longitude, t.latitude), c.bearing, c.zoom, c.tilt)
    }

    /**
     * One display frame of the gliding follow camera (nav/FollowGlide): the camera is put at [pose]
     * at once, the car at [focalY] of the view height. Called once per frame while the car moves,
     * no faster than the map's frame cap; never while it stands. False (nothing done) while
     * fingers are on the map.
     */
    fun followFrame(pose: CameraPose, focalY: Float): Boolean {
        if (fingers.fingersDown) return false
        lastFollowFrame = SystemClock.uptimeMillis()
        // Straight through the gate, not logged: one per frame would flood the change log.
        gate.submit(MapGate.CAMERA) { map.moveCamera(CameraUpdateFactory.newCameraPosition(followPosition(pose, focalY))) }
        return true
    }

    private fun followPosition(pose: CameraPose, focalY: Float): CameraPosition {
        // The same whole-pixel row the car is drawn on (FollowFocus), so the target projects right under it.
        // On a flyover's deck the car is drawn on the deck's top: the target, the road under it on the
        // ground, goes down the screen by the deck's height there ([carLift]).
        val top = FollowFocus.paddingTop(focalY, view.height.coerceAtLeast(1)) + 2 * carLift(pose)
        return CameraPosition.Builder()
            .target(LatLng(pose.center.lat, pose.center.lon))
            .bearing(pose.bearing)
            .zoom(pose.zoom)
            .tilt(pose.pitch)
            .padding(0.0, top, 0.0, 0.0)
            .build()
    }

    fun follow(pose: CameraPose, durationMs: Int, focalY: Float) {
        // Fingers on the map: the follow makes no move of its own until they lift (a pinch or
        // twist keeps following; the next fix after it picks the follow up again).
        if (fingers.fingersDown) return
        followEase(pose, durationMs, focalY)
    }

    private fun followEase(pose: CameraPose, durationMs: Int, focalY: Float) = camera({ "follow ${pointText(pose.center)} z${f1(pose.zoom)} b${f1(pose.bearing)} p${f1(pose.pitch)} ${durationMs}ms" }) {
        map.easeCamera(CameraUpdateFactory.newCameraPosition(followPosition(pose, focalY)), PoseSmoother.followDurationMs(durationMs).coerceIn(1, 2000), false)
    }

    fun flyTo(p: LngLat, zoom: Double? = null, durationMs: Int = 600) = camera({ "fly ${pointText(p)} z${zoom?.let(::f1) ?: "same"} ${durationMs}ms" }) {
        map.animateCamera(CameraUpdateFactory.newCameraPosition(pointCamera(p, zoom)), durationMs)
    }

    /**
     * Step the zoom by [delta] levels, as the on-screen ＋ / − buttons do,
     * keeping the centre, bearing, tilt and camera padding where they are
     * (unlike [flyTo], which points north). The map clamps to its own min/max
     * zoom. One step when not [animated] ("Remove animations"), a short ease
     * otherwise. While following, the caller also records the new zoom as the
     * user's bias (FollowCamera.onUserZoom) so the next fix keeps it instead of
     * the speed-based follow snapping it back. One camera move per press; it
     * draws no frames once the ease has landed.
     */
    fun zoomBy(delta: Double, animated: Boolean = true) = camera({ "zoom by ${f1(delta)}${if (animated) " 200ms" else ""}" }) {
        if (animated) map.animateCamera(CameraUpdateFactory.zoomBy(delta), 200)
        else map.moveCamera(CameraUpdateFactory.zoomBy(delta))
    }

    /** North-up camera on [p] (no panel padding), as [flyTo] ends: flat, or leaning in on the 3D browse map ([Map3d.flyPitch]). */
    private fun pointCamera(p: LngLat, zoom: Double?): CameraPosition = CameraPosition.Builder()
        .target(LatLng(p.lat, p.lon))
        .zoom(zoom ?: map.cameraPosition.zoom)
        .bearing(0.0)
        .tilt(Map3d.flyPitch(lean.mode, zoom ?: map.cameraPosition.zoom))
        .padding(0.0, 0.0, 0.0, 0.0)
        .build()

    /** North up; in one step when [animated] is false (reduce motion). */
    fun northUp(animated: Boolean = true) = camera({ "north up${if (animated) " 300ms" else ""}" }) {
        if (animated) map.animateCamera(CameraUpdateFactory.bearingTo(0.0), 300)
        else map.moveCamera(CameraUpdateFactory.bearingTo(0.0))
    }

    /**
     * Ease the map to [bearing]° (0 = north), keeping the centre, zoom, tilt
     * and camera padding where they are, so it works the same during a follow
     * (heading-up ↔ north-up) as on the browse map. One step when [animated] is
     * false (reduce motion). The compass reset uses it (ui/CompassReset); one
     * camera move, nothing loops.
     */
    fun bearingTo(bearing: Double, animated: Boolean = true) = camera({ "bearing ${f1(bearing)}${if (animated) " 300ms" else ""}" }) {
        if (animated) map.animateCamera(CameraUpdateFactory.bearingTo(bearing), 300)
        else map.moveCamera(CameraUpdateFactory.bearingTo(bearing))
    }

    /**
     * Fit points (a route overview) inside the view minus [padding] px (left, top, right, bottom).
     * [durationMs] 0 (ReduceMotion.fitMs with "Remove animations" on) moves in one step,
     * also for a single point.
     */
    fun fit(points: List<LngLat>, padding: IntArray, durationMs: Int = 700) {
        if (points.isEmpty()) return
        if (points.size == 1) {
            val ms = singlePointMs(durationMs)
            if (ms == 0) camera({ "fit one point ${pointText(points[0])}" }) { map.moveCamera(CameraUpdateFactory.newCameraPosition(pointCamera(points[0], 15.0))) }
            else flyTo(points[0], 15.0, ms)
            return
        }
        val pts = points.toList()
        val pad = padding.copyOf()
        camera({ "fit ${pts.size} points ${durationMs}ms" }) { fitNow(pts, pad, durationMs) }
    }

    private fun fitNow(points: List<LngLat>, padding: IntArray, durationMs: Int) {
        val b = LatLngBounds.Builder()
        for (p in points) b.include(LatLng(p.lat, p.lon))
        // The returned camera keeps the padding, so the route is centred in the
        // part of the map not covered by panels. flyTo/follow reset it.
        val pos = map.getCameraForLatLngBounds(b.build(), padding, 0.0, 0.0) ?: return
        if (durationMs <= 0) map.moveCamera(CameraUpdateFactory.newCameraPosition(pos))
        else map.animateCamera(CameraUpdateFactory.newCameraPosition(pos), durationMs)
    }

    fun fitBbox(bbox: List<Double>) {
        if (bbox.size != 4) return
        fit(listOf(LngLat(bbox[0], bbox[1]), LngLat(bbox[2], bbox[3])), intArrayOf(40, 40, 40, 40), 0)
    }

    /**
     * One read-back of the rendered map for the frosted panels, or null at
     * once unless the screen is resumed: a snapshot makes MapLibre render a
     * frame, which is never worth it for a screen on its way out.
     */
    fun snapshot(onReady: (Bitmap?) -> Unit) {
        if (!gate.resumed) {
            onReady(null)
            return
        }
        MapTrace.record("snapshot")
        runCatching { map.snapshot { onReady(it) } }.onFailure { onReady(null) }
    }

    companion object {
        private const val TAG = "OrbitMap"

        /** Test-only: the last under-deck scan ([underDeckAt]) decision (inputs + result), so an e2e can tell why the car did or didn't dim. */
        @Volatile
        @androidx.annotation.VisibleForTesting
        @JvmStatic
        var lastFadeDebug: String? = null

        /** Test-only: the follow-car overlay's under-deck state now ([setCarUnderDeck]), the live signal an e2e asserts. */
        @Volatile
        @androidx.annotation.VisibleForTesting
        @JvmStatic
        var lastUnderDeck: Boolean = false

        /** The car rides at most this share of the map's height up a deck (a very tall deck close up). */
        private const val MAX_LIFT_SHARE = 0.15

        /** The car must move at least this far (metres) before the under-deck fade scan runs again: none while it stands (docs/battery.md). */
        private const val CAR_FADE_RESCAN_M = 4.0

        /** While the camera moves, the stack is re-decided at most this often. */
        const val RESTACK_MS = 1_500L

        /** While the gliding follow camera moves the map each frame, the camera-idle work runs at most this often. */
        const val FOLLOW_IDLE_MS = 1_000L

        /** Half-size (dp) of the hit-test box around a tap, so a finger that lands a few px off a POI still opens it. */
        const val TAP_SLOP_DP = 8

        /** The OpenMapTiles attributes a tapped feature is read for ([MapFeatureTap]): its names and its class/subclass. */
        private val TAP_PROP_KEYS = listOf("name:en", "name_en", "name:latin", "name", "class", "subclass")

        /**
         * Template layer ids (before any `<source>/` prefix) grouped by what they draw, so a hit is
         * placed in [MapFeatureTap.Group]: the dedicated POI symbols first, then place labels, named
         * landuse and buildings. These are the bundled style's ids (map/OrbitStyle, assets/styles).
         */
        private val TAP_GROUP_OF_BASE: Map<String, MapFeatureTap.Group> = buildMap {
            for (id in listOf("poi-z17", "poi-z16", "poi-drive-z16", "poi-z15", "poi-z14", "poi-drive-z14", "poi-z13")) put(id, MapFeatureTap.Group.POI)
            for (id in listOf("place-major", "place-minor")) put(id, MapFeatureTap.Group.PLACE)
            for (id in listOf("landuse-residential", "landuse-institutional", "landuse-cemetery", "park")) put(id, MapFeatureTap.Group.LANDUSE)
            for (id in listOf("building", "building-3d")) put(id, MapFeatureTap.Group.BUILDING)
        }

        /** A one-point "fit"flies to it in the usual 600 ms, or jumps when [fitMs] is 0 (reduce motion). */
        internal fun singlePointMs(fitMs: Int): Int = if (fitMs <= 0) 0 else 600

        private const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

        /** The gate key of the one frame [onFrameDrawn] asks for. */
        private const val FRAME_ASK = "frame-ask"

        /**
         * The position puck source's text ([setPuck]): the map puck's marker, if any, and the keep-out
         * boxes, if any. [carLook] (nav/CarPuckLook) skins a car marker — the standing 3D chase sprite
         * when [CarPuckLook.chase], else the flat top-down car; null for a non-car puck.
         */
        internal fun puckGeoJson(puck: MapPuck?, keepOut: LabelKeepOut.At?, carLook: CarPuckLook? = null): String {
            val marker = puck?.let {
                val chase = it.car && carLook?.chase == true
                val carSprite = if (chase) carLook?.sprite?.let { s -> OrbitStyle.carSpriteImage(s) } else null
                pointFeature(
                    it.position, it.bearing, if (it.car) OrbitStyle.PUCK_KIND_CAR else null,
                    estimated = it.dimmed, stale = it.stale, accuracyM = it.accuracyM,
                    carChase = chase, carSprite = carSprite,
                )
            }
            val boxes = LabelKeepOut.features(keepOut)
            return if (boxes.isEmpty()) marker ?: EMPTY else collection(listOfNotNull(marker) + boxes)
        }

        /**
         * The recorded source data to send again after a style load: every
         * runtime source of a fresh style starts as an empty collection
         * ([OrbitStyle], [LaneLayers], [RouteExtras]), so an empty one is
         * already there and sending it would only make MapLibre reload the
         * source for nothing.
         */
        internal fun restoreAfterLoad(data: Map<String, String>): Map<String, String> =
            data.filterValues { it != EMPTY && it != LaneGeoJson.EMPTY && it != RouteExtras.EMPTY }

        private fun f1(v: Double) = String.format(Locale.ROOT, "%.1f", v)

        private fun pointText(p: LngLat) = String.format(Locale.ROOT, "%.5f,%.5f", p.lat, p.lon)

        private fun coord(p: LngLat) = String.format(Locale.ROOT, "[%.6f,%.6f]", p.lon, p.lat)

        fun lineFeature(line: List<LngLat>): String = GeoJsonText.lineFeature(line)

        fun pointFeature(
            p: LngLat, bearing: Double?, kind: String? = null, estimated: Boolean = false, stale: Boolean = false,
            accuracyM: Double? = null, carChase: Boolean = false, carSprite: String? = null,
        ): String {
            val props = buildList {
                if (bearing != null) add(String.format(Locale.ROOT, "\"bearing\":%.1f", bearing))
                if (kind != null) add("\"kind\":\"$kind\"")
                if (estimated) add("\"${OrbitStyle.ESTIMATED}\":true")
                if (stale) add("\"${OrbitStyle.STALE}\":true")
                OrbitStyle.accuracyPxAtZoom0(accuracyM, p.lat)?.let { add(String.format(Locale.ROOT, "\"${OrbitStyle.ACCURACY_PX0}\":%.9g", it)) }
                if (carChase) add("\"${OrbitStyle.PUCK_CAR_LOOK}\":\"${OrbitStyle.PUCK_CAR_LOOK_CHASE}\"")
                if (carSprite != null) add("\"${OrbitStyle.PUCK_CAR_SPRITE}\":\"$carSprite\"")
            }.joinToString(",")
            return """{"type":"Feature","properties":{$props},"geometry":{"type":"Point","coordinates":${coord(p)}}}"""
        }

        fun collection(features: List<String>): String = """{"type":"FeatureCollection","features":[${features.joinToString(",")}]}"""

        /** One colour ([rgb], 0xRRGGBB) along the whole line: the route while navigating ([RouteInk]). */
        fun solidGradient(rgb: Int): Expression = Expression.interpolate(
            Expression.linear(), Expression.lineProgress(),
            Expression.stop(0.0, Expression.color(TrailGradient.opaque(rgb))),
            Expression.stop(1.0, Expression.color(TrailGradient.opaque(rgb))),
        )

        /**
         * The route's speed colours along its whole line (line-progress 0…1),
         * from its colour stops (RouteLevels.colorStops); null without any.
         */
        fun routeGradient(stops: List<RouteLevels.ColorStop>): Expression? {
            if (stops.isEmpty()) return null
            val list = if (stops.size < 2) listOf(stops[0].copy(t = 0.0), stops[0].copy(t = 1.0)) else stops
            return Expression.interpolate(
                Expression.linear(), Expression.lineProgress(),
                *list.map { Expression.stop(it.t, Expression.color(it.argb.toInt())) }.toTypedArray(),
            )
        }

        private fun density(context: Context) = context.resources.displayMetrics.density

        /** The web prototype's arrow (blue, white outline), pointing up = north before rotation. */
        fun puckArrow(context: Context): Bitmap {
            val size = (40 * density(context)).toInt()
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.scale(size / 48f, size / 48f)
            val path = Path().apply { moveTo(24f, 4f); lineTo(40f, 42f); lineTo(24f, 34f); lineTo(8f, 42f); close() }
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3B82F6.toInt() })
            c.drawPath(
                path,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 4f; strokeJoin = Paint.Join.ROUND
                },
            )
            return bmp
        }

        /** The flat top-down car for the free-look drive puck: the top-down rear-3/4 frame ([puckCarSprite]). */
        fun puckCar(context: Context): Bitmap = puckCarSprite(context, "car-p00")

        /**
         * A pre-rendered car sprite [name] (nav/CarSprite: a rear-3/4 "car-pXX" frame or a chase-grid
         * "car-pXX-yYYY" frame), scaled to the map-puck size. The flat top-down car is the "car-p00"
         * frame ([puckCar]); the chase layer (map/OrbitStyle) uses the pitch×relative-yaw grid frames.
         * Falls back to the arrow if the sprite is not bundled.
         */
        fun puckCarSprite(context: Context, name: String): Bitmap {
            val sprite = runCatching {
                context.assets.open("car/$name.png").use { android.graphics.BitmapFactory.decodeStream(it) }
            }.getOrNull() ?: return puckArrow(context)
            val size = (org.orbitmaps.app.nav.CarScale.MIN_DP * density(context)).toInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(sprite, size, size, true)
        }

        /**
         * A keep-out box's image (map/LabelKeepOut): transparent, [wide] by [tall] units of
         * [LabelKeepOut.UNIT_DP] dp (1 px per dp: MapLibre reads the bitmap's density as its pixel ratio).
         */
        fun keepOutImage(wide: Int, tall: Int): Bitmap =
            Bitmap.createBitmap(wide * LabelKeepOut.UNIT_DP, tall * LabelKeepOut.UNIT_DP, Bitmap.Config.ARGB_8888)
                .apply { density = android.util.DisplayMetrics.DENSITY_DEFAULT }

        fun puckDot(context: Context): Bitmap {
            val size = (26 * density(context)).toInt()
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val r = size / 2f
            c.drawCircle(r, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x553B82F6 })
            c.drawCircle(r, r, r * 0.55f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() })
            c.drawCircle(r, r, r * 0.4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3B82F6.toInt() })
            return bmp
        }

        /**
         * The browse dot while the position is old (location/PositionAge): the [puckDot] in grey, the
         * same size, with a muted halo for its accuracy ring. A thin dark rim keeps the white ring apart
         * from a light day map; the white ring keeps it apart from the night map.
         */
        fun puckDotStale(context: Context): Bitmap {
            val size = (26 * density(context)).toInt()
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val r = size / 2f
            c.drawCircle(r, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = STALE_HALO })
            c.drawCircle(r, r, r * 0.62f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = STALE_RIM })
            c.drawCircle(r, r, r * 0.55f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() })
            c.drawCircle(r, r, r * 0.4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = STALE_CORE })
            return bmp
        }

        /** The old-position dot's colours ([puckDotStale]): a slate grey core, a darker rim, a faint grey halo. */
        const val STALE_CORE = 0xFF6B7280.toInt()
        const val STALE_RIM = 0x994B5563.toInt()
        const val STALE_HALO = 0x406B7280
    }
}
