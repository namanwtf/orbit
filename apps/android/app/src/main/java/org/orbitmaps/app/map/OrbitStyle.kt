package org.orbitmaps.app.map

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.nav.PuckLook

enum class MapTheme(val id: String) { NIGHT("night"), DAY("day") }

/**
 * Builds the MapLibre style for a theme from the JSON exported out of the web
 * tokens (apps/web/scripts/export-style.mjs → assets/styles/), the glyphs and
 * the theme's bundled sprite sheet (POI badges and road shields,
 * apps/web/scripts/export-sprites.mjs → assets/sprites/), and adds Orbit's
 * runtime layers (route, alternates, destination, position puck, road
 * features) so that a theme switch is a single setStyle with nothing to
 * re-create by hand. While navigating, the style is loaded with the
 * navigation map mode's point-of-interest layers already hidden
 * ([NavigationPois]).
 *
 * Sources ([compose]): one vector source per [StackSource] of the view's
 * [MapStack] (the world base, the online map, each downloaded region), all in
 * the OpenMapTiles schema, so the exported layers draw any of them. The
 * layers are instantiated per source, but not all of them for every source:
 *
 *  - the primary source (the best one for the view, [LayerSet.FULL]) gets
 *    every layer of the style, under the style's own ids (so the navigation
 *    POI set and everything else that names a layer keeps working),
 *    including the buildings ([Buildings]: 3D or flat, one of the two
 *    visible), which only this set draws (and never from the world base,
 *    which has none);
 *  - other sources at the view's edges (the online map past a region's
 *    edge, a neighbouring region; [LayerSet.LIGHT]) get [LIGHT_IDS]: fills,
 *    water, the road network and place names; no buildings, paths, tunnels,
 *    POIs, road labels or shields; named "<source>/<layer>";
 *  - the world base under them ([LayerSet.UNDER]) gets [UNDER_IDS], land
 *    cover and water only, up to zoom [UNDER_MAX_ZOOM]: its z7 coastlines,
 *    overzoomed further, would show through the detailed data above. Under
 *    the online map it gets [LayerSet.BASE] instead: the same land and water,
 *    plus place labels ([BASE_LABEL_IDS]) at every zoom, so a city whose
 *    online tiles are slow or unreachable still shows its name rather than a
 *    blank map (labels are points and collide away where the online map
 *    labels the place too, so they add nothing where it renders).
 *
 * The trade-off: a full layer set per source would double the layers (and
 * the per-tile layout work) at every region edge. One full set plus light
 * sets keeps a view inside a region at the 56 layers of one source (60 with
 * the world base) and a view on a region's edge at 80, at most 100, while the strip
 * past the edge still shows land, water, roads and places instead of
 * nothing. When the centre crosses into the other source, that one becomes
 * the primary source (MapController re-points the layers in place, no
 * reload). MapStyleLayerCountTest measures the counts.
 *
 * Order, bottom to top: background; every source's fills and lines (world
 * base first, regions last, the primary region on top, so data on the phone
 * covers the online map and both cover the world base); the route; every
 * source's labels in the same order (the top source's are placed first, so a
 * name both have is drawn once, from the better source); the destination and
 * the puck.
 */
object OrbitStyle {
    const val ROUTE = "orbit-route"
    /** A thin, soft highlight down the centre of the route: a subtle gloss over the colour. */
    const val ROUTE_SHEEN = "orbit-route-sheen"
    const val ALTERNATES = "orbit-alternates"
    const val DESTINATION = "orbit-destination"
    const val PUCK = "orbit-puck"
    const val FEATURES = "orbit-features"
    const val PUCK_ARROW = "orbit-puck-arrow"
    const val PUCK_DOT = "orbit-puck-dot"

    /** The top-down car the drive puck shows while the user looks around (the feature's [PUCK_KIND] is [PUCK_KIND_CAR]). */
    const val PUCK_CAR = "orbit-puck-car"

    /** The puck feature property naming a car puck. */
    const val PUCK_KIND = "kind"
    const val PUCK_KIND_CAR = "car"

    /** Puck feature property: true while the position is dead-reckoned (drawn dimmed). */
    const val ESTIMATED = "estimated"
    const val BUNDLED_GLYPHS = "asset://glyphs/{fontstack}/{range}.pbf"

