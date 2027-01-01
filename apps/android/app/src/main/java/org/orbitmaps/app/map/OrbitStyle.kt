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
 * The country borders ([Borders]) are drawn per view: the undisputed lines
 * and India's ([Borders.WORLD_ONLY]) from the world base alone, in every
 * set and at every zoom (never from the other sources, never capped at
 * [UNDER_MAX_ZOOM]); OpenStreetMap's lines on the ground ([Borders.LOCAL_IDS])
 * from the primary and the edge sources. Every source's border layers go
 * together after every source's fills and tunnels and the route's tunnel
 * level (over the land and water of all of them, under the roads), not with
 * each source's own fills: a region's water or park would otherwise cover the
 * world base's line. With one source that is the template's own order.
 *
 * The trade-off: a full layer set per source would double the layers (and
 * the per-tile layout work) at every region edge. One full set plus light
 * sets keeps a view inside a region at the 76 layers of one source (82 with
 * the world base) and a view on a region's edge at 104, at most 126, while the strip
 * past the edge still shows land, water, roads and places instead of
 * nothing. When the centre crosses into the other source, that one becomes
 * the primary source (MapController re-points the layers in place, no
 * reload). MapStyleLayerCountTest measures the counts.
 *
 * Order, bottom to top: background; every source's fills and tunnels (world
 * base first, regions last, the primary region on top, so data on the phone
 * covers the online map and both cover the world base); the route's tunnel
 * level; every source's country borders ([Borders]); every source's ground roads; the route's ground level; every
 * source's bridges, then the raised flyover decks ([Buildings.DECK]), the 3D
 * buildings and the first POIs; the route's raised level; every source's labels in the same order (the top source's
 * are placed first, so a name both have is drawn once, from the better
 * source); the destination and the puck.
 *
 * The route's three levels ([RouteLevels]) make the tilted drive map show
 * what passes over what: a flyover the route goes under draws its deck (its
 * raised slab where the pack has one, its lines and its shadow) over the route; the route's own bridges are drawn over every
 * deck, with a soft shadow of their own ([ROUTE_RAISED_SHADOW]); a tunnel
 * (an underpass tagged as one) is a continuous, dimmed line under the roads
 * that cross over it. The ground level sits under the 3D buildings (a block
 * in front of the road hides it, as it hides the road), the raised level
 * over them, as before. So that neither a block nor a flyover's deck ever
 * hides where to go, a thin, faint copy of the ground and tunnel route still
 * ahead ([ROUTE_XRAY]) is drawn over the buildings and decks, just under the
 * raised level: where nothing covers the route it lies on its own colour and
 * does not show. The thin straight line to the destination
 * (map/RouteExtras.CROW_FLY) goes just over it, for the same reason: over
 * the buildings and decks, under the rest of the raised level.
 *
 * The route still reads as one continuous line: its whole line
 * ([RouteLevels.WHOLE]) is drawn in one piece with its speed colours as one
 * line gradient ([ROUTE], [ROUTE_RAISED]; MapController sets the gradient),
 * on the raised level when its bridges and tunnels are not known (exactly
 * the old drawing, where the route always was) and on the ground level when
 * they are. A bridge is drawn again on the raised level ([ROUTE_BRIDGE] and
 * its casing and gloss) over the same colours, with flat ends, so no casing
 * rim crosses the line where it comes down. Casings are drawn per whole line
 * or stretch, never per coloured piece.
 */
object OrbitStyle {
    /** The route's whole line on the ground level, in its speed colours (a line gradient). */
    const val ROUTE = "orbit-route"
    /** A thin, soft highlight down the centre of the route: a subtle gloss over the colour. */
    const val ROUTE_SHEEN = "orbit-route-sheen"
    const val ALTERNATES = "orbit-alternates"

    /** The route's ground stretches in coloured pieces: only on a route with a tunnel (no whole line, [RouteLevels]). */
    const val ROUTE_PIECES = "orbit-route-pieces"

    /** The route's tunnel level ([RouteLevel.TUNNEL]): under the ground roads, continuous and dimmed ([TUNNEL_OPACITY]). */
    const val ROUTE_TUNNEL = "orbit-route-tunnel"
    const val ROUTE_TUNNEL_CASING = "orbit-route-tunnel-casing"

    /** The whole route on the raised level, over every bridge deck (bridges and tunnels not known): as before levels. */
    const val ROUTE_RAISED = "orbit-route-raised"
    const val ROUTE_RAISED_CASING = "orbit-route-raised-casing"
    const val ROUTE_RAISED_SHEEN = "orbit-route-raised-sheen"

