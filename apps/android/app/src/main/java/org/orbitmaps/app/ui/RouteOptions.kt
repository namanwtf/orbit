package org.orbitmaps.app.ui

/**
 * What the route preview compares between options. Counts are null when the
 * data to count them is missing (no road-features file in the pack; traffic
 * lights need a pack whose features index lists `signals`): the card then leaves them out
 * instead of showing a misleading zero.
 */
data class RouteStats(
    val durationS: Double,
    val lengthM: Double,
    val tolls: Int? = null,
    val cameras: Int? = null,
    val lights: Int? = null,
    /** The charging stations matched on the option (route order), null when the pack lists none to match. */
    val chargers: List<org.orbitmaps.app.features.RouteFeature>? = null,
)

/** Option tags in the Amap style: Recommended / Fastest / Shortest / Fewest lights / No tolls. */
object RouteOptions {
    const val RECOMMENDED = "Recommended"
    const val FASTEST = "Fastest"
    const val SHORTEST = "Shortest"
    const val FEWEST_LIGHTS = "Fewest lights"
    const val NO_TOLLS = "No tolls"

    /** At most [max] tags per option, most telling first. The first option is the router's recommendation. */
    fun tags(options: List<RouteStats>, max: Int = 2): List<List<String>> {
        val tags = options.map { mutableListOf<String>() }
        if (options.isEmpty()) return tags
        tags[0].add(RECOMMENDED)
        if (options.size < 2) return tags
        uniqueMin(options) { it.durationS }?.let { tags[it].add(FASTEST) }
        uniqueMin(options) { it.lengthM }?.let { tags[it].add(SHORTEST) }
        if (options.all { it.lights != null }) {
            val lights = options.map { it.lights!! }
            val i = uniqueMin(options) { it.lights!!.toDouble() }
            if (i != null && lights.max() - lights.min() >= 2) tags[i].add(FEWEST_LIGHTS)
        }
        if (options.all { it.tolls != null } && options.any { it.tolls!! > 0 }) {
            for ((i, o) in options.withIndex()) if (o.tolls == 0) tags[i].add(NO_TOLLS)
        }
        return tags.map { it.take(max) }
    }

    private fun uniqueMin(options: List<RouteStats>, f: (RouteStats) -> Double): Int? {
        val v = options.map(f)
        val min = v.min()
        // Ties within 1 % are no real difference: no tag.
        val near = v.count { it <= min * 1.01 + 1e-9 }
        return if (near == 1) v.indexOf(min) else null
    }
}