    /** The exported style's one vector source; its layers are the template for every source. */
    const val TEMPLATE_SOURCE = "omt"

    /** Sprite sheet of a theme; MapLibre adds .json/.png (and @2x on dense screens). */
    fun bundledSprite(theme: MapTheme) = "asset://sprites/orbit-${theme.id}"

    /** The route goes under this layer; the labels start here. */
    const val FIRST_LABEL_LAYER = "road-label"

    /** Layers drawn from an edge source ([LayerSet.LIGHT]). */
    val LIGHT_IDS: Set<String> = setOf(
        "landuse-residential", "park", "landcover-wood", "landcover-grass", "landcover-sand",
        "water", "waterway", "boundary-state",
        "road-minor-case", "road-major-case", "road-highway-case", "road-minor", "road-major", "road-highway",
        "bridge-major-case", "bridge-highway-case", "bridge-major", "bridge-highway",
        "place-minor", "place-major",
    )

    /** Layers drawn from the world base under the others ([LayerSet.UNDER]). */
    val UNDER_IDS: Set<String> = setOf("landcover-wood", "landcover-grass", "landcover-sand", "water")

    /** The world base land and water stop here (a z7 coastline is within about 2 px up to z11): overzoomed further their coarse geometry would bleed past the detailed data above. */
    const val UNDER_MAX_ZOOM = 11.0

    /**
     * Place labels the world base adds under the online map ([LayerSet.BASE]),
     * drawn at every zoom (not capped at [UNDER_MAX_ZOOM]). Labels are points,
     * not areas, so unlike the coarse land and water they never bleed past the
     * detailed data: where the online map labels a place too they collide away,
     * leaving one name. They show where it does not — a city whose online tiles
     * are slow or unreachable then still shows its own and its neighbours'
     * names instead of a blank map (the owner, online in Noida at city zoom,
     * saw a blank map when OpenFreeMap was unreachable). The coarse land and
     * water stay capped; the full degraded map (its roads and coastline) waits
     * on a render-failure signal (see the Android README, "Map sources").
     */
    val BASE_LABEL_IDS: Set<String> = setOf("place-minor", "place-major")

    /** A style ready for MapLibre and the layers its navigation map mode hides. */
    class Built(val json: String, val navigationPois: NavigationPois)

    /** A style for one [MapStack]: the JSON MapLibre loads, and the same as objects for in-place changes ([StylePlan]). */
    class Composed(val stack: MapStack, val style: JSONObject, val navigationPois: NavigationPois) {
        val json: String get() = style.toString()
        val layers: List<JSONObject> get() = style.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val sources: Map<String, JSONObject> get() = style.getJSONObject("sources").let { s -> s.keys().asSequence().associateWith { s.getJSONObject(it) } }
    }

    /**
     * OpenFreeMap's glyph server. It serves the same font stacks as the
     * bundled set ("Noto Sans Regular", "Noto Sans Bold"), with every range,
     * so labels in any script render on the online map; the ranges Orbit
     * bundles are still answered from the APK ([BundledGlyphs]).
     */
    const val OPENFREEMAP_GLYPHS = "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf"
    private const val OPENFREEMAP_HOST = "tiles.openfreemap.org"
    const val OPENFREEMAP_ATTRIBUTION =
        "<a href=\"https://openfreemap.org\">OpenFreeMap</a> · <a href=\"https://openmaptiles.org/\">© OpenMapTiles</a> · " +
            "Data from <a href=\"https://www.openstreetmap.org/copyright\">OpenStreetMap</a>"

    /** The theme's exported style: the layer template every source's layers are made from. */
    fun template(context: Context, theme: MapTheme): JSONObject =
        JSONObject(context.assets.open("styles/orbit-${theme.id}.json").bufferedReader().use { it.readText() })

    /**
     * Glyph URL: the user's setting when set; else, when the online map is
     * allowed and is OpenFreeMap's, its glyph server (for scripts the APK
     * does not bundle: Arabic, Devanagari, Thai…; CJK ideographs are drawn
     * with the phone's own font by MapLibre); else the bundled set, which
     * never touches the network. A style's glyph URL is fixed (changing it is
     * a reload: Private mode on or off), so while no online source is in the
     * stack [MapHttp] answers those requests itself ([MapHttp.onlineGlyphs]).
     */
    fun glyphs(onlineTiles: String?, userGlyphs: String): String = when {
        userGlyphs.isNotBlank() -> userGlyphs.trim()
        onlineTiles != null && isOpenFreeMap(onlineTiles) -> OPENFREEMAP_GLYPHS
        else -> BUNDLED_GLYPHS
    }