    /** The route's own bridges, over every bridge deck: coloured pieces, a casing and gloss with flat ends. */
    const val ROUTE_BRIDGE = "orbit-route-bridge"
    const val ROUTE_BRIDGE_CASING = "orbit-route-bridge-casing"
    const val ROUTE_BRIDGE_SHEEN = "orbit-route-bridge-sheen"

    /** A soft shadow under the route where it really is on a bridge: it reads as lifted off the ground. */
    const val ROUTE_RAISED_SHADOW = "orbit-route-raised-shadow"

    /**
     * The route in a tunnel or underpass: one continuous line, dimmed to this, under the roads
     * that cross over it, so it reads as passing beneath them. (It was dashed: on the tilted map
     * the dashes of its stacked lines drew a ladder of stripes that read as a zebra crossing.)
     */
    const val TUNNEL_OPACITY = 0.55

    /** The route gloss's opacity by night and by day. */
    const val SHEEN_NIGHT = 0.12
    const val SHEEN_DAY = 0.16
    const val ALTERNATES_RAISED = "orbit-alternates-raised"
    const val ALTERNATES_BRIDGE_CASING = "orbit-alternates-bridge-casing"

    /** The layers that draw the route's line itself (its colour, on any level): what a route on screen is. */
    val ROUTE_LINE_IDS: List<String> = listOf(ROUTE, ROUTE_PIECES, ROUTE_TUNNEL, ROUTE_RAISED, ROUTE_BRIDGE)

    /** The route's rims, on every level: white by day while navigating ([RouteInk]), else [routeCasing]. */
    val CASING_IDS: List<String> = listOf("$ROUTE-casing", ROUTE_RAISED_CASING, ROUTE_BRIDGE_CASING, ROUTE_TUNNEL_CASING)

    /** The layers drawn in each piece's own colour ([PIECE_COLOR]); in the one route colour while navigating ([RouteInk]). */
    val PIECE_IDS: List<String> = listOf(ROUTE_PIECES, ROUTE_BRIDGE, ROUTE_TUNNEL, ROUTE_XRAY)

    /** A piece's own colour (its speed colour), as the style draws it. */
    val PIECE_COLOR: String = """["get","${RouteLevels.COLOR}"]"""

    /** The layers [MapController] gives the route's line gradient: the whole line's, on either level. */
    val GRADIENT_IDS: List<String> = listOf(ROUTE, ROUTE_RAISED)

    /**
     * The see-through route: the ground and tunnel route still ahead, thin
     * and faint over the 3D buildings and bridge decks, under the raised
     * level. A layer and its own GeoJSON source of short stretches
     * ([RouteLevels.xrayGeoJson]; [xrayFilter] keeps those past the car's
     * cell, map/TrailLayers draws that cell from the car on), so moving the
     * filter lays out only them.
     */
    const val ROUTE_XRAY = "orbit-route-xray"

    /** The see-through route's filter: the stretches in the cells after [cell] (map/RouteTrail; -1: all of them). */
    fun xrayFilter(cell: Int = -1): JSONArray = JSONArray("""[">",["get","${RouteLevels.CELL}"],$cell]""")

    /** Template layers whose ids start with these are the bridges, the tunnels and the ground roads ([slots]). */
    private const val BRIDGE_PREFIX = "bridge-"
    private const val TUNNEL_PREFIX = "tunnel-"
    private const val ROAD_PREFIX = "road-"
    const val DESTINATION = "orbit-destination"
    const val PUCK = "orbit-puck"
    const val FEATURES = "orbit-features"
    const val PUCK_ARROW = "orbit-puck-arrow"
    const val PUCK_DOT = "orbit-puck-dot"

    /** The grey dot of an old browse position (location/PositionAge): the feature's [STALE] is true. */
    const val PUCK_DOT_STALE = "orbit-puck-dot-stale"

    /** Puck feature property: true while the browse position is old (drawn as [PUCK_DOT_STALE]). */
    const val STALE = "stale"

    /** The browse dot's accuracy circle (map/MapPuck.accuracyM), drawn under the dot on the ground. */
    const val PUCK_ACCURACY = "orbit-puck-accuracy"

    /** Puck feature property: the accuracy circle's radius in screen units (dp) at zoom 0 ([accuracyPxAtZoom0]). */
    const val ACCURACY_PX0 = "acc0"

    /** Metres per screen unit at zoom 0 on the equator (512-unit world). */
    private const val METRES_PER_UNIT_Z0 = 40_075_016.686 / 512.0

    /**
     * A circle of [accuracyM] metres at latitude [lat] in screen units at zoom 0, or null for none: the
     * [PUCK_ACCURACY] layer doubles it with each zoom level, so it keeps its size on the ground.
     */
    fun accuracyPxAtZoom0(accuracyM: Double?, lat: Double): Double? {
        if (accuracyM == null || !accuracyM.isFinite() || accuracyM <= 0.0) return null
        val cos = kotlin.math.cos(Math.toRadians(lat.coerceIn(-85.0, 85.0)))
        return accuracyM / (METRES_PER_UNIT_Z0 * cos)
    }

