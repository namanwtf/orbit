package org.orbitmaps.app.ev

import org.orbitmaps.app.format.Units
import org.orbitmaps.app.search.categories.SearchCategory

/** Words of the electric-car estimate in the route preview and on the highway card, kept apart from the drawing so they are unit-tested. */
object EvText {
    /** The kind of a charging station added as a stop (as the category search adds one), so the trip's charging stops are known. */
    val STOP_KIND: String = SearchCategory.EV_CHARGING.placeLabel

    const val MISSING = "Electric car: add your range and charge in Settings › Vehicle and trips."

    /**
     * "Charge on arrival: about 34%" / "Charge at Ionity Hub: about 18%" / "Needs a charge on the way" /
     * "Charge is below your safety margin; nearest charger 3.0 km".
     */
    fun headline(p: ChargingPlan, units: Units): String = when {
        p.belowMargin -> BELOW_MARGIN + (p.nearestAt?.let { "; nearest charger ${units.distance(it)}" } ?: "")
        p.needsCharge -> "Needs a charge on the way"
        p.chargingStop != null -> "Charge at ${p.chargingStop}: about ${p.arrivalPct}%"
        else -> "Charge on arrival: about ${p.arrivalPct}%"
    }

    /** What the headline rests on: the distance against the range now, and what happens at a charging stop. */
    fun detail(p: ChargingPlan, units: Units): String = buildString {
        if (p.needsCharge) {
            val what = if (p.chargingStop != null) "To ${p.chargingStop}" else "Route"
            append(what).append(' ').append(units.distance(p.coveredM)).append(", range now about ").append(units.distance(p.rangeNowM)).append('.')
            if (!p.runsOut) append(" You would arrive with about ${p.arrivalPct}%, under the ${EvRange.MARGIN_PCT}% kept spare.")
        } else if (p.chargingStop != null) {
            append("Charge there for the rest of the route (").append(units.distance(p.routeM - p.coveredM)).append(").")
        } else {
            append("Range now about ").append(units.distance(p.rangeNowM)).append('.')
        }
    }

    /** How the estimate is made, said once under it. */
    const val HOW =
        "Estimate: your range × charge, arriving with at least ${EvRange.MARGIN_PCT}% spare. Speed, hills, cold and air conditioning change it."

    const val IN_RANGE = "Charging stations in range"

    const val BELOW_MARGIN = "Charge is below your safety margin"

    /** The list's heading: in range with the margin in hand, or (none such) on what is left. */
    fun inRange(p: ChargingPlan): String = if (p.usesSpare) "Charging stations within your remaining charge" else IN_RANGE

    /** With no reachable station listed: none mapped, or no map data to tell. */
    fun none(p: ChargingPlan): String =
        if (p.chargersKnown) {
            "No charging stations are mapped within range on this route."
        } else {
            "Charging stations show for routes in your downloaded regions."
        }

    fun earlier(n: Int): String = if (n == 1) "And 1 more earlier on the route." else "And $n more earlier on the route."

    fun later(n: Int): String = if (n == 1) "And 1 more further on the route." else "And $n more further on the route."

    fun name(info: ChargerInfo): String = info.name ?: info.operator ?: "Charging station"

    /** The EV mode's charging-stops-ahead heading (no range set up: no charge estimate, just what is on the route). */
    const val CHARGING_AHEAD = "Charging stations ahead"

    /** The line under one charging stop ahead: "2.4 km ahead" (with the estimated charge there when a range is set up). */
    fun ahead(s: org.orbitmaps.app.ev.ChargingStopAhead, units: Units): String =
        "${units.distance(s.aheadM)} ahead" + (s.chargeTherePct?.let { " · about $it% left" } ?: "")

    /** "at 120 km · about 18% left". */
    fun along(c: ReachableCharger, units: Units): String = "at ${units.distance(c.at)} · about ${c.chargeTherePct}% left"

    /** One TalkBack item per station: "Ionity Hub, CCS2, 4 charging points, at 120 kilometres, about 18% left. Add as a stop". */
    fun said(c: ReachableCharger, units: Units): String = buildString {
        append(name(c.info))
        c.info.detail(includeOperator = c.info.name != null)?.let { append(", ").append(it.replace(" · ", ", ")) }
        append(", at ").append(units.distance(c.at).spoken()).append(", about ${c.chargeTherePct}% left")
    }

    /** The highway card's line: "Last charger in range: Ionity Hub, 34 km" (or, with the margin gone, the nearest one). */
    fun lastInRange(c: LastCharger, aheadM: Double, units: Units): String {
        val where = "${name(c.info)}, ${units.roadDistance(aheadM)}"
        return when (c.why) {
            LastCharger.Why.LAST_IN_RANGE -> "Last charger in range: $where"
            LastCharger.Why.ARRIVE_BELOW_MARGIN -> "Next charger: $where, below your safety margin on arrival"
            LastCharger.Why.BELOW_MARGIN_NOW -> "$BELOW_MARGIN; nearest charger: $where"
        }
    }
}
