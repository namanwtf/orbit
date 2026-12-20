package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.LngLat
import org.orbitmaps.guidance.LocalProjection
import org.orbitmaps.guidance.haversine
import org.orbitmaps.guidance.projectOnPolyline
import kotlin.math.abs

/**
 * Words that already say what a landmark is, so "HDFC Bank" is not spoken as
 * "HDFC Bank bank" and "Hanuman Mandir" not as "Hanuman Mandir temple".
 */
internal object LandmarkNouns {
    private val WORDS: Map<LandmarkKind, List<String>> = mapOf(
        LandmarkKind.BANK to listOf("bank"),
        LandmarkKind.ATM to listOf("atm"),
        LandmarkKind.TEMPLE to listOf("temple", "mandir", "mandira", "kovil", "devalayam", "mandapam"),
        LandmarkKind.MOSQUE to listOf("mosque", "masjid", "jama"),
        LandmarkKind.CHURCH to listOf("church", "cathedral", "chapel", "basilica"),
        LandmarkKind.GURDWARA to listOf("gurdwara", "gurudwara"),
        LandmarkKind.PLACE_OF_WORSHIP to listOf("temple", "mandir", "mosque", "masjid", "church", "gurdwara", "gurudwara", "dargah", "shrine", "monastery"),
        LandmarkKind.METRO_STATION to listOf("metro", "station"),
        LandmarkKind.RAIL_STATION to listOf("station", "junction", "railway"),
        LandmarkKind.HOSPITAL to listOf("hospital", "medical", "clinic", "nursing"),
        LandmarkKind.SCHOOL to listOf("school", "vidyalaya", "academy"),
        LandmarkKind.COLLEGE to listOf("college", "university", "institute", "iit", "iiit"),
        LandmarkKind.MALL to listOf("mall", "plaza", "galleria", "citywalk", "centre", "center"),
        LandmarkKind.POLICE_STATION to listOf("police", "thana"),
        LandmarkKind.POST_OFFICE to listOf("post office", "post"),
        LandmarkKind.PARK to listOf("park", "garden", "gardens", "udyan", "bagh"),
    )

    /** The [name] already contains a word that names [kind] (whole words, any case). */
    fun says(kind: LandmarkKind, name: String): Boolean {
        val words = WORDS[kind] ?: return false
        val padded = " " + name.lowercase().replace(Regex("[^\\p{L}\\p{N}']+"), " ").trim() + " "
        return words.any { padded.contains(" $it ") }
    }
}

/**
 * Picks a street landmark for a turn: "turn left after the HDFC Bank", "turn
 * right at the temple", "just past the metro station". Conservative:
 *
 *  - only a named landmark within [MAX_FROM_TURN_M] (50 m) of the turn point,
 *    and within [MAX_FROM_ROAD_M] of the route line (something a person walking
 *    or driving this road sees);
 *  - [LandmarkRelation.AFTER] when it is passed before the turn, [LandmarkRelation.AT]
 *    within [AT_WINDOW_M] of it, [LandmarkRelation.BEFORE] when it lies on the
 *    road past the turn;
 *  - the best one wins: brand or well-known names, then kinds people look for
 *    (a metro station over a school), then the turn's own side of the road,
 *    then closeness;
 *  - not when two landmarks of the same kind and name stand within
 *    [AMBIGUITY_M] (two branches of one bank would mislead);
 *  - never at a ramp, a merge or on a fast road ([allowedAt]).
 */
public object EverydayLandmarks {
    public const val MAX_FROM_TURN_M: Double = 50.0
    public const val MAX_FROM_ROAD_M: Double = 40.0
    public const val AT_WINDOW_M: Double = 12.0
    public const val AMBIGUITY_M: Double = 150.0

    /** Average speed above which a step is a highway stretch (about 72 km/h): no landmarks there. */
    public const val HIGHWAY_MPS: Double = 20.0

    /**
     * Whether a maneuver may carry an everyday landmark: not a ramp, an exit or a
     * merge, and not on a step driven at motorway speed ([stepMetres] over [stepSeconds]).
     */
    public fun allowedAt(kind: ManeuverKind, stepMetres: Double = 0.0, stepSeconds: Double = 0.0): Boolean {
        if (kind == ManeuverKind.ON_RAMP || kind == ManeuverKind.OFF_RAMP || kind == ManeuverKind.MERGE ||
            kind == ManeuverKind.ARRIVE || kind == ManeuverKind.DEPART || kind == ManeuverKind.FERRY
        ) {
            return false
        }
        return !(stepSeconds > 0 && stepMetres > 400.0 && stepMetres / stepSeconds >= HIGHWAY_MPS)
    }