    /**
     * The accuracy circle: a faint fill and a thin rim in the dot's colour (blue, grey while the position
     * is old), lying on the ground and as wide there as the position's accuracy at every zoom (exponential
     * base 2 from zoom 0 to 24 is exactly the map's doubling per level). Only puck features with an
     * [ACCURACY_PX0].
     */
    private fun accuracyLayer(): JSONObject {
        val colour = """["case",["==",["get","$STALE"],true],"#6B7280","#3B82F6"]"""
        return JSONObject().put("id", PUCK_ACCURACY).put("type", "circle").put("source", PUCK)
            .put("filter", JSONArray("""["has","$ACCURACY_PX0"]"""))
            .put(
                "paint",
                JSONObject()
                    .put("circle-radius", JSONArray("""["interpolate",["exponential",2],["zoom"],0,["get","$ACCURACY_PX0"],24,["*",["get","$ACCURACY_PX0"],16777216]]"""))
                    .put("circle-color", JSONArray(colour))
                    .put("circle-opacity", 0.14)
                    .put("circle-stroke-color", JSONArray(colour))
                    .put("circle-stroke-width", 1.5)
                    .put("circle-stroke-opacity", 0.6)
                    .put("circle-pitch-alignment", "map")
                    .put("circle-pitch-scale", "map"),
            )
    }

    /** The top-down car the drive puck shows while the user looks around (the feature's [PUCK_KIND] is [PUCK_KIND_CAR]). */
    const val PUCK_CAR = "orbit-puck-car"

    /** The puck feature property naming a car puck. */
    const val PUCK_KIND = "kind"
    const val PUCK_KIND_CAR = "car"

    /**
     * The puck feature property that picks the car's look while looking around a tilted map
     * (nav/CarPuckLook): set to [PUCK_CAR_LOOK_CHASE] for the standing-up 3D chase sprite, absent
     * for the flat top-down car. [PUCK_CAR_SPRITE] then names the chase sprite image id for the
     * chosen pitch×relative-yaw frame ([carSpriteImage], e.g. orbit-puck-car-p45-y090).
     */
    const val PUCK_CAR_LOOK = "carLook"
    const val PUCK_CAR_LOOK_CHASE = "chase"
    const val PUCK_CAR_SPRITE = "carSprite"

    /** The layer drawing the car puck flat on the road; the [PUCK] layer draws the arrow and the dot. */
    const val PUCK_CAR_LAYER = "orbit-puck-car-layer"

    /** The layer drawing the car puck as a standing-up 3D chase sprite, billboarded like the arrow. */
    const val PUCK_CAR_CHASE_LAYER = "orbit-puck-car-chase-layer"

    /**
     * The style image id of a chase-view car sprite (nav/CarSprite.chaseSprite) from its base name:
     * "car-p45-y090" → "orbit-puck-car-p45-y090". The same id is used to register the bitmap
     * (map/MapController) and to name it in the chase feature's [PUCK_CAR_SPRITE] property.
     */
    fun carSpriteImage(sprite: String): String = "orbit-puck-$sprite"

    /** Matches the puck feature that is the car: it has a bearing and its [PUCK_KIND] is [PUCK_KIND_CAR]. */
    internal const val CAR_FILTER = """["all",["has","bearing"],["==",["get","$PUCK_KIND"],"$PUCK_KIND_CAR"]]"""

    /** The car feature drawn flat (top-down): a car whose [PUCK_CAR_LOOK] is not [PUCK_CAR_LOOK_CHASE] (the default). */
    internal const val FLAT_CAR_FILTER = """["all",$CAR_FILTER,["!=",["get","$PUCK_CAR_LOOK"],"$PUCK_CAR_LOOK_CHASE"]]"""

    /** The car feature drawn as the standing 3D chase sprite: a car whose [PUCK_CAR_LOOK] is [PUCK_CAR_LOOK_CHASE]. */
    internal const val CHASE_CAR_FILTER = """["all",$CAR_FILTER,["==",["get","$PUCK_CAR_LOOK"],"$PUCK_CAR_LOOK_CHASE"]]"""

    /** Matches the arrow or dot puck feature: neither the car ([CAR_FILTER]) nor a keep-out box (map/LabelKeepOut). */
    internal const val ARROW_FILTER = """["all",["!",$CAR_FILTER],["!=",["get","$PUCK_KIND"],"${LabelKeepOut.KIND}"]]"""

