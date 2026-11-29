package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject

/**
 * How to turn the live style into another composition of the same theme
 * without reloading it (pure, unit-tested): which layers and sources to
 * remove, which to add, and where each new layer goes. The camera, the
 * GeoJSON sources (route, puck…) and every layer that stays are not touched,
 * so nothing flashes; MapLibre keeps the tiles of a source that stays even
 * when its layers change (the online map turning from an edge source into
 * the primary one re-lays out the tiles it already has).
 *
 * Layers are matched by id and content ([signature], visibility aside:
 * the navigation map mode flips that in place). A layer that stays but would
 * be out of order is removed and added again: the layers kept are a longest
 * common subsequence of the two orders, so a re-pointing moves as few as
 * possible. New layers are added top-down from the end, each below the next
 * layer of the new order (already in place), so layers added by others on
 * top (the transit journey) stay on top.
 */
class StylePlan private constructor(
    /** Layer ids to remove first. */
    val removeLayers: List<String>,
    /** Then these sources (no layer uses them any more). */
    val removeSources: List<String>,
    /** Then these sources are added (id → source JSON). */
    val addSources: List<Pair<String, JSONObject>>,
    /** Then these layers, in this order, each below the layer named (null: on top). */
    val addLayers: List<Pair<JSONObject, String?>>,
    /** Only vector sources change: a GeoJSON source is never re-created in place (its data would be lost). */
    val sourcesAreTiles: Boolean,
) {
    val isEmpty: Boolean get() = removeLayers.isEmpty() && removeSources.isEmpty() && addSources.isEmpty() && addLayers.isEmpty()

    companion object {
        fun of(
            oldLayers: List<JSONObject>,
            oldSources: Map<String, JSONObject>,
            newLayers: List<JSONObject>,
            newSources: Map<String, JSONObject>,
        ): StylePlan {
            val changedSources = newSources.filter { (id, s) -> oldSources[id]?.let { canonical(it) } != canonical(s) }.keys
            val oldSig = oldLayers.map { it.optString("id") to signature(it) }
            // A layer on a re-created source is re-created with it (a source in use cannot be removed).
            val newSig = newLayers.map { l -> l.optString("id") to signature(l) + if (l.optString("source") in changedSources) "#new" else "" }
            val kept = lcs(oldSig, newSig).toSet()

            val removeLayers = oldSig.filter { it !in kept }.map { it.first }
            val removeSources = oldSources.keys.filter { it !in newSources || it in changedSources }
            val addSources = newSources.filterKeys { it in changedSources }.map { it.key to it.value }

            val adds = ArrayList<Pair<JSONObject, String?>>()
            for (i in newLayers.indices.reversed()) {
                if (newSig[i] in kept) continue
                adds.add(newLayers[i] to newSig.getOrNull(i + 1)?.first)
            }
            val tilesOnly = addSources.all { it.second.optString("type") == "vector" } &&
                removeSources.all { oldSources[it]?.optString("type") == "vector" }
            return StylePlan(removeLayers, removeSources, addSources, adds, tilesOnly)
        }

        /** A layer's content without its visibility, independent of key order. */
        fun signature(layer: JSONObject): String {
            val copy = JSONObject(layer.toString())
            copy.optJSONObject("layout")?.let { l ->
                l.remove("visibility")
                if (l.length() == 0) copy.remove("layout")
            }
            return canonical(copy)
        }

        /** JSON text with object keys sorted. */
        fun canonical(v: Any?): String = when (v) {
            is JSONObject -> v.keys().asSequence().sorted().joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonical(v.opt(it)) }
            is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canonical(v.opt(it)) }
            is String -> JSONObject.quote(v)
            null, JSONObject.NULL -> "null"
            is Number -> JSONObject.numberToString(v)
            else -> v.toString()
        }

        /** Longest common subsequence of two lists of distinct items. */
        private fun <T> lcs(a: List<T>, b: List<T>): List<T> {
            val n = a.size
            val m = b.size
            val dp = Array(n + 1) { IntArray(m + 1) }
            for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
                dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
            }
            val out = ArrayList<T>()
            var i = 0
            var j = 0
            while (i < n && j < m) {
                when {
                    a[i] == b[j] -> { out.add(a[i]); i++; j++ }
                    dp[i + 1][j] >= dp[i][j + 1] -> i++
                    else -> j++
                }
            }
            return out
        }
    }
}
