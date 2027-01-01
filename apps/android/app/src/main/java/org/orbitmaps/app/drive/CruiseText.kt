package org.orbitmaps.app.drive

import org.orbitmaps.app.format.Units

/** The cruise HUD's lines as words, in the same voice as [FreeAheadText]. */
object CruiseText {
    /** The coming junction or exit: "Exit 12 · Mill Road · 800 m". */
    fun whatAhead(item: CruiseAheadItem, units: Units): String = "${item.label} · ${units.distance(item.distanceM)}"

    /** An essential ahead: "Fuel in 2.0 km · Shell", "Charging in 5.0 km", "Helong in 1.5 km". */
    fun essential(e: CruiseEssential, units: Units): String {
        val name = e.name.trim()
        return when (e.kind) {
            CruiseEssentials.Kind.FUEL -> "Fuel in ${units.distance(e.distanceM)}" + name.ifEmpty { "" }.let { if (it.isEmpty()) "" else " · $it" }
            CruiseEssentials.Kind.CHARGING -> "Charging in ${units.distance(e.distanceM)}" + name.ifEmpty { "" }.let { if (it.isEmpty()) "" else " · $it" }
            CruiseEssentials.Kind.REST -> "${name.ifEmpty { "Rest area" }} in ${units.distance(e.distanceM)}"
        }
    }
}