    /**
     * The keep-out boxes (map/LabelKeepOut): transparent images, each scaled ([LabelKeepOut.SIZE_PROP]) and
     * moved on screen ([LabelKeepOut.OFFSET_PROP]) onto its area, upright and unturned in the viewport.
     * Always placed, never drawing anything, and taking part in collisions (no padding): the label layers
     * below place their names off them.
     */
    private fun keepOutLayer(): JSONObject =
        JSONObject().put("id", LabelKeepOut.LAYER).put("type", "symbol").put("source", PUCK)
            .put("filter", JSONArray("""["==",["get","$PUCK_KIND"],"${LabelKeepOut.KIND}"]"""))
            .put(
                "layout",
                JSONObject()
                    .put("icon-image", JSONArray("""["get","${LabelKeepOut.IMAGE_PROP}"]"""))
                    .put("icon-size", JSONArray("""["get","${LabelKeepOut.SIZE_PROP}"]"""))
                    .put("icon-offset", JSONArray("""["get","${LabelKeepOut.OFFSET_PROP}"]"""))
                    .put("icon-rotation-alignment", "viewport")
                    .put("icon-pitch-alignment", "viewport")
                    .put("icon-padding", 0)
                    .put("icon-allow-overlap", true)
                    .put("icon-ignore-placement", false),
            )

    /** As the navigation HUD's puck: dimmed while the position is estimated (GPS lost). */
    private fun puckPaint(): JSONObject =
        JSONObject().put("icon-opacity", JSONArray("""["case",["==",["get","$ESTIMATED"],true],${PuckLook.DIMMED_ALPHA},1]"""))

    /** Puck feature property: true while the position is dead-reckoned (drawn dimmed). */
    const val ESTIMATED = "estimated"
    const val BUNDLED_GLYPHS = "asset://glyphs/{fontstack}/{range}.pbf"

    /** The exported style's one vector source; its layers are the template for every source. */
    const val TEMPLATE_SOURCE = "omt"

    /** Sprite sheet of a theme; MapLibre adds .json/.png (and @2x on dense screens). */
    fun bundledSprite(theme: MapTheme) = "asset://sprites/orbit-${theme.id}"

    /** The route's raised level goes under this layer; the labels start here. */
    const val FIRST_LABEL_LAYER = "road-label"

