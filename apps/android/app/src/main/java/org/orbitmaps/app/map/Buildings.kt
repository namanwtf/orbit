package org.orbitmaps.app.map

import org.json.JSONObject

/**
 * 3D buildings: the exported style (apps/web/scripts/export-style.mjs, with
 * NATIVE_STYLE_OPTIONS) has two building layers on the primary source:
 *
 *  - [EXTRUDED] ("building-3d"), pale fill-extrusion blocks from
 *    OpenMapTiles' render_height / render_min_height, rising from flat at
 *    zoom 15 to full height at 16, lit by the style's `light`;
 *  - [FLAT] ("building"), the flat footprints, exported hidden.
 *
 * Exactly one of them is visible: [EXTRUDED] while 3D buildings are [shown]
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
    val IDS: Set<String> = setOf(FLAT, EXTRUDED)

    private const val NONE = "none"
    private const val VISIBLE = "visible"

    /** 3D buildings are drawn: the user's setting, unless battery saver (Orbit's or the system's) is on. */
    fun shown(setting: Boolean, batterySaver: Boolean): Boolean = setting && !batterySaver

    /** layout.visibility of the building layers [present] in a style, for 3D buildings [on] or off. */
    fun visibility(on: Boolean, present: Set<String>): Map<String, String> {
        if (EXTRUDED !in present) return if (FLAT in present) mapOf(FLAT to VISIBLE) else emptyMap()
        return buildMap {
            put(EXTRUDED, if (on) VISIBLE else NONE)
            if (FLAT in present) put(FLAT, if (on) NONE else VISIBLE)
        }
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
