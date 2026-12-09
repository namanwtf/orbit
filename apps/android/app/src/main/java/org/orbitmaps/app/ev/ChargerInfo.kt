package org.orbitmaps.app.ev

import org.orbitmaps.app.features.RoadFeature

/**
 * What the pack's road features say of a charging station, from its row's
 * extra (infra/scripts/build_features_index.py): "c=4;op=Tata Power;s=type2_combo,type2",
 * or, in packs built before that, the bare capacity ("4"). Each field is
 * null or empty when OSM does not tag it; nothing is guessed (no power,
 * price, availability or opening state: the index has none).
 */
data class ChargerInfo(
    val name: String?,
    val operator: String?,
    /** Socket names as shown ("CCS2", "Type 2"), in the index's order. */
    val sockets: List<String>,
    /** How many cars can charge at once. */
    val capacity: Int?,
) {
    /** "Tata Power · CCS2, Type 2 · 4 charging points", the parts that are known; null when none is. */
    fun detail(includeOperator: Boolean = true): String? = listOfNotNull(
        operator?.takeIf { includeOperator && it != name },
        sockets.joinToString(", ").ifEmpty { null },
        capacity?.let { if (it == 1) "1 charging point" else "$it charging points" },
    ).joinToString(" · ").ifEmpty { null }

    companion object {
        /** OSM socket:<type> keys to the names on the plugs, as drivers know them. Unknown keys are left out. */
        val SOCKET_NAMES = linkedMapOf(
            "type2_combo" to "CCS2",
            "type1_combo" to "CCS1",
            "chademo" to "CHAdeMO",
            "type2" to "Type 2",
            "type2_cable" to "Type 2 cable",
            "type1" to "Type 1",
            "tesla_supercharger" to "Tesla",
            "nacs" to "NACS",
            "gb_dc" to "GB/T DC",
            "gb_ac" to "GB/T AC",
            "type3c" to "Type 3C",
            "schuko" to "Schuko",
        )

        fun of(f: RoadFeature): ChargerInfo = parse(f.label, f.extra)

        fun parse(label: String, extra: String): ChargerInfo {
            val name = label.trim().ifEmpty { null }
            val e = extra.trim()
            if ('=' !in e) {
                // A pack built before the fields: the extra is the capacity tag as mapped.
                return ChargerInfo(name, null, emptyList(), e.toIntOrNull()?.takeIf { it > 0 })
            }
            var operator: String? = null
            var sockets: List<String> = emptyList()
            var capacity: Int? = null
            for (field in e.split(';')) {
                val k = field.substringBefore('=', "").trim()
                val v = field.substringAfter('=', "").trim()
                when (k) {
                    "c" -> capacity = v.toIntOrNull()?.takeIf { it > 0 }
                    "op" -> operator = v.ifEmpty { null }
                    "s" -> sockets = v.split(',').mapNotNull { SOCKET_NAMES[it.trim()] }.distinct()
                }
            }
            return ChargerInfo(name, operator, sockets, capacity)
        }
    }
}
