package org.orbitmaps.app.map

import org.json.JSONObject

/**
 * Flyovers: bridges (OpenMapTiles `brunnel=bridge`: overpasses, viaducts,
 * elevated roads) read as lifted above the road beneath in the tilted
 * driving view, without 3D models. The exported style
 * (apps/web/src/map/style.ts) draws, between the ground roads and the
 * bridges:
 *
 *  - [SHADOW] ("bridge-shadow"), one blurred, translucent line under every
 *    road bridge from zoom 13, shifted a few pixels down and right on the
 *    screen, so a soft shadow shows on the road the bridge crosses;
 *  - the bridges' own casings, wider and a step lighter than a ground
 *    road's (a rim the deck stands on), with `line-sort-key` on the OSM
 *    `layer`, so the higher of two stacked bridges is drawn last.
 *
 * The route's own bridges cast the same kind of shadow ([ROUTE_SHADOW],
 * [OrbitStyle.ROUTE_RAISED_SHADOW]) where the route rides a flyover
 * (map/RouteLevels); it is switched together with [SHADOW].
 *
 * The casings cost nothing extra and always draw. The shadow is one more
 * line layer with a blur: it is [shown] except in battery saver (Orbit's
 * switch or the phone's power-save mode), like the 3D buildings, and
 * whatever Private mode is (it needs no network). Switching is a visibility
 * flip on that one layer ([MapController.setFlyoverShadows]), never a style
 * reload; a style composed meanwhile carries the current choice
 * ([applyTo]). Only the primary source's full layer set draws it (it is not
 * in [OrbitStyle.LIGHT_IDS] or [OrbitStyle.UNDER_IDS]). A style without it
 * (an older export) is left as it is.
 */
object Flyovers {
    const val SHADOW = "bridge-shadow"

    /** The route's shadow where it is on a bridge, switched with [SHADOW]. */
    const val ROUTE_SHADOW = OrbitStyle.ROUTE_RAISED_SHADOW

    /** Every shadow layer this switches. */
    val IDS: List<String> = listOf(SHADOW, ROUTE_SHADOW)

    private const val NONE = "none"
    private const val VISIBLE = "visible"

    /** Bridge shadows are drawn: always, unless battery saver (Orbit's or the system's) is on. */
    fun shown(batterySaver: Boolean): Boolean = !batterySaver

    /** layout.visibility of the shadow layer, when the style has it ([present]). */
    fun visibility(on: Boolean, present: Boolean): Map<String, String> =
        if (present) mapOf(SHADOW to if (on) VISIBLE else NONE) else emptyMap()

    /** layout.visibility of every shadow layer ([IDS]) [present] in the style. */
    fun visibilities(on: Boolean, present: Set<String>): Map<String, String> =
        IDS.filter { it in present }.associateWith { if (on) VISIBLE else NONE }

    /** Write [visibility] into the style JSON's layers (before it is loaded). */
    fun applyTo(style: JSONObject, on: Boolean) {
        val layers = style.optJSONArray("layers") ?: return
        for (i in 0 until layers.length()) {
            val layer = layers.optJSONObject(i) ?: continue
            if (layer.optString("id") !in IDS) continue
            val layout = layer.optJSONObject("layout") ?: JSONObject().also { layer.put("layout", it) }
            layout.put("visibility", if (on) VISIBLE else NONE)
        }
    }
}
