package org.orbitmaps.app.transit

import org.orbitmaps.app.features.StationGate
import org.orbitmaps.app.features.StationGates
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.geo.projectOnLine
import org.orbitmaps.transit.StationEntrance

/**
 * Which station entrance to walk to and which exit to leave by, and how to say
 * it. Pure logic over the entrances in the data: OSM subway entrances (the
 * features pack's `gate` rows) and GTFS entrances (location_type 2, the transit
 * pack's ENTR section). Only names and refs from the data are ever said; an
 * entrance with neither is still walked to, but nothing is said about it.
 */
object StationAccess {
    /**
     * The entrance of the station at [station] to walk to along [path] (the walk
     * from where it starts to the station): the one nearest the walking route,
     * and of two equally near the one reached first. Never an exit-only one.
     */
    fun entrance(gates: List<StationGate>, station: LngLat, path: List<LngLat>, stationName: String?): StationGate? {
        val candidates = StationGates.near(gates, station, stationName).filter { !it.exitOnly }
        if (candidates.isEmpty()) return null
        val route = path.ifEmpty { listOf(station) }
        if (route.size < 2) return candidates.minByOrNull { haversine(it.position, route.first()) }
        val cum = cumulative(route)
        return candidates
            .map { g -> projectOnLine(route, cum, g.position).let { (offset, along) -> Triple(g, (offset / TIE_M).toInt(), along) } }
            .minWithOrNull(compareBy({ it.second }, { it.third }))
            ?.first
    }

    /** The exit of the station at [station] nearest where the walk goes next ([towards]); exit-only ones count. */
    fun exit(gates: List<StationGate>, station: LngLat, towards: LngLat, stationName: String?): StationGate? =
        StationGates.choose(gates, station, towards, entering = false, stationName = stationName)

    /** "Use Gate B, Sector 18 side", "Use the Kenyatta Avenue entrance"; null when the data has nothing to tell it by. */
    fun enterText(g: StationGate, stationName: String?): String? = say(g, stationName, "Use", "entrance")

    /** "Leave by Gate 2", "Leave by the Kenyatta Avenue exit"; null when the data has nothing to tell it by. */
    fun exitText(g: StationGate, stationName: String?): String? = say(g, stationName, "Leave by", "exit")

    /** A short name for the entrance as a place ("Gate B", "Kenyatta Avenue"), or null. */
    fun shortLabel(g: StationGate, stationName: String?): String? {
        val ref = g.ref.trim()
        val name = ownName(g, stationName)
        return when {
            ref.isNotEmpty() && name != null && !mentionsRef(name, ref) -> "Gate $ref, $name"
            name != null -> name
            ref.isNotEmpty() -> "Gate $ref"
            else -> null
        }
    }

    private fun say(g: StationGate, stationName: String?, verb: String, noun: String): String? {
        val ref = g.ref.trim()
        val name = ownName(g, stationName)
        return when {
            ref.isNotEmpty() && name != null && !mentionsRef(name, ref) -> "$verb Gate $ref, $name"
            name != null && (mentionsRef(name, ref) || ACCESS_WORD.containsMatchIn(name)) -> "$verb $name"
            name != null -> "$verb the $name $noun"
            ref.isNotEmpty() -> "$verb Gate $ref"
            else -> null
        }
    }

    /**
     * The entrance's own name without the station's name in front ("Rajiv Chowk Gate 3" at Rajiv
     * Chowk is "Gate 3"); null when it is empty or only the station's name, which tells one
     * entrance from no other.
     */
    private fun ownName(g: StationGate, stationName: String?): String? {
        val name = g.name.trim()
        val station = stationName?.trim().orEmpty()
        if (name.isEmpty() || (station.isNotEmpty() && name.equals(station, ignoreCase = true))) return null
        if (station.isNotEmpty() && name.startsWith(station, ignoreCase = true)) {
            val rest = name.substring(station.length)
            // Only at a word boundary: "Centralpark" is not "Central" + "park".
            if (rest.first().isWhitespace() || rest.first() in SEPARATORS) {
                rest.trimStart { it.isWhitespace() || it in SEPARATORS }.trimEnd()
                    .let { if (it.endsWith(")") && '(' !in it) it.dropLast(1).trimEnd() else it }
                    .takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        return name
    }

    private const val SEPARATORS = ",-–—:/(·"

    /** "Gate 3 - Sector 18" already says ref 3. */
    private fun mentionsRef(name: String, ref: String): Boolean =
        ref.isNotEmpty() && Regex("""\b(gate|entrance|exit|ingang|uitgang|ausgang|eingang|sortie|entr[ée]e|salida|entrada)\s*(no\.?\s*)?${Regex.escape(ref)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(name)

    private val ACCESS_WORD = Regex("""\b(gate|entrance|exit|ingang|uitgang|ausgang|eingang|sortie|entr[ée]e|salida|entrada)\b""", RegexOption.IGNORE_CASE)

    /** Two entrances whose offsets from the walking route differ by less than this are equally near. */
    private const val TIE_M = 15.0

    /** The transit pack's entrances as gates (no ref, not marked exit-only: GTFS stops.txt says neither). */
    fun fromPack(entrances: List<StationEntrance>): List<StationGate> =
        entrances.map { StationGate(ref = "", name = it.name, position = LngLat(it.lon, it.lat), exitOnly = false) }

    /**
     * The OSM gates and, where a station has none of those near it, the GTFS
     * entrances: one source per station, so the two are never mixed up or
     * counted twice for the same doorway.
     */
    fun merge(osm: List<StationGate>, gtfs: List<StationGate>): List<StationGate> {
        if (gtfs.isEmpty()) return osm
        if (osm.isEmpty()) return gtfs
        return osm + gtfs.filter { e -> osm.none { haversine(it.position, e.position) <= StationGates.RADIUS_M } }
    }
}