    /**
     * @param turnSide -1 left, +1 right, 0 straight or unknown.
     * @param candidates everyday landmarks (nameless ones are ignored; the phrase needs the name).
     */
    public fun pick(
        route: List<LngLat>,
        maneuverAlongMeters: Double,
        candidates: List<LandmarkCandidate>,
        turnSide: Int = 0,
    ): Landmark? {
        if (route.size < 2 || candidates.isEmpty()) return null
        val win = window(route, maneuverAlongMeters, WINDOW_M) ?: return null
        val near = candidates.filter { c ->
            (c.kind.isEveryday || c.kind == LandmarkKind.FUEL) && !c.name.isNullOrBlank() && haversine(win.turn, c.position) <= MAX_FROM_TURN_M + AMBIGUITY_M
        }
        if (near.isEmpty()) return null
        val proj = LocalProjection(win.turn)
        val line = win.points.map(proj::toLocal)
        val turnAlong = maneuverAlongMeters - win.startAlong

        class Placed(val c: LandmarkCandidate, val offset: Double, val lateral: Double, val fromTurn: Double)

        val placed = near.mapNotNull { c ->
            val local = proj.toLocal(c.position)
            val pos = projectOnPolyline(line, local) ?: return@mapNotNull null
            Placed(c, pos.along - turnAlong, pos.lateral, local.length())
        }
        var best: Landmark? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (p in placed) {
            if (p.fromTurn > MAX_FROM_TURN_M || abs(p.lateral) > MAX_FROM_ROAD_M) continue
            val name = p.c.name!!.trim()
            val twin = placed.any { it !== p && it.c.kind == p.c.kind && it.c.name!!.trim().equals(name, ignoreCase = true) }
            if (twin) continue
            val relation = when {
                abs(p.offset) <= AT_WINDOW_M -> LandmarkRelation.AT
                p.offset < 0 -> LandmarkRelation.AFTER
                else -> LandmarkRelation.BEFORE
            }
            val side = if (p.lateral > 0) 1 else -1
            var score = kindWeight(p.c.kind) - p.fromTurn / 25.0
            if (p.c.prominent) score += 2.0
            if (turnSide != 0 && side == turnSide) score += 1.0
            score += when (relation) {
                LandmarkRelation.AFTER -> 0.5
                LandmarkRelation.AT -> 0.3
                LandmarkRelation.BEFORE -> 0.0
            }
            if (score > bestScore) {
                bestScore = score
                best = Landmark(p.c.kind, relation, name)
            }
        }
        return best
    }

    /** The side of the road [position] is on, travelling the route past the turn at [maneuverAlongMeters]: +1 right, -1 left, 0 unknown. */
    public fun sideOf(route: List<LngLat>, maneuverAlongMeters: Double, position: LngLat): Int {
        val win = window(route, maneuverAlongMeters, WINDOW_M) ?: return 0
        val proj = LocalProjection(win.turn)
        val pos = projectOnPolyline(win.points.map(proj::toLocal), proj.toLocal(position)) ?: return 0
        return if (pos.lateral > 0) 1 else if (pos.lateral < 0) -1 else 0
    }

    /**
     * A candidate from a pack `landmark` row: [label] is the name, [extra] the category
     * code, then `;b` for a brand or well-known name ("bank;b", "temple"). Null for a row
     * with no name or an unknown category.
     */
    public fun candidateOf(label: String, extra: String, position: LngLat): LandmarkCandidate? {
        val name = label.trim()
        if (name.isEmpty()) return null
        val parts = extra.split(';')
        val kind = LandmarkKind.fromCategory(parts.firstOrNull().orEmpty()) ?: return null
        return LandmarkCandidate(kind, position, name, prominent = parts.drop(1).any { it.trim() == "b" })
    }

    private const val WINDOW_M = 200.0

    private fun kindWeight(k: LandmarkKind): Double = when (k) {
        LandmarkKind.METRO_STATION, LandmarkKind.RAIL_STATION -> 3.0
        LandmarkKind.TEMPLE, LandmarkKind.MOSQUE, LandmarkKind.CHURCH, LandmarkKind.GURDWARA, LandmarkKind.PLACE_OF_WORSHIP -> 2.6
        LandmarkKind.HOSPITAL, LandmarkKind.MALL -> 2.6
        LandmarkKind.FUEL, LandmarkKind.BANK -> 2.2
        LandmarkKind.POLICE_STATION, LandmarkKind.COLLEGE, LandmarkKind.SCHOOL, LandmarkKind.PARK -> 1.8
        LandmarkKind.POST_OFFICE, LandmarkKind.RESTAURANT -> 1.4
        else -> 1.0
    }

    private class Window(val points: List<LngLat>, val startAlong: Double, val turn: LngLat)

    /** The route from [span] m before the turn at [center] to [span] m past it (with the vertex on either side), and the turn point. */
    private fun window(route: List<LngLat>, center: Double, span: Double): Window? {
        val cum = DoubleArray(route.size)
        for (i in 1 until route.size) cum[i] = cum[i - 1] + haversine(route[i - 1], route[i])
        val total = cum.last()
        if (total <= 0.0) return null
        val c = center.coerceIn(0.0, total)
        var first = 0
        while (first + 1 < route.size && cum[first + 1] <= c - span) first++
        var last = route.size - 1
        while (last - 1 > 0 && cum[last - 1] >= c + span) last--
        if (last <= first) return null
        var i = 1
        while (i < route.size - 1 && cum[i] < c) i++
        val seg = cum[i] - cum[i - 1]
        val t = if (seg > 0) ((c - cum[i - 1]) / seg).coerceIn(0.0, 1.0) else 0.0
        val a = route[i - 1]
        val b = route[i]
        val turn = LngLat(a.lon + (b.lon - a.lon) * t, a.lat + (b.lat - a.lat) * t)
        return Window(route.subList(first, last + 1), cum[first], turn)
    }
}
