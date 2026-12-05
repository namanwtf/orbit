package org.orbitmaps.app.features

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine

/**
 * One entrance of a metro station (OSM railway=subway_entrance), from the pack's
 * `gate` rows: label = the entrance's name, extra `ref=3` and `exit` for an exit-only one.
 */
data class StationGate(val ref: String, val name: String, val position: LngLat, val exitOnly: Boolean) {
    /** What to say: "Gate 3", the entrance's own name when it says "gate", else its name or "Entrance". */
    val label: String
        get() = when {
            ref.isNotBlank() -> "Gate $ref"
            name.contains("gate", ignoreCase = true) -> name
            name.isNotBlank() -> name
            else -> "Entrance"
        }
}

/**
 * Which entrance of a metro station to use, and how to say it. Pure logic over
 * the gates of the pack; packs built before `gate` rows have none and nothing
 * changes for them.
 */
object StationGates {
    /** An entrance belongs to a station when it lies this close to the station's position. */
    const val RADIUS_M = 250.0

    fun parse(rows: List<RoadFeature>): List<StationGate> = rows.mapNotNull { f ->
        if (f.kind != "gate") return@mapNotNull null
        val fields = f.extra.split(';').map { it.trim() }
        val ref = fields.firstOrNull { it.startsWith("ref=") }?.removePrefix("ref=").orEmpty()
        StationGate(ref, f.label, f.position, exitOnly = "exit" in fields)
    }

    /**
     * The gates of the station at [station], in gate order (numbers first). With a [stationName], when some
     * of the entrances in range carry it in their name, only those count: two stations next to each other
     * do not borrow each other's gates.
     */
    fun near(gates: List<StationGate>, station: LngLat, stationName: String? = null, radiusM: Double = RADIUS_M): List<StationGate> {
        val inRange = gates.filter { haversine(it.position, station) <= radiusM }
        val key = stationName?.trim()?.lowercase()?.takeIf { it.length >= 4 }
        val named = if (key == null) emptyList() else inRange.filter { it.name.lowercase().contains(key) }
        return (named.ifEmpty { inRange }).sortedWith(compareBy({ it.ref.toIntOrNull() ?: Int.MAX_VALUE }, { it.ref }, { it.name }))
    }

    /**
     * The entrance to use: the one nearest to where the person comes from ([entering]: walking into the
     * station) or goes next (leaving it), never an exit-only one when entering. Null without gates.
     */
    fun choose(gates: List<StationGate>, station: LngLat, towards: LngLat, entering: Boolean, stationName: String? = null): StationGate? =
        near(gates, station, stationName).filter { !(entering && it.exitOnly) }.minByOrNull { haversine(it.position, towards) }

    /** "Take Gate 3". */
    fun take(g: StationGate): String = "Take ${g.label}"

    /** "Leave by Gate 2". */
    fun leave(g: StationGate): String = "Leave by ${g.label}"

    /** The place card line: "Gates 1, 3, 4 (4 exit only)", or null with no gates. */
    fun summary(gates: List<StationGate>): String? {
        if (gates.isEmpty()) return null
        val numbered = gates.all { it.ref.isNotBlank() }
        val names = if (numbered) gates.joinToString(", ") { it.ref } else gates.joinToString(", ") { it.label }
        val head = if (numbered) (if (gates.size == 1) "Gate " else "Gates ") + names else names
        val exits = gates.filter { it.exitOnly }.map { if (numbered) it.ref else it.label }
        return if (exits.isEmpty()) head else "$head (${exits.joinToString(", ")} exit only)"
    }
}
