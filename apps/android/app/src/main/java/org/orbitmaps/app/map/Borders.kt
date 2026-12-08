package org.orbitmaps.app.map

import org.json.JSONObject

/**
 * Which country borders the map draws (Settings > Map > Borders). The
 * exported style (apps/web/src/map/style.ts, borderLayers) has four line
 * layers; a view shows some of them and hides the rest:
 *
 *  - [BorderView.LOCAL]: OpenStreetMap's country lines as they are on the
 *    ground, from the region packs and the online map ([LOCAL],
 *    [LOCAL_DISPUTED]: a stretch the data marks `disputed=1`, such as a line
 *    of control, dashed);
 *  - [BorderView.INDIA]: India's borders as its official maps draw them: the
 *    world base's undisputed country lines ([COUNTRY]) and the lines India's
 *    map adds to them ([INDIA]: its claim lines, the world base's
 *    `boundary_view` layer). No de facto line India's map does not show;
 *  - [BorderView.NEUTRAL]: the undisputed country lines only ([COUNTRY]); a
 *    disputed stretch is left open.
 *
 * [COUNTRY] and [INDIA] come from the bundled world base only, at every zoom
 * ([WORLD_ONLY]; OrbitStyle draws them from no other source): Natural
 * Earth's lines, the same on the online map, in a region and offline. Without
 * a bundled world base those two views draw no country line. The local layers
 * are drawn from the primary and edge sources like the state lines.
 *
 * A switch is a visibility flip on these layers ([MapController.setBorders]),
 * never a style reload; a style composed meanwhile carries the view
 * ([applyTo]). docs/data-sources.md, "India's borders", has the data and why.
 */
enum class BorderView(val id: String, val label: String, val detail: String) {
    LOCAL("local", "Local view", "Country lines as mapped on the ground (OpenStreetMap); disputed stretches dashed."),
    INDIA("india", "India view", "India's borders as official maps in India show them, its claimed areas included."),
    NEUTRAL("neutral", "Neutral", "Only borders no country disputes; disputed stretches are left open."),
    ;

    companion object {
        fun byId(id: String?): BorderView? = entries.firstOrNull { it.id == id }
    }
}

object Borders {
    /** Undisputed country lines: the world base's admin_level 2 lines. */
    const val COUNTRY = "boundary-country"

    /** The country lines India's map adds (the world base's boundary_view layer, view IN). */
    const val INDIA = "boundary-country-india"

    /** OpenStreetMap's undisputed country lines on the ground. */
    const val LOCAL = "boundary-country-local"

    /** OpenStreetMap's disputed country lines on the ground, dashed. */
    const val LOCAL_DISPUTED = "boundary-disputed-local"

    /** Drawn from the world base alone, at every zoom (OrbitStyle.draws). */
    val WORLD_ONLY: Set<String> = setOf(COUNTRY, INDIA)

    /** Drawn from the primary and the edge sources (OrbitStyle.LIGHT_IDS). */
    val LOCAL_IDS: Set<String> = setOf(LOCAL, LOCAL_DISPUTED)

    val IDS: Set<String> = WORLD_ONLY + LOCAL_IDS

    /** The view the exported style starts in (style.ts NATIVE_STYLE_OPTIONS). */
    val EXPORTED = BorderView.NEUTRAL

    private const val NONE = "none"
    private const val VISIBLE = "visible"
    private const val INDIA_CODE = "IN"

    /** The template layers [view] shows. */
    fun shown(view: BorderView): Set<String> = when (view) {
        BorderView.LOCAL -> LOCAL_IDS
        BorderView.INDIA -> setOf(COUNTRY, INDIA)
        BorderView.NEUTRAL -> setOf(COUNTRY)
    }

    /** The template layer a style layer id is an instance of ("omt-world/boundary-country" → "boundary-country"). */
    fun templateId(layerId: String): String = layerId.substringAfterLast('/')

    /** layout.visibility of each border layer among [layerIds] (every source's instances) for [view]. */
    fun visibility(view: BorderView, layerIds: Collection<String>): Map<String, String> {
        val on = shown(view)
        return layerIds.mapNotNull { id -> templateId(id).takeIf { it in IDS }?.let { id to if (it in on) VISIBLE else NONE } }.toMap()
    }

    /** Write [visibility] into the style JSON's layers (before it is loaded). */
    fun applyTo(style: JSONObject, view: BorderView) {
        val layers = style.optJSONArray("layers") ?: return
        for (i in 0 until layers.length()) {
            val layer = layers.optJSONObject(i) ?: continue
            val id = layer.optString("id")
            if (templateId(id) !in IDS) continue
            val layout = layer.optJSONObject("layout") ?: JSONObject().also { layer.put("layout", it) }
            layout.put("visibility", if (templateId(id) in shown(view)) VISIBLE else NONE)
        }
    }

    /**
     * The view before the user picks one: [BorderView.INDIA] when the phone
     * is in India or set up for it (the mobile network's country, the SIM's
     * or the language setting's region is IN: maps shown in India must draw
     * its borders as its official maps do), else [BorderView.LOCAL]. Read on
     * the phone only (no permission, nothing sent).
     */
    fun defaultView(network: String?, sim: String?, locale: String?): BorderView =
        if (listOf(network, sim, locale).any { it?.trim().equals(INDIA_CODE, ignoreCase = true) }) BorderView.INDIA else BorderView.LOCAL
}
