package org.orbitmaps.app.map

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.nav.PuckLook
import org.orbitmaps.app.packs.PackKind

enum class MapTheme(val id: String) { NIGHT("night"), DAY("day") }

/**
 * Builds the MapLibre style for a theme from the JSON exported out of the web
 * tokens (apps/web/scripts/export-style.mjs → assets/styles/), points its
 * vector source at the [Basemap] (the downloaded region's PMTiles, or the
 * online world map outside downloaded regions), the glyphs and the theme's
 * bundled sprite sheet
 * (POI badges and road shields, apps/web/scripts/export-sprites.mjs →
 * assets/sprites/), and adds Orbit's runtime layers
 * (route, alternates, destination, position puck, road features) so that a
 * theme switch is a single setStyle with nothing to re-create by hand.
 * While navigating, the style is loaded with the navigation map mode's
 * point-of-interest layers already hidden ([NavigationPois]).
 */
object OrbitStyle {
    const val ROUTE = "orbit-route"
    const val ALTERNATES = "orbit-alternates"
    const val DESTINATION = "orbit-destination"
    const val PUCK = "orbit-puck"
    const val FEATURES = "orbit-features"
    const val PUCK_ARROW = "orbit-puck-arrow"
    const val PUCK_DOT = "orbit-puck-dot"

    /** Puck feature property: true while the position is dead-reckoned (drawn dimmed). */
    const val ESTIMATED = "estimated"
    const val BUNDLED_GLYPHS = "asset://glyphs/{fontstack}/{range}.pbf"

    /** Sprite sheet of a theme; MapLibre adds .json/.png (and @2x on dense screens). */
    fun bundledSprite(theme: MapTheme) = "asset://sprites/orbit-${theme.id}"

    private const val FIRST_LABEL_LAYER = "road-label"

    /** A style ready for MapLibre and the layers its navigation map mode hides. */
    class Built(val json: String, val navigationPois: NavigationPois)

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

    /** Map style for [theme] over [basemap] ([Basemap.None]: background only, nothing installed and nothing online). */
    fun load(context: Context, theme: MapTheme, basemap: Basemap, glyphsUrl: String, navigating: Boolean): Built {
        val name = if (basemap is Basemap.None) "styles/orbit-${theme.id}-nobasemap.json" else "styles/orbit-${theme.id}.json"
        val style = JSONObject(context.assets.open(name).bufferedReader().use { it.readText() })
        if (basemap is Basemap.Online) onlineAttribution(style, basemap.tileJsonUrl)
        return buildWithPois(style, theme, tilesUrl(basemap), glyphs(basemap, glyphsUrl), navigating)
    }

    /** The "omt" source URL for [basemap]: the PMTiles file, the TileJSON, or none. */
    fun tilesUrl(basemap: Basemap): String? = when (basemap) {
        is Basemap.Local -> basemap.region.file(PackKind.MAP)?.let { "pmtiles://file://${it.absolutePath}" }
        is Basemap.Online -> basemap.tileJsonUrl
        Basemap.None -> null
    }

    /**
     * Glyph URL: the user's setting when set; else, on OpenFreeMap's online
     * map, its glyph server (for scripts the APK does not bundle: Arabic,
     * Devanagari, Thai…; CJK ideographs are drawn with the phone's own font
     * by MapLibre); else the bundled set, which never touches the network.
     */
    fun glyphs(basemap: Basemap, userGlyphs: String): String = when {
        userGlyphs.isNotBlank() -> userGlyphs.trim()
        basemap is Basemap.Online && isOpenFreeMap(basemap.tileJsonUrl) -> OPENFREEMAP_GLYPHS
        else -> BUNDLED_GLYPHS
    }

    fun isOpenFreeMap(url: String): Boolean =
        runCatching { java.net.URI(url.trim()).host?.equals(OPENFREEMAP_HOST, ignoreCase = true) == true }.getOrDefault(false)

    /** OpenFreeMap asks for its credit next to OpenMapTiles and OpenStreetMap. */
    fun onlineAttribution(style: JSONObject, url: String) {
        if (!isOpenFreeMap(url)) return
        style.optJSONObject("sources")?.optJSONObject("omt")?.put("attribution", OPENFREEMAP_ATTRIBUTION)
    }

    /** [build], plus the navigation set; with [navigating] its layers start hidden. Pure (JVM-tested). */
    fun buildWithPois(style: JSONObject, theme: MapTheme, pmtilesUrl: String?, glyphs: String, navigating: Boolean): Built {
        val pois = NavigationPois.of(style)
        val json = build(style, theme, pmtilesUrl, glyphs) { pois.applyTo(it, navigating) }
        return Built(json, pois)
    }

    /** Pure JSON transformation (unit-tested on the JVM). [edit] may change the result before it is written out. */
    fun build(style: JSONObject, theme: MapTheme, pmtilesUrl: String?, glyphs: String, edit: (JSONObject) -> Unit = {}): String {
        style.put("glyphs", glyphs)
        // Only styles that draw icons name a sprite (not the background-only one).
        if (style.has("sprite")) style.put("sprite", bundledSprite(theme))
        val sources = style.optJSONObject("sources") ?: JSONObject().also { style.put("sources", it) }
        if (pmtilesUrl != null) sources.optJSONObject("omt")?.put("url", pmtilesUrl)

        fun geojson(lineMetrics: Boolean = false) = JSONObject()
            .put("type", "geojson")
            .put("data", JSONObject().put("type", "FeatureCollection").put("features", JSONArray()))
            .apply { if (lineMetrics) put("lineMetrics", true) }
        sources.put(ROUTE, geojson(lineMetrics = true))
        sources.put(ALTERNATES, geojson())
        sources.put(DESTINATION, geojson())
        sources.put(PUCK, geojson())
        sources.put(FEATURES, geojson())

        val night = theme == MapTheme.NIGHT
        val casing = if (night) "#06090f" else "#1e3a8a"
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
            JSONObject().put("id", ROUTE).put("type", "line").put("source", ROUTE).put("layout", round)
                .put("paint", JSONObject().put("line-color", "#3b82f6").put("line-width", w(4.0, 12.0, 31.0))),
        )
        val onTop = listOf(
            JSONObject().put("id", FEATURES).put("type", "circle").put("source", FEATURES).put("minzoom", 11)
                .put(
                    "paint",
                    JSONObject()
                        .put("circle-radius", JSONArray("""["interpolate",["linear"],["zoom"],11,3,16,7]"""))
                        .put("circle-color", JSONArray("""["match",["get","kind"],"camera","#ef4444","toll","#f59e0b","#22c55e"]"""))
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
                        .put("icon-image", JSONArray("""["case",["has","bearing"],"$PUCK_ARROW","$PUCK_DOT"]"""))
                        .put("icon-rotate", JSONArray("""["coalesce",["get","bearing"],0]"""))
                        .put("icon-rotation-alignment", "map")
                        .put("icon-pitch-alignment", "map")
                        .put("icon-allow-overlap", true)
                        .put("icon-ignore-placement", true),
                )
                // As the navigation HUD's puck: dimmed while the position is estimated (GPS lost).
                .put(
                    "paint",
                    JSONObject().put("icon-opacity", JSONArray("""["case",["==",["get","$ESTIMATED"],true],${PuckLook.DIMMED_ALPHA},1]""")),
                ),
        )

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
}
