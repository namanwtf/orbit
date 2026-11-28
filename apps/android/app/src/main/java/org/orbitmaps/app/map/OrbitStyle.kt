package org.orbitmaps.app.map

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.nav.PuckLook
import java.io.File

enum class MapTheme(val id: String) { NIGHT("night"), DAY("day") }

/**
 * Builds the MapLibre style for a theme from the JSON exported out of the web
 * tokens (apps/web/scripts/export-style.mjs → assets/styles/), points it at
 * the downloaded region pack, the glyphs and the theme's bundled sprite sheet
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

    /** Map style for [theme]. [pmtiles] null → background-only style (no pack installed yet). */
    fun load(context: Context, theme: MapTheme, pmtiles: File?, glyphsUrl: String, navigating: Boolean): Built {
        val name = if (pmtiles != null) "styles/orbit-${theme.id}.json" else "styles/orbit-${theme.id}-nobasemap.json"
        val style = JSONObject(context.assets.open(name).bufferedReader().use { it.readText() })
        return buildWithPois(style, theme, pmtiles?.let { "pmtiles://file://${it.absolutePath}" }, glyphsUrl.ifBlank { BUNDLED_GLYPHS }, navigating)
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
