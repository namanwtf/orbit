package org.orbitmaps.app.map

import org.json.JSONObject

/**
 * Navigation map mode: the point-of-interest layers hidden while navigating,
 * and the visibility each of them has otherwise. With them hidden, the map the
 * follow camera shows is roads, the route and a curated, zoom-tiered set of
 * landmarks a driver steers by — transit hubs, hospitals, places of worship,
 * schools, large destinations and the driver's own stops (the style's
 * "poi-drive-*" layers stay) — and MapLibre places and draws fewer symbols on
 * every frame.
 *
 * The set comes from the style itself: apps/web/scripts/export-style.mjs
 * writes the web style's NAV_HIDDEN_LAYERS into
 * metadata["orbit:navigation-hidden-layers"]. A style without that entry
 * (an older export) falls back to every "poi-z<tier>" layer, which is the
 * same rule (one layer per zoom tier, the driving set in "poi-drive-z<tier>").
 * Only layers the style really has are listed.
 *
 * Switching is a layout change on a few layers (MapController), never a
 * style reload; a style loaded while navigating starts with them hidden
 * ([applyTo]).
 */
class NavigationPois private constructor(
    /** Layer id to its visibility outside navigation ("visible" unless the style says otherwise), in style order. */
    val restore: Map<String, String>,
) {
    val layerIds: Set<String> get() = restore.keys

    /** layout.visibility per hidden layer: "none" while [navigating], else what the style had. */
    fun visibility(navigating: Boolean): Map<String, String> =
        if (navigating) restore.mapValues { NONE } else restore

    /** Write [visibility] into the style JSON's layers (before it is loaded). */
    fun applyTo(style: JSONObject, navigating: Boolean) {
        val wanted = visibility(navigating)
        val layers = style.optJSONArray("layers") ?: return
        for (i in 0 until layers.length()) {
            val layer = layers.optJSONObject(i) ?: continue
            val v = wanted[layer.optString("id")] ?: continue
            val layout = layer.optJSONObject("layout") ?: JSONObject().also { layer.put("layout", it) }
            layout.put("visibility", v)
        }
    }

    override fun equals(other: Any?): Boolean = other is NavigationPois && other.restore == restore

    override fun hashCode(): Int = restore.hashCode()

    override fun toString(): String = "NavigationPois($restore)"

    companion object {
        const val METADATA_KEY = "orbit:navigation-hidden-layers"
        private const val NONE = "none"
        private const val VISIBLE = "visible"
        private val POI_TIER = Regex("poi-z\\d+")

        /** No layers (a style without points of interest, or none loaded yet). */
        val EMPTY = NavigationPois(emptyMap())

        /** The hidden set of [style] (a MapLibre style JSON, as exported or as built by [OrbitStyle]). */
        fun of(style: JSONObject): NavigationPois {
            val layers = style.optJSONArray("layers") ?: return EMPTY
            val listed = style.optJSONObject("metadata")?.optJSONArray(METADATA_KEY)?.let { a ->
                (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotEmpty) }.toSet()
            }
            val out = LinkedHashMap<String, String>()
            for (i in 0 until layers.length()) {
                val layer = layers.optJSONObject(i) ?: continue
                val id = layer.optString("id")
                val hidden = if (listed != null) id in listed else layer.optString("type") == "symbol" && POI_TIER.matches(id)
                if (!hidden) continue
                out[id] = layer.optJSONObject("layout")?.optString("visibility")?.takeIf { it == NONE } ?: VISIBLE
            }
            return if (out.isEmpty()) EMPTY else NavigationPois(out)
        }
    }
}