    fun isOpenFreeMap(url: String): Boolean =
        runCatching { java.net.URI(url.trim()).host?.equals(OPENFREEMAP_HOST, ignoreCase = true) == true }.getOrDefault(false)

    /** OpenFreeMap asks for its credit next to OpenMapTiles and OpenStreetMap. */
    fun onlineAttribution(style: JSONObject, url: String) {
        if (!isOpenFreeMap(url)) return
        style.optJSONObject("sources")?.optJSONObject(TEMPLATE_SOURCE)?.put("attribution", OPENFREEMAP_ATTRIBUTION)
    }

    /** Does [set] draw the template layer [id]? */
    fun draws(set: LayerSet, id: String): Boolean = when (set) {
        LayerSet.FULL -> true
        LayerSet.LIGHT -> id in LIGHT_IDS
        LayerSet.UNDER -> id in UNDER_IDS
        LayerSet.BASE -> id in UNDER_IDS || id in BASE_LABEL_IDS
    }

    /** Does [source] draw the template layer [id]? Its set's layers, but no buildings from the world base (it has none). */
    fun draws(source: StackSource, id: String): Boolean =
        draws(source.layers, id) && !(source.kind == StackSource.Kind.WORLD && id in Buildings.IDS)

    /** The id of template layer [id] drawn from [source]: the style's own for the primary source. */
    fun layerId(source: StackSource, id: String): String = if (source.layers == LayerSet.FULL) id else "${source.id}/$id"

    /**
     * The style for [stack] (pure, JVM-tested): [template] (an exported
     * theme style, not changed) with one vector source per stack source, its
     * layers per [LayerSet], and the runtime layers. With [navigating] the
     * navigation set starts hidden; [buildings3d] picks the visible building
     * layer ([Buildings]); [flyoverShadows] shows the bridge shadow ([Flyovers]).
     */
    fun compose(
        template: JSONObject,
        theme: MapTheme,
        stack: MapStack,
        glyphs: String,
        navigating: Boolean,
        buildings3d: Boolean = true,
        flyoverShadows: Boolean = true,
    ): Composed {
        val style = JSONObject(template.toString())
        style.put("glyphs", glyphs)
        // Always the sprite: a source added later (in place) may draw icons.
        style.put("sprite", bundledSprite(theme))
        val sources = style.optJSONObject("sources") ?: JSONObject().also { style.put("sources", it) }
        val templateSource = sources.optJSONObject(TEMPLATE_SOURCE)
        sources.remove(TEMPLATE_SOURCE)
        for (s in stack.sources) {
            val attribution = if (s.kind == StackSource.Kind.ONLINE && isOpenFreeMap(s.url)) OPENFREEMAP_ATTRIBUTION else templateSource?.optString("attribution")
            sources.put(
                s.id,
                JSONObject().put("type", "vector").put("url", s.url).apply { if (!attribution.isNullOrEmpty()) put("attribution", attribution) },
            )
        }
        runtimeSources(sources)

        val all = style.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val fixed = all.filter { it.optString("source", "") != TEMPLATE_SOURCE }
        val tiles = all.filter { it.optString("source", "") == TEMPLATE_SOURCE }
        val split = tiles.indexOfFirst { it.optString("id") == FIRST_LABEL_LAYER }.let { if (it < 0) tiles.size else it }
        fun instantiate(part: List<JSONObject>): List<JSONObject> = stack.sources.flatMap { s ->
            part.filter { draws(s, it.optString("id")) }.map { t ->
                JSONObject(t.toString()).put("id", layerId(s, t.optString("id"))).put("source", s.id).apply {
                    // The world base's coarse land and water are capped; its place labels ([BASE_LABEL_IDS]),
                    // which collide away where better data labels them, draw at every zoom so a city with no
                    // reachable online tiles still shows its name instead of a blank map.
                    if (s.layers == LayerSet.UNDER || (s.layers == LayerSet.BASE && t.optString("id") in UNDER_IDS)) {
                        put("maxzoom", minOf(optDouble("maxzoom", 24.0), UNDER_MAX_ZOOM))
                    }
                }
            }
        }
        val (belowLabels, onTop) = runtimeLayers(theme)
        val out = JSONArray()
        (fixed + instantiate(tiles.subList(0, split)) + belowLabels + instantiate(tiles.subList(split, tiles.size)) + onTop).forEach { out.put(it) }
        style.put("layers", out)
        val pois = NavigationPois.of(style)
        pois.applyTo(style, navigating)
        Buildings.applyTo(style, buildings3d)
        Flyovers.applyTo(style, flyoverShadows)
        return Composed(stack, style, pois)
    }

