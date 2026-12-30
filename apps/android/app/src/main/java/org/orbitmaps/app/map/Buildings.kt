package org.orbitmaps.app.map

import org.json.JSONObject

/**
 * 3D buildings: the exported style (apps/web/scripts/export-style.mjs, with
 * NATIVE_STYLE_OPTIONS) has two building layers on the primary source:
 *
 *  - [EXTRUDED] ("building-3d"), pale fill-extrusion blocks from
 *    OpenMapTiles' render_height / render_min_height, rising from flat at
 *    zoom 15 to full height at 16, lit by the style's `light`;
 *  - [FLAT] ("building"), the flat footprints, exported hidden;
 *
 * and, just before [EXTRUDED], the raised flyover decks ([DECK],
 * "flyover-deck"): road bridges extruded as slabs, about three storeys up for
 * an elevated road ([DeckHeight]: class, OSM level, ramp), from the tiles'
 * flyover_deck layer (packs built since infra/scripts/flyover_decks.py;
 * older packs have none and draw nothing there), with their soft shadow on
 * the ground under them ([DECK_SHADOW], a fill) and the pillars that carry
 * them ([PILLAR], from the tiles' flyover_pillar layer, packs built with
 * the rules' version 2). They go with [EXTRUDED]: shown and hidden together,
 * as does the route's ribbon on a deck (map/RouteRibbon, MapController).
 *
 * Exactly one of the building layers is visible: [EXTRUDED] while 3D buildings are [shown]
 * (on the browse map the "3D map" switch, while navigating or driving the
 * "3D buildings" setting ([Map3d.buildings]); never in battery saver), else
 * [FLAT]. Switching is a visibility flip on these two layers
 * ([MapController.setBuildings3d]), never a style reload; a style composed
 * meanwhile carries the current choice ([applyTo]). Neither layer is in the
 * edge or world-base layer sets ([OrbitStyle.LIGHT_IDS],
 * [OrbitStyle.UNDER_IDS]), and the world base never draws them, even as the
 * only source: it has no buildings.
 *
 * A style without [EXTRUDED] (an older export) keeps its flat footprints in
 * either state.
 */
object Buildings {
    const val FLAT = "building"
    const val EXTRUDED = "building-3d"

    /** The raised flyover decks: visible with [EXTRUDED]. */
    const val DECK = "flyover-deck"

    /** The decks' shadow on the ground and their pillars: visible with [EXTRUDED]. */
    const val DECK_SHADOW = "flyover-deck-shadow"
    const val PILLAR = "flyover-pillar"

    /** What goes with [EXTRUDED]: the decks, their shadow and pillars. */
    val WITH_3D: List<String> = listOf(DECK_SHADOW, PILLAR, DECK)
    val IDS: Set<String> = setOf(FLAT, EXTRUDED) + WITH_3D

    /** A building's height where the tiles give none (OpenMapTiles' own 5 m guess included): low, never a tall cube. */
    const val DEFAULT_HEIGHT_M = 4

    /** A building's height in metres, as the exported style has it (apps/web/src/map/style.ts BUILDING_HEIGHT). */
    const val HEIGHT = """["case",["==",["get","render_height"],5],4,["coalesce",["get","render_height"],4]]"""

    private const val NONE = "none"
    private const val VISIBLE = "visible"

    /** 3D buildings are drawn: the user's setting, unless battery saver (Orbit's or the system's) is on. */
    fun shown(setting: Boolean, batterySaver: Boolean): Boolean = setting && !batterySaver

    /** layout.visibility of the building layers (and the decks) [present] in a style, for 3D buildings [on] or off. */
    fun visibility(on: Boolean, present: Set<String>): Map<String, String> = buildMap {
        for (id in WITH_3D) if (id in present) put(id, if (on) VISIBLE else NONE)
        if (EXTRUDED !in present) {
            if (FLAT in present) put(FLAT, VISIBLE)
            return@buildMap
        }
        put(EXTRUDED, if (on) VISIBLE else NONE)
        if (FLAT in present) put(FLAT, if (on) NONE else VISIBLE)
    }

    /** The building layers a style JSON has (by id: the primary source's, under the style's own ids). */
    fun present(style: JSONObject): Set<String> {
        val layers = style.optJSONArray("layers") ?: return emptySet()
        return (0 until layers.length()).mapNotNull { layers.optJSONObject(it)?.optString("id")?.takeIf { id -> id in IDS } }.toSet()
    }

    /** Write [visibility] into the style JSON's layers (before it is loaded). */
    fun applyTo(style: JSONObject, on: Boolean) {
        val wanted = visibility(on, present(style))
        val layers = style.optJSONArray("layers") ?: return
        for (i in 0 until layers.length()) {
            val layer = layers.optJSONObject(i) ?: continue
            val v = wanted[layer.optString("id")] ?: continue
            val layout = layer.optJSONObject("layout") ?: JSONObject().also { layer.put("layout", it) }
            layout.put("visibility", v)
        }
    }
}
