package org.orbitmaps.app.drive

import org.orbitmaps.app.features.RouteFeature

/**
 * The essentials on the road ahead, surfaced compactly: the nearest fuel, the
 * nearest charging and the nearest rest/food stop. These come from the same
 * features free drive already matched along the heading ([FreeAhead.select]),
 * so cruise adds no new scan — it only picks the one nearest of each essential
 * kind and trims the set to what the tuning allows (battery saver keeps just
 * the single nearest). Nearest first.
 */
object CruiseEssentials {
    enum class Kind { FUEL, CHARGING, REST }

    private fun kindOf(featureKind: String): Kind? = when (featureKind) {
        "fuel" -> Kind.FUEL
        "charging" -> Kind.CHARGING
        "services", "rest_area" -> Kind.REST
        else -> null
    }

    /**
     * From [ahead] (the free-drive features, nearest first), the nearest of each
     * essential kind within [rangeM], capped to [max] rows overall, nearest first.
     * [ahead] is expected already sorted by distance (as [FreeAhead.select] returns it).
     */
    fun select(ahead: List<RouteFeature>, rangeM: Double, max: Int): List<CruiseEssential> {
        if (max <= 0) return emptyList()
        val seen = HashSet<Kind>()
        val out = ArrayList<CruiseEssential>(3)
        for (f in ahead) {
            if (f.at > rangeM) continue
            val kind = kindOf(f.feature.kind) ?: continue
            if (!seen.add(kind)) continue
            out += CruiseEssential(kind, f.feature.label.trim(), f.at)
        }
        out.sortBy { it.distanceM }
        return if (out.size > max) out.subList(0, max).toList() else out
    }
}

/** One essential on the road ahead: its kind, its name (may be empty), and how far ahead (m). */
data class CruiseEssential(val kind: CruiseEssentials.Kind, val name: String, val distanceM: Double)
