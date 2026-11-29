package org.orbitmaps.app.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.nav.CameraPose
import org.orbitmaps.app.nav.RouteInfo
import java.util.Locale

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
 * switch at sunset) comes up in the same mode.
 *
 * Background: every change to MapLibre goes through [gate]. While the screen
 * is stopped the data is still recorded here, but nothing is sent to the map
 * (no source update, layer flip, style load or camera move that could ask for
 * a frame); the latest change per source, layer and camera is applied when
 * the screen starts again. Snapshots are refused unless the screen is resumed.
 */
class MapController(
    private val context: Context,
    val view: MapView,
    private val map: MapLibreMap,
    private val gate: MapGate,
) {
    private var styleKey: String? = null
    private var style: Style? = null
    private val data = HashMap<String, String>()
    private var gradient: Expression? = null
    private var pois = NavigationPois.EMPTY
    private var navigationPois = false

    /** Whether the current style's tiles come from a server ([Basemap.online]). */
    private var onlineTiles = false
    private var loading = false

    /**
     * Online map only: true from a style load, and while MapLibre draws
     * partial frames (tiles in view still loading), until a full frame or
     * idle (every tile in view loaded or failed), for the "loading online
     * map" indicator. Never true over a downloaded region.
     */
    var onLoadingChanged: ((Boolean) -> Unit)? = null

    /** Called when the user drags/rotates/zooms the map with their fingers. */
    var onUserGesture: (() -> Unit)? = null
    var onCameraChanged: ((bearing: Double, pitch: Double, zoom: Double) -> Unit)? = null
    var onCameraIdle: ((center: LngLat, zoom: Double) -> Unit)? = null
    var onLongPress: ((LngLat) -> Unit)? = null

    init {
        // Before the first style: MapLibre's HTTP client, with the bundled glyph ranges answered locally.
        MapHttp.install(context)
        // MapLibre renders a frame "fully" once every tile in view is loaded (or failed): only a
        // partial frame means tiles are still on their way, so a moving camera over cached tiles
        // (the follow camera while navigating) does not flip the indicator. No extra frames are drawn.
        view.addOnDidFinishRenderingFrameListener(
            MapView.OnDidFinishRenderingFrameListener { fully, _, _ -> setLoading(onlineTiles && !fully) },
        )
        view.addOnDidBecomeIdleListener { setLoading(false) }
        map.uiSettings.apply {
            isCompassEnabled = false
            isLogoEnabled = false
            isAttributionEnabled = false // Orbit draws its own OpenStreetMap credit.
            isRotateVelocityAnimationEnabled = false
            isFlingVelocityAnimationEnabled = true
        }
        map.setMaxPitchPreference(60.0)
        map.addOnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) onUserGesture?.invoke()
        }
        map.addOnCameraMoveListener {
            val c = map.cameraPosition
            onCameraChanged?.invoke(c.bearing, c.tilt, c.zoom)
        }
        map.addOnCameraIdleListener {
            val c = map.cameraPosition
            onCameraChanged?.invoke(c.bearing, c.tilt, c.zoom)
            c.target?.let { onCameraIdle?.invoke(LngLat(it.longitude, it.latitude), c.zoom) }
        }
        map.addOnMapLongClickListener { p ->
            onLongPress?.invoke(LngLat(p.longitude, p.latitude))
            onLongPress != null
        }
    }

    fun setMaxFps(fps: Int) = view.setMaximumFps(fps)

    private fun setLoading(on: Boolean) {
        if (on == loading) return
        loading = on
        onLoadingChanged?.invoke(on)
    }

    /**
     * Load a theme/basemap combination; a no-op when nothing changed (also
     * when only the region object was re-read). Waits for the screen to start.
     */
    fun setStyle(theme: MapTheme, basemap: Basemap, glyphsUrl: String) {
        val key = "${theme.id}|${basemap.key}|$glyphsUrl"
        if (key == styleKey) return
        styleKey = key
        onlineTiles = basemap.online
        if (!basemap.online) setLoading(false)
        gate.submit(MapGate.STYLE) { loadStyle(key, theme, basemap, glyphsUrl) }
    }

    private fun loadStyle(key: String, theme: MapTheme, basemap: Basemap, glyphsUrl: String) {
        if (key != styleKey) return
        style = null
        if (basemap.online) setLoading(true)
        val built = OrbitStyle.load(context, theme, basemap, glyphsUrl, navigating = navigationPois)
        pois = built.navigationPois
        val builder = Style.Builder().fromJson(built.json)
            .withImage(OrbitStyle.PUCK_ARROW, puckArrow(context))
            .withImage(OrbitStyle.PUCK_DOT, puckDot(context))
        map.setStyle(builder) { loaded ->
            if (styleKey != key) return@setStyle
            style = loaded
            for ((id, json2) in data) loaded.getSourceAs<GeoJsonSource>(id)?.setGeoJson(json2)
            gradient?.let { loaded.getLayerAs<LineLayer>(OrbitStyle.ROUTE)?.setProperties(PropertyFactory.lineGradient(it)) }
            // Built for the mode at the time; it may have changed while the style loaded.
            applyPois(loaded)
        }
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
        gate.submit(MapGate.NAVIGATION_POIS) { style?.let(::applyPois) }
    }

    private fun applyPois(s: Style) {
        for ((id, visibility) in pois.visibility(navigationPois)) {
            val layer = s.getLayer(id) ?: continue
            if (layer.visibility.value != visibility) layer.setProperties(PropertyFactory.visibility(visibility))
        }
    }

    private fun put(source: String, geojson: String) {
        if (data[source] == geojson) return
        data[source] = geojson
        // Recorded now (a style loaded later uses it); sent to the map now or at the next start.
        gate.submit(MapGate.source(source)) { data[source]?.let { style?.getSourceAs<GeoJsonSource>(source)?.setGeoJson(it) } }
    }

    /**
     * A change to the current style made outside this class (the transit
     * journey layer): through the same [gate], the latest per [key].
     */
    fun update(key: String, change: (MapLibreMap) -> Unit) = gate.submit(key) { change(map) }

    fun setRoutes(routes: List<RouteInfo>, selected: Int) {
        val main = routes.getOrNull(selected)
        put(OrbitStyle.ROUTE, if (main != null) lineFeature(main.line) else EMPTY)
        put(OrbitStyle.ALTERNATES, collection(routes.filterIndexed { i, _ -> i != selected }.map { lineFeature(it.line) }))
        val g = main?.let { routeGradient(it) }
        gradient = g
        if (g == null) return
        gate.submit(MapGate.ROUTE_GRADIENT) {
            style?.getLayerAs<LineLayer>(OrbitStyle.ROUTE)?.setProperties(PropertyFactory.lineGradient(g))
        }
    }

    fun setDestination(p: LngLat?) = put(OrbitStyle.DESTINATION, if (p == null) EMPTY else pointFeature(p, null))

    /** Position puck on the map (browsing, or navigating while the user looks around); [puck] null hides it. */
    fun setPuck(puck: MapPuck?) =
        put(OrbitStyle.PUCK, if (puck == null) EMPTY else pointFeature(puck.position, puck.bearing, estimated = puck.dimmed))

    fun setFeatures(features: List<RouteFeature>) = put(
        OrbitStyle.FEATURES,
        collection(
            features.filter { it.feature.kind == "camera" || it.feature.kind == "toll" || it.feature.kind == "services" || it.feature.kind == "rest_area" }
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
    private fun camera(move: () -> Unit) = gate.submit(MapGate.CAMERA, move)

    /** Heading-up follow camera: the car sits at [focalY] of the view height. */
    fun follow(pose: CameraPose, durationMs: Int, focalY: Float) = camera {
        val h = view.height.toDouble().coerceAtLeast(1.0)
        val top = (2 * focalY - 1).coerceAtLeast(0f) * h
        val pos = CameraPosition.Builder()
            .target(LatLng(pose.center.lat, pose.center.lon))
            .bearing(pose.bearing)
            .zoom(pose.zoom)
            .tilt(pose.pitch)
            .padding(0.0, top, 0.0, 0.0)
            .build()
        map.easeCamera(CameraUpdateFactory.newCameraPosition(pos), durationMs.coerceIn(1, 2000), false)
    }

    fun flyTo(p: LngLat, zoom: Double? = null, durationMs: Int = 600) = camera {
        map.animateCamera(CameraUpdateFactory.newCameraPosition(pointCamera(p, zoom)), durationMs)
    }

    /** North-up, flat camera on [p] (no panel padding), as [flyTo] ends. */
    private fun pointCamera(p: LngLat, zoom: Double?): CameraPosition = CameraPosition.Builder()
        .target(LatLng(p.lat, p.lon))
        .zoom(zoom ?: map.cameraPosition.zoom)
        .bearing(0.0)
        .tilt(0.0)
        .padding(0.0, 0.0, 0.0, 0.0)
        .build()

    /** North up; in one step when [animated] is false (reduce motion). */
    fun northUp(animated: Boolean = true) = camera {
        if (animated) map.animateCamera(CameraUpdateFactory.bearingTo(0.0), 300)
        else map.moveCamera(CameraUpdateFactory.bearingTo(0.0))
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
            if (ms == 0) camera { map.moveCamera(CameraUpdateFactory.newCameraPosition(pointCamera(points[0], 15.0))) }
            else flyTo(points[0], 15.0, ms)
            return
        }
        val pts = points.toList()
        val pad = padding.copyOf()
        camera { fitNow(pts, pad, durationMs) }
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
        runCatching { map.snapshot { onReady(it) } }.onFailure { onReady(null) }
    }

    companion object {
        /** A one-point "fit" flies to it in the usual 600 ms, or jumps when [fitMs] is 0 (reduce motion). */
        internal fun singlePointMs(fitMs: Int): Int = if (fitMs <= 0) 0 else 600

        private const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

        private fun coord(p: LngLat) = String.format(Locale.ROOT, "[%.6f,%.6f]", p.lon, p.lat)

        fun lineFeature(line: List<LngLat>): String =
            """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[${line.joinToString(",") { coord(it) }}]}}"""

        fun pointFeature(p: LngLat, bearing: Double?, kind: String? = null, estimated: Boolean = false): String {
            val props = buildList {
                if (bearing != null) add(String.format(Locale.ROOT, "\"bearing\":%.1f", bearing))
                if (kind != null) add("\"kind\":\"$kind\"")
                if (estimated) add("\"${OrbitStyle.ESTIMATED}\":true")
            }.joinToString(",")
            return """{"type":"Feature","properties":{$props},"geometry":{"type":"Point","coordinates":${coord(p)}}}"""
        }

        fun collection(features: List<String>): String = """{"type":"FeatureCollection","features":[${features.joinToString(",")}]}"""

        /** Route colored by expected speed along its length (line-progress 0…1). */
        fun routeGradient(route: RouteInfo): Expression? {
            val runs = route.runs
            if (runs.isEmpty() || route.length <= 0) return null
            val stops = ArrayList<Expression.Stop>()
            var last = -1.0
            for (r in runs) {
                val start = (r.start / route.length).coerceIn(0.0, 1.0)
                val mid = ((r.start + r.end) / 2 / route.length).coerceIn(0.0, 1.0)
                for (t in listOf(start, mid)) {
                    if (t > last + 1e-6) {
                        stops.add(Expression.stop(t, Expression.color(r.color.toInt())))
                        last = t
                    }
                }
            }
            if (stops.size < 2) {
                return Expression.interpolate(
                    Expression.linear(), Expression.lineProgress(),
                    Expression.stop(0.0, Expression.color(runs[0].color.toInt())),
                    Expression.stop(1.0, Expression.color(runs[0].color.toInt())),
                )
            }
            return Expression.interpolate(Expression.linear(), Expression.lineProgress(), *stops.toTypedArray())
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
    }
}