    /** Layers drawn from an edge source ([LayerSet.LIGHT]). */
    val LIGHT_IDS: Set<String> = setOf(
        "landuse-residential", "park", "landcover-wood", "landcover-grass", "landcover-sand",
        "water", "waterway", "boundary-state", Borders.LOCAL, Borders.LOCAL_DISPUTED,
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

        /** The driving version of this style ([DrivingMap]), read off its browse values when first asked for. */
        val driving: DrivingMap by lazy(LazyThreadSafetyMode.NONE) { DrivingMap.of(style) }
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

    /**
     * Does [source] draw the template layer [id]? Its set's layers, but no
     * buildings from the world base (it has none); the world base's own
     * country borders ([Borders.WORLD_ONLY]) from it alone, whatever its set.
     */
    fun draws(source: StackSource, id: String): Boolean = when {
        id in Borders.WORLD_ONLY -> source.kind == StackSource.Kind.WORLD
        else -> draws(source.layers, id) && !(source.kind == StackSource.Kind.WORLD && id in Buildings.IDS)
    }

    /** The id of template layer [id] drawn from [source]: the style's own for the primary source. */
    fun layerId(source: StackSource, id: String): String = if (source.layers == LayerSet.FULL) id else "${source.id}/$id"

    /**
     * The style for [stack] (pure, JVM-tested): [template] (an exported
     * theme style, not changed) with one vector source per stack source, its
     * layers per [LayerSet], and the runtime layers. With [navigating] the
     * navigation set starts hidden; [buildings3d] picks the visible building
     * layer ([Buildings]); [flyoverShadows] shows the bridge shadow ([Flyovers]).
     * [look] recolours the template's own layers ([MapLookPaint]) and adds its
     * world ([MapWorldPaint]) before any runtime layer is added, so the route and the other overlays keep the
     * [theme]'s colours. [borders] shows that view's border layers ([Borders]).
     */
    fun compose(
        template: JSONObject,
        theme: MapTheme,
        stack: MapStack,
        glyphs: String,
        navigating: Boolean,
        buildings3d: Boolean = true,
        flyoverShadows: Boolean = true,
        look: MapLook = MapLooks.AUTO,
        borders: BorderView = Borders.EXPORTED,
    ): Composed {
        val style = MapWorldPaint.apply(MapLookPaint.apply(JSONObject(template.toString()), look), look)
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
        val (borderTiles, tiles) = all.filter { it.optString("source", "") == TEMPLATE_SOURCE }.partition { it.optString("id") in Borders.IDS }
        val at = slots(tiles.map { it.optString("id") })
        fun instantiate(part: List<JSONObject>): List<JSONObject> = stack.sources.flatMap { s ->
            part.filter { draws(s, it.optString("id")) }.map { t ->
                JSONObject(t.toString()).put("id", layerId(s, t.optString("id"))).put("source", s.id).apply {
                    // The world base's coarse land and water are capped; its place labels ([BASE_LABEL_IDS]),
                    // which collide away where better data labels them, draw at every zoom so a city with no
                    // reachable online tiles still shows its name instead of a blank map.
                    val id = t.optString("id")
                    if (id !in Borders.WORLD_ONLY && (s.layers == LayerSet.UNDER || (s.layers == LayerSet.BASE && id in UNDER_IDS))) {
                        put("maxzoom", minOf(optDouble("maxzoom", 24.0), UNDER_MAX_ZOOM))
                    }
                }
            }
        }
        val run = runtimeLayers(theme)
        val out = JSONArray()
        (
            fixed + instantiate(tiles.subList(0, at.tunnelEnd)) + run.tunnel + instantiate(borderTiles) +
                instantiate(tiles.subList(at.tunnelEnd, at.bridges)) + run.ground +
                instantiate(tiles.subList(at.bridges, at.labels)) + run.raised +
                instantiate(tiles.subList(at.labels, tiles.size)) + run.onTop
            ).forEach { out.put(it) }
        style.put("layers", out)
        val pois = NavigationPois.of(style)
        pois.applyTo(style, navigating)
        Buildings.applyTo(style, buildings3d)
        Flyovers.applyTo(style, flyoverShadows)
        Borders.applyTo(style, borders)
        // The raised flyover decks draw only from the primary source; divide its `ramp` share by that
        // pack's declared scale (an older pack that declares none reads at DeckHeight.V4_RAMP_UNITS), so
        // its ramps render at the right height. The exported divisor would under-draw an older pack's ramps.
        DeckHeight.applyRampUnits(style, DeckHeight.rampUnits(stack.primary?.deckRampUnits))
        MapWorldPaint.overlay(style, look)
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
     * (unit-tested on the JVM). [look] recolours the template's layers
     * first ([MapLookPaint]). [edit] may change the result before it is
     * written out. The app composes per view instead ([compose]).
     */
    fun build(style: JSONObject, theme: MapTheme, pmtilesUrl: String?, glyphs: String, look: MapLook = MapLooks.AUTO, edit: (JSONObject) -> Unit = {}): String {
        MapWorldPaint.apply(MapLookPaint.apply(style, look), look)
        style.put("glyphs", glyphs)
        // Only styles that draw icons name a sprite (not the background-only one).
        if (style.has("sprite")) style.put("sprite", bundledSprite(theme))
        val sources = style.optJSONObject("sources") ?: JSONObject().also { style.put("sources", it) }
        if (pmtilesUrl != null) sources.optJSONObject(TEMPLATE_SOURCE)?.put("url", pmtilesUrl)
        runtimeSources(sources)
        val run = runtimeLayers(theme)
        val layers = style.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val at = slots(layers.map { it.optString("id") })
        val out = JSONArray()
        (
            layers.subList(0, at.tunnelEnd) + run.tunnel + layers.subList(at.tunnelEnd, at.bridges) + run.ground +
                layers.subList(at.bridges, at.labels) + run.raised + layers.subList(at.labels, layers.size) + run.onTop
            ).forEach { out.put(it) }
        style.put("layers", out)
        MapWorldPaint.overlay(style, look)
        edit(style)
        return style.toString()
    }

    /**
     * Where the route's levels go among the template's layers [ids] (in
     * order): the tunnel level before [Slots.tunnelEnd] (after the last
     * tunnel layer: under every ground road), the ground level before
     * [Slots.bridges] (the first bridge layer, the bridge shadow), the raised
     * level before [Slots.labels] ([FIRST_LABEL_LAYER]). A style without
     * bridges or tunnels (the background-only one) gets them together at the
     * labels, in the same order. Pure.
     */
    fun slots(ids: List<String>): Slots {
        val labels = ids.indexOf(FIRST_LABEL_LAYER).let { if (it < 0) ids.size else it }
        val bridges = ids.indexOfFirst { it.startsWith(BRIDGE_PREFIX) }.let { if (it < 0 || it > labels) labels else it }
        val below = ids.subList(0, bridges)
        val lastTunnel = below.indexOfLast { it.startsWith(TUNNEL_PREFIX) }
        val firstRoad = below.indexOfFirst { it.startsWith(ROAD_PREFIX) }
        val tunnelEnd = when {
            lastTunnel >= 0 -> lastTunnel + 1
            firstRoad >= 0 -> firstRoad
            else -> bridges
        }
        return Slots(tunnelEnd, bridges, labels)
    }

    /** Indices into a layer list: the route's tunnel, ground and raised levels go just before each ([slots]). */
    data class Slots(val tunnelEnd: Int, val bridges: Int, val labels: Int)

    /** The route's dark rim in [theme] (the map styles' route checks measure against it). */
    fun routeCasing(theme: MapTheme): String = if (theme == MapTheme.NIGHT) "#06090f" else "#0d1830"

    /** The runtime layers by where they go: the route's three levels, and those over the labels. */
    class Runtime(val tunnel: List<JSONObject>, val ground: List<JSONObject>, val raised: List<JSONObject>, val onTop: List<JSONObject>)

    /** The GeoJSON sources of the runtime layers (empty until data is set). */
    private fun runtimeSources(sources: JSONObject) {
        fun geojson(lineMetrics: Boolean = false) = JSONObject()
            .put("type", "geojson")
            .put("data", JSONObject().put("type", "FeatureCollection").put("features", JSONArray()))
            .apply { if (lineMetrics) put("lineMetrics", true) }
        // Line metrics for the whole line's gradient (line-progress).
        sources.put(ROUTE, geojson(lineMetrics = true))
        sources.put(ROUTE_XRAY, geojson())
        sources.put(ALTERNATES, geojson())
        sources.put(DESTINATION, geojson())
        sources.put(PUCK, geojson())
        sources.put(FEATURES, geojson())
    }

    /** Filter: features of [kind] on [level] ([RouteLevels]). */
    fun on(level: RouteLevel, kind: String) =
        JSONArray("""["all",["==",["get","${RouteLevels.KIND}"],"$kind"],["==",["get","${RouteLevels.LEVEL}"],"${level.code}"]]""")

    /** Filter: the whole line or a stretch, on [level]: what a casing, a gloss or the chevrons follow. */
    fun lineOn(level: RouteLevel): JSONArray = JSONArray(
        """["all",["any",["==",["get","${RouteLevels.KIND}"],"${RouteLevels.WHOLE}"],["==",["get","${RouteLevels.KIND}"],"${RouteLevels.STRETCH}"]],""" +
            """["==",["get","${RouteLevels.LEVEL}"],"${level.code}"]]""",
    )

    /**
     * Runtime layers: the route's tunnel, ground and raised levels
     * ([RouteLevels]) and those on top (features, destination, puck). The
     * whole line draws its casing, its line gradient and its gloss in one
     * piece, with round ends ([ROUTE] on the ground, [ROUTE_RAISED] when the
     * levels are unknown); a stretch on its own level draws its casing and
     * gloss, its pieces their speed colours ([RouteLevels.COLOR]). A bridge's
     * casing and gloss have flat ends ([ROUTE_BRIDGE_CASING]): it lies over
     * the whole line's ground copy, and a round end would draw a dark rim
     * across the colour where it comes down. map/RouteExtras adds the
     * chevrons and the driven part to each level.
     */
    private fun runtimeLayers(theme: MapTheme): Runtime {
        val night = theme == MapTheme.NIGHT
        // A deep, near-neutral casing (both themes) reads as a crisp dark channel the
        // coloured ribbon sits in: more depth than the old mid indigo day casing.
        val casing = routeCasing(theme)
        val altColor = if (night) "#8a94a6" else "#94a3b8"
        val round = JSONObject().put("line-join", "round").put("line-cap", "round")
        val flat = JSONObject().put("line-join", "round").put("line-cap", "butt")
        fun w(a: Double, b: Double, c: Double) = JSONArray("""["interpolate",["exponential",1.5],["zoom"],10,$a,15,$b,18,$c]""")
        // Always wider than the widest road below it (motorway is 28 px at z18).
        fun casingWidth() = w(6.0, 16.0, 38.0)
        // Slightly narrower than the casing, so the dark casing shows as a crisp rim (depth).
        fun routeWidth() = w(4.0, 11.0, 29.0)
        fun pieceColor() = JSONArray(PIECE_COLOR)
        fun line(id: String, source: String, filter: JSONArray, paint: JSONObject, layout: JSONObject = round) =
            JSONObject().put("id", id).put("type", "line").put("source", source).put("filter", filter)
                .put("layout", JSONObject(layout.toString())).put("paint", paint)
        fun casing(id: String, filter: JSONArray, layout: JSONObject = round) =
            line(id, ROUTE, filter, JSONObject().put("line-color", casing).put("line-width", casingWidth()), layout)
        // The whole line: the route blue until MapController gives it the route's line gradient.
        fun whole(id: String, level: RouteLevel) =
            line(id, ROUTE, on(level, RouteLevels.WHOLE), JSONObject().put("line-color", "#3b82f6").put("line-width", routeWidth()))
        // Coloured pieces abut (round ends of one width over the same colours never show).
        fun pieces(id: String, level: RouteLevel) =
            line(id, ROUTE, on(level, RouteLevels.PIECE), JSONObject().put("line-color", pieceColor()).put("line-width", routeWidth()))
        // A soft, narrow white core, blurred and faint: a gloss down the middle of the
        // ribbon (a static layer: it only draws where the route is, and never animates).
        fun sheen(id: String, filter: JSONArray, layout: JSONObject = round) = line(
            id, ROUTE, filter,
            JSONObject().put("line-color", "#ffffff").put("line-width", w(1.2, 3.4, 9.0))
                .put("line-blur", w(0.8, 1.6, 3.0)).put("line-opacity", if (night) SHEEN_NIGHT else SHEEN_DAY),
            layout,
        )
        fun altCasing(id: String, filter: JSONArray, layout: JSONObject = round) =
            line(id, ALTERNATES, filter, JSONObject().put("line-color", casing).put("line-width", w(5.0, 12.0, 30.0)), layout)
        fun alt(id: String, filter: JSONArray) =
            line(id, ALTERNATES, filter, JSONObject().put("line-color", altColor).put("line-width", w(3.0, 8.0, 24.0)))

        // Under the ground roads, so a road crossing over the tunnel is drawn over it. A dim
        // rim and a continuous, dimmed line in the route's colour: the route goes on, below.
        val tunnel = listOf(
            line(
                ROUTE_TUNNEL_CASING, ROUTE, on(RouteLevel.TUNNEL, RouteLevels.STRETCH),
                JSONObject().put("line-color", casing).put("line-width", casingWidth()).put("line-opacity", 0.4),
            ),
            line(
                ROUTE_TUNNEL, ROUTE, on(RouteLevel.TUNNEL, RouteLevels.STRETCH),
                JSONObject().put("line-color", pieceColor()).put("line-width", routeWidth()).put("line-opacity", TUNNEL_OPACITY),
                flat,
            ),
        )
        // Over the ground roads, under every bridge: a flyover the route passes under covers it.
        val ground = listOf(
            altCasing("$ALTERNATES-casing", on(RouteLevel.GROUND, RouteLevels.WHOLE)),
            alt(ALTERNATES, on(RouteLevel.GROUND, RouteLevels.WHOLE)),
            casing("$ROUTE-casing", lineOn(RouteLevel.GROUND)),
            whole(ROUTE, RouteLevel.GROUND),
            pieces(ROUTE_PIECES, RouteLevel.GROUND),
            sheen(ROUTE_SHEEN, lineOn(RouteLevel.GROUND)),
        )
        // Over every bridge deck and the 3D buildings, where the whole route used to be.
        val raised = listOf(
            // First, the see-through route: about 40 % of the route's width, in its colour,
            // faint; no casing, gloss or chevrons. A block or a deck in front of the ground
            // route shows it faintly; the solid route under a deck still reads "passes under".
            // Its stretches abut with flat ends: the faint line has no darker joints.
            line(
                ROUTE_XRAY, ROUTE_XRAY, xrayFilter(),
                JSONObject().put("line-color", pieceColor()).put("line-width", w(1.6, 4.4, 11.6)).put("line-opacity", 0.4),
                flat,
            ),
            altCasing("$ALTERNATES_RAISED-casing", on(RouteLevel.RAISED, RouteLevels.WHOLE)),
            altCasing(ALTERNATES_BRIDGE_CASING, on(RouteLevel.RAISED, RouteLevels.STRETCH), flat),
            alt(ALTERNATES_RAISED, lineOn(RouteLevel.RAISED)),
            // As the bridges' own shadow (Flyovers): blurred, shifted down and right on the screen.
            line(
                ROUTE_RAISED_SHADOW, ROUTE,
                JSONArray(
                    """["all",["==",["get","${RouteLevels.KIND}"],"${RouteLevels.STRETCH}"],["==",["get","${RouteLevels.LEVEL}"],"${RouteLevel.RAISED.code}"],""" +
                        """["==",["get","${RouteLevels.BRIDGE}"],true]]""",
                ),
                JSONObject().put("line-color", "#000000").put("line-opacity", if (night) 0.5 else 0.32)
                    .put("line-width", w(7.0, 18.0, 44.0))
                    .put("line-blur", JSONArray("""["interpolate",["linear"],["zoom"],13,1,15,3,18,8]"""))
                    .put("line-translate", JSONArray("""["interpolate",["linear"],["zoom"],13,["literal",[0.5,1]],15,["literal",[1.5,3]],18,["literal",[3,7]]]"""))
                    .put("line-translate-anchor", "viewport"),
                flat,
            ).put("minzoom", 13),
            casing(ROUTE_RAISED_CASING, on(RouteLevel.RAISED, RouteLevels.WHOLE)),
            casing(ROUTE_BRIDGE_CASING, on(RouteLevel.RAISED, RouteLevels.STRETCH), flat),
            whole(ROUTE_RAISED, RouteLevel.RAISED),
            pieces(ROUTE_BRIDGE, RouteLevel.RAISED),
            sheen(ROUTE_RAISED_SHEEN, on(RouteLevel.RAISED, RouteLevels.WHOLE)),
            sheen(ROUTE_BRIDGE_SHEEN, on(RouteLevel.RAISED, RouteLevels.STRETCH), flat),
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
            // A rough browse position's accuracy circle, under the dot (map/MapPuck.accuracyM).
            accuracyLayer(),
            // Invisible boxes over the follow car's compass ring and the drive screen's panels, placed
            // before every label layer below so that names keep off them (map/LabelKeepOut).
            keepOutLayer(),
            JSONObject().put("id", PUCK).put("type", "symbol").put("source", PUCK)
                .put("filter", JSONArray(ARROW_FILTER))
                .put(
                    "layout",
                    JSONObject()
                        // The arrow (a bearing) or the dot (none), the grey dot for an old position; the car has its own layer below.
                        .put("icon-image", JSONArray("""["case",["==",["get","$STALE"],true],"$PUCK_DOT_STALE",["has","bearing"],"$PUCK_ARROW","$PUCK_DOT"]"""))
                        .put("icon-rotate", JSONArray("""["coalesce",["get","bearing"],0]"""))
                        // Rotation stays map-aligned, so the arrow turns with the map and keeps
                        // pointing along the road through a full hand-rotation. Pitch alignment is
                        // the viewport, not the map: the arrow stands up as a billboard instead of
                        // lying flat on the ground, so it is never foreshortened to nothing or
                        // hidden behind the 3D buildings when the camera tilts — it stays visible,
                        // on top, at any bearing and pitch (the layer already sits above the
                        // building-3d extrusions).
                        .put("icon-rotation-alignment", "map")
                        .put("icon-pitch-alignment", "viewport")
                        // Always drawn, and names keep off it (they are placed after it).
                        .put("icon-allow-overlap", true)
                        .put("icon-ignore-placement", false),
                )
                .put("paint", puckPaint()),
            // The ground-plane car lies flat on the road (pitch alignment = map) and turns with its
            // bearing (rotation alignment = map), like the compass ring drawn around it, so a tilted,
            // orbited map foreshortens and turns it exactly as it does the road under it: it stays glued
            // to the road and points the right way at every camera orbit and tilt, and never reads as a
            // detached cutout. It is the one look the map-puck car takes now (nav/CarPuckLook): a car
            // feature with no [PUCK_CAR_LOOK]. The standing chase billboard below is retired/dormant.
            JSONObject().put("id", PUCK_CAR_LAYER).put("type", "symbol").put("source", PUCK)
                .put("filter", JSONArray(FLAT_CAR_FILTER))
                .put(
                    "layout",
                    JSONObject()
                        .put("icon-image", PUCK_CAR)
                        .put("icon-rotate", JSONArray("""["coalesce",["get","bearing"],0]"""))
                        .put("icon-rotation-alignment", "map")
                        .put("icon-pitch-alignment", "map")
                        .put("icon-allow-overlap", true)
                        .put("icon-ignore-placement", false),
                )
                .put("paint", puckPaint()),
            // The 3D chase car (retired/dormant, nav/CarPuckLook): an upright screen billboard (pitch and
            // rotation alignment both = viewport, icon-rotate 0) whose facing was baked into the chosen
            // pitch×relative-yaw frame ([PUCK_CAR_SPRITE]). A flat picture stood up to the screen cannot
            // sit on the road as the camera orbits, so it read as a detached cutout that swivelled and
            // snapped between frames (owner ws413); the ground-plane car above replaced it. The layer is
            // kept defined (no feature selects it, and its frames are no longer bundled, map/MapController)
            // so the rendering path stays documented and the change is self-contained.
            JSONObject().put("id", PUCK_CAR_CHASE_LAYER).put("type", "symbol").put("source", PUCK)
                .put("filter", JSONArray(CHASE_CAR_FILTER))
                .put(
                    "layout",
                    JSONObject()
                        .put("icon-image", JSONArray("""["get","$PUCK_CAR_SPRITE"]"""))
                        .put("icon-rotate", 0)
                        .put("icon-rotation-alignment", "viewport")
                        .put("icon-pitch-alignment", "viewport")
                        .put("icon-allow-overlap", true)
                        .put("icon-ignore-placement", false),
                )
                .put("paint", puckPaint()),
        )
        return Runtime(tunnel, ground, raised, onTop)
    }
}