    /** [build], plus the navigation set; with [navigating] its layers start hidden. Pure (JVM-tested). */
    fun buildWithPois(style: JSONObject, theme: MapTheme, pmtilesUrl: String?, glyphs: String, navigating: Boolean): Built {
        val pois = NavigationPois.of(style)
        val json = build(style, theme, pmtilesUrl, glyphs) { pois.applyTo(it, navigating) }
        return Built(json, pois)
    }

    /**
     * The exported style over one source, as it is exported (its "omt"
     * source pointed at [pmtilesUrl]) plus the runtime layers. Pure
     * (unit-tested on the JVM). [edit] may change the result before it is
     * written out. The app composes per view instead ([compose]).
     */
    fun build(style: JSONObject, theme: MapTheme, pmtilesUrl: String?, glyphs: String, edit: (JSONObject) -> Unit = {}): String {
        style.put("glyphs", glyphs)
        // Only styles that draw icons name a sprite (not the background-only one).
        if (style.has("sprite")) style.put("sprite", bundledSprite(theme))
        val sources = style.optJSONObject("sources") ?: JSONObject().also { style.put("sources", it) }
        if (pmtilesUrl != null) sources.optJSONObject(TEMPLATE_SOURCE)?.put("url", pmtilesUrl)
        runtimeSources(sources)
        val (belowLabels, onTop) = runtimeLayers(theme)
        val layers = style.getJSONArray("layers")
        val out = JSONArray()
        var inserted = false
        for (i in 0 until layers.length()) {
            val layer = layers.getJSONObject(i)
            if (!inserted && layer.optString("id") == FIRST_LABEL_LAYER) {
                belowLabels.forEach { out.put(it) }
                inserted = true
            }
            out.put(layer)
        }
        if (!inserted) belowLabels.forEach { out.put(it) }
        onTop.forEach { out.put(it) }
        style.put("layers", out)
        edit(style)
        return style.toString()
    }

    /** The GeoJSON sources of the runtime layers (empty until data is set). */
    private fun runtimeSources(sources: JSONObject) {
        fun geojson(lineMetrics: Boolean = false) = JSONObject()
            .put("type", "geojson")
            .put("data", JSONObject().put("type", "FeatureCollection").put("features", JSONArray()))
            .apply { if (lineMetrics) put("lineMetrics", true) }
        sources.put(ROUTE, geojson(lineMetrics = true))
        sources.put(ALTERNATES, geojson())
        sources.put(DESTINATION, geojson())
        sources.put(PUCK, geojson())
        sources.put(FEATURES, geojson())
    }

    /** Runtime layers: those under the labels (route, alternates) and those on top (features, destination, puck). */
    private fun runtimeLayers(theme: MapTheme): Pair<List<JSONObject>, List<JSONObject>> {
        val night = theme == MapTheme.NIGHT
        // A deep, near-neutral casing (both themes) reads as a crisp dark channel the
        // coloured ribbon sits in: more depth than the old mid indigo day casing.
        val casing = if (night) "#06090f" else "#0d1830"
        val round = JSONObject().put("line-join", "round").put("line-cap", "round")
        fun w(a: Double, b: Double, c: Double) = JSONArray("""["interpolate",["exponential",1.5],["zoom"],10,$a,15,$b,18,$c]""")

        val belowLabels = listOf(
            JSONObject().put("id", "$ALTERNATES-casing").put("type", "line").put("source", ALTERNATES).put("layout", round)
                .put("paint", JSONObject().put("line-color", casing).put("line-width", w(5.0, 12.0, 30.0))),
            JSONObject().put("id", ALTERNATES).put("type", "line").put("source", ALTERNATES).put("layout", round)
                .put("paint", JSONObject().put("line-color", if (night) "#8a94a6" else "#94a3b8").put("line-width", w(3.0, 8.0, 24.0))),
            JSONObject().put("id", "$ROUTE-casing").put("type", "line").put("source", ROUTE).put("layout", round)
                // Always wider than the widest road below it (motorway is 28 px at z18).
                .put("paint", JSONObject().put("line-color", casing).put("line-width", w(6.0, 16.0, 38.0))),
            // Slightly narrower than before, so the dark casing shows as a crisp rim (depth).
            JSONObject().put("id", ROUTE).put("type", "line").put("source", ROUTE).put("layout", round)
                .put("paint", JSONObject().put("line-color", "#3b82f6").put("line-width", w(4.0, 11.0, 29.0))),
            // A soft, narrow white core, blurred and faint: a gloss down the middle of the
            // ribbon (a static layer — it only draws where the route is, and never animates).
            JSONObject().put("id", ROUTE_SHEEN).put("type", "line").put("source", ROUTE).put("layout", round)
                .put(
                    "paint",
                    JSONObject().put("line-color", "#ffffff").put("line-width", w(1.2, 3.4, 9.0))
                        .put("line-blur", w(0.8, 1.6, 3.0)).put("line-opacity", if (night) 0.12 else 0.16),
                ),
        )
        val onTop = listOf(
            JSONObject().put("id", FEATURES).put("type", "circle").put("source", FEATURES).put("minzoom", 11)
                .put(
                    "paint",
                    JSONObject()
                        .put("circle-radius", JSONArray("""["interpolate",["linear"],["zoom"],11,3,16,7]"""))
                        .put("circle-color", JSONArray("""["match",["get","kind"],"camera","#ef4444","toll","#f59e0b","steps","#38bdf8","footbridge","#38bdf8","underpass","#38bdf8","level_crossing","#a78bfa","#22c55e"]"""))
                        .put("circle-stroke-color", "#ffffff")
                        .put("circle-stroke-width", 1.5),
                ),
            JSONObject().put("id", "$DESTINATION-halo").put("type", "circle").put("source", DESTINATION)
                .put("paint", JSONObject().put("circle-radius", 13).put("circle-color", "#ef4444").put("circle-opacity", 0.25)),
            JSONObject().put("id", DESTINATION).put("type", "circle").put("source", DESTINATION)
                .put("paint", JSONObject().put("circle-radius", 7).put("circle-color", "#ef4444").put("circle-stroke-color", "#ffffff").put("circle-stroke-width", 2.5)),
            JSONObject().put("id", PUCK).put("type", "symbol").put("source", PUCK)
                .put(
                    "layout",
                    JSONObject()
                        // The car for a drive-mode free-look puck, else the arrow (a bearing) or the dot (none).
                        .put(
                            "icon-image",
                            JSONArray("""["case",["all",["has","bearing"],["==",["get","$PUCK_KIND"],"$PUCK_KIND_CAR"]],"$PUCK_CAR",["has","bearing"],"$PUCK_ARROW","$PUCK_DOT"]"""),
                        )
                        .put("icon-rotate", JSONArray("""["coalesce",["get","bearing"],0]"""))
                        // Rotation stays map-aligned, so the arrow turns with the map and keeps
                        // pointing along the road through a full hand-rotation. Pitch alignment is
                        // the viewport, not the map: the puck stands up as a billboard instead of
                        // lying flat on the ground, so it is never foreshortened to nothing or
                        // hidden behind the 3D buildings when the camera tilts — it stays visible,
                        // on top, at any bearing and pitch (the layer already sits above the
                        // building-3d extrusions).
                        .put("icon-rotation-alignment", "map")
                        .put("icon-pitch-alignment", "viewport")
                        .put("icon-allow-overlap", true)
                        .put("icon-ignore-placement", true),
                )
                // As the navigation HUD's puck: dimmed while the position is estimated (GPS lost).
                .put(
                    "paint",
                    JSONObject().put("icon-opacity", JSONArray("""["case",["==",["get","$ESTIMATED"],true],${PuckLook.DIMMED_ALPHA},1]""")),
                ),
        )
        return belowLabels to onTop
    }
}
