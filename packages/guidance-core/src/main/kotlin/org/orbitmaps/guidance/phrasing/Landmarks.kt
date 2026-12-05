package org.orbitmaps.guidance.phrasing

import org.orbitmaps.guidance.LngLat
import org.orbitmaps.guidance.LocalProjection
import org.orbitmaps.guidance.haversine
import org.orbitmaps.guidance.projectOnPolyline
import kotlin.math.abs

/** Things drivers can see and that make a good reference for a maneuver. */
public enum class LandmarkKind {
    TRAFFIC_SIGNALS,
    STOP_SIGN,
    FUEL,
    CHARGING,
    TOLL,
    SERVICES,
    REST_AREA,
    PARKING,
    BRIDGE,
    TUNNEL,
    RAILWAY_CROSSING,

    /** A named place without a better kind (a mall, a temple, a stadium); needs a name. */
    NAMED_PLACE,

    // Everyday landmarks of city streets, from the pack's `landmark` rows (see [EverydayLandmarks]).
    BANK,
    ATM,
    TEMPLE,
    MOSQUE,
    CHURCH,
    GURDWARA,
    PLACE_OF_WORSHIP,
    METRO_STATION,
    RAIL_STATION,
    HOSPITAL,
    SCHOOL,
    COLLEGE,
    MALL,
    POLICE_STATION,
    POST_OFFICE,
    PARK,
    RESTAURANT,
    ;

    /** A named street landmark ([EverydayLandmarks]): always spoken with its name. */
    public val isEveryday: Boolean get() = this in EVERYDAY

    public companion object {
        /**
         * Maps a road-features pack kind (camera, toll, services, rest_area, exit,
         * parking, fuel, charging) or an OSM tag value. Cameras and exits are not
         * landmarks and return null.
         */
        public fun fromFeatureKind(kind: String): LandmarkKind? = when (kind.trim().lowercase()) {
            "fuel" -> FUEL
            "charging", "charging_station" -> CHARGING
            "toll", "toll_booth" -> TOLL
            "services" -> SERVICES
            "rest_area" -> REST_AREA
            "parking" -> PARKING
            "traffic_signals" -> TRAFFIC_SIGNALS
            "stop" -> STOP_SIGN
            "level_crossing", "railway_crossing" -> RAILWAY_CROSSING
            else -> null
        }

        private val EVERYDAY: Set<LandmarkKind> = setOf(
            BANK, ATM, TEMPLE, MOSQUE, CHURCH, GURDWARA, PLACE_OF_WORSHIP, METRO_STATION, RAIL_STATION,
            HOSPITAL, SCHOOL, COLLEGE, MALL, POLICE_STATION, POST_OFFICE, PARK, RESTAURANT,
        )

        /**
         * Maps the category code of a pack `landmark` row (bank, atm, temple, mosque, church,
         * gurdwara, worship, metro, rail, hospital, school, college, mall, police, post, park,
         * restaurant) to a kind; `fuel` is the petrol pump with a brand. Unknown codes are null.
         */
        public fun fromCategory(code: String): LandmarkKind? = when (code.trim().lowercase()) {
            "bank" -> BANK
            "atm" -> ATM
            "temple" -> TEMPLE
            "mosque" -> MOSQUE
            "church" -> CHURCH
            "gurdwara" -> GURDWARA
            "worship" -> PLACE_OF_WORSHIP
            "metro" -> METRO_STATION
            "rail" -> RAIL_STATION
            "hospital" -> HOSPITAL
            "school" -> SCHOOL
            "college" -> COLLEGE
            "mall" -> MALL
            "police" -> POLICE_STATION
            "post" -> POST_OFFICE
            "park" -> PARK
            "restaurant" -> RESTAURANT
            "fuel" -> FUEL
            else -> null
        }
    }
}

/** How the maneuver relates to the landmark. */
public enum class LandmarkRelation { AFTER, BEFORE, AT }

/** A landmark attached to a maneuver: "after the fuel station". */
public data class Landmark(val kind: LandmarkKind, val relation: LandmarkRelation, val name: String? = null)

/**
 * A nearby point of interest that might serve as a landmark. [prominent]: a brand or
 * well-known name (a bank chain, a metro station) that people recognise from the street.
 */
public data class LandmarkCandidate(
    val kind: LandmarkKind,
    val position: LngLat,
    val name: String? = null,
    val prominent: Boolean = false,
)

/**
 * Hook for apps: given a maneuver location and the route geometry, return a
 * landmark or null. [FeatureLandmarks] is the built-in implementation over
 * the road-features pack; apps can chain their own (e.g. OSM traffic signals
 * from the routing graph).
 */
public fun interface LandmarkProvider {
    /** @param turnSide -1 left, +1 right, 0 straight/unknown: POIs on the turn side are preferred. */
    public fun landmarkFor(route: List<LngLat>, maneuverAlongMeters: Double, turnSide: Int): Landmark?
}

/**
 * Picks a landmark for a maneuver from candidate POIs, conservatively:
 * - "at the traffic lights" / "at the stop sign" when one is within 25 m of the
 *   maneuver point;
 * - "after the fuel station" when the POI is 20-150 m before the maneuver,
 *   within 35 m of the road, and it is the only one of its kind in the 400 m
 *   before the maneuver (two fuel stations would make the phrase ambiguous);
 * - "before the bridge" / "before the toll plaza" for bridges, tunnels, tolls
 *   and level crossings 15-150 m after the maneuver on the route.
 * Highly visible kinds win over less visible ones; a POI on the same side as
 * the turn wins over one across the road.
 */
public object LandmarkPicker {
    public fun pick(
        route: List<LngLat>,
        maneuverAlongMeters: Double,
        candidates: List<LandmarkCandidate>,
        turnSide: Int = 0,
    ): Landmark? {
        if (route.size < 2 || candidates.isEmpty()) return null
        // Work on a window around the maneuver, projected around the maneuver point,
        // so long routes do not distort distances.
        val window = window(route, maneuverAlongMeters, 450.0, 200.0) ?: return null
        val proj = LocalProjection(window.maneuver)
        val line = window.points.map(proj::toLocal)
        val maneuverInWindow = maneuverAlongMeters - window.startAlong
        data class Placed(val c: LandmarkCandidate, val offset: Double, val lateral: Double)
        val placed = candidates.mapNotNull { c ->
            val pos = projectOnPolyline(line, proj.toLocal(c.position)) ?: return@mapNotNull null
            Placed(c, pos.along - maneuverInWindow, pos.lateral)
        }.filter { abs(it.lateral) <= 35.0 && it.offset in -400.0..150.0 }

        var best: Landmark? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (p in placed) {
            val k = p.c.kind
            if (k == LandmarkKind.NAMED_PLACE && p.c.name.isNullOrBlank()) continue
            val relation = when {
                (k == LandmarkKind.TRAFFIC_SIGNALS || k == LandmarkKind.STOP_SIGN) && abs(p.offset) <= 25.0 -> LandmarkRelation.AT
                k in AHEAD_KINDS && p.offset in 15.0..150.0 -> LandmarkRelation.BEFORE
                k !in AT_KINDS && p.offset in -150.0..-20.0 -> LandmarkRelation.AFTER
                else -> null
            } ?: continue
            if (relation == LandmarkRelation.AFTER) {
                val sameKindBefore = placed.count { it.c.kind == k && it.offset in -400.0..0.0 }
                if (sameKindBefore > 1) continue
            }
            if (relation == LandmarkRelation.AT) {
                // Signals at several junctions close together are ambiguous.
                if (placed.count { it.c.kind == k && it.offset in -150.0..-30.0 } > 0) continue
            }
            val sideOfPoi = if (p.lateral > 0) 1 else -1
            val score = visibility(k) - abs(p.offset) / 100.0 + if (turnSide != 0 && sideOfPoi == turnSide) 0.5 else 0.0
            if (score > bestScore) {
                bestScore = score
                best = Landmark(k, relation, p.c.name?.trim()?.takeIf { it.isNotEmpty() })
            }
        }
        return best
    }

    private class Window(val points: List<LngLat>, val startAlong: Double, val maneuver: LngLat)

    /** The part of [route] from [before] metres before [center] to [after] metres past it. */
    private fun window(route: List<LngLat>, center: Double, before: Double, after: Double): Window? {
        val cum = DoubleArray(route.size)
        for (i in 1 until route.size) cum[i] = cum[i - 1] + haversine(route[i - 1], route[i])
        val total = cum.last()
        val a = (center - before).coerceIn(0.0, total)
        val b = (center + after).coerceIn(0.0, total)
        if (b <= a) return null
        fun at(d: Double): LngLat {
            var i = 1
            while (i < route.size - 1 && cum[i] < d) i++
            val seg = cum[i] - cum[i - 1]
            val t = if (seg > 0) ((d - cum[i - 1]) / seg).coerceIn(0.0, 1.0) else 0.0
            val p = route[i - 1]
            val q = route[i]
            return LngLat(p.lon + (q.lon - p.lon) * t, p.lat + (q.lat - p.lat) * t)
        }
        val pts = buildList {
            add(at(a))
            for (i in route.indices) if (cum[i] > a && cum[i] < b) add(route[i])
            add(at(b))
        }
        return Window(pts, a, at(center.coerceIn(a, b)))
    }

    private val AT_KINDS = setOf(LandmarkKind.TRAFFIC_SIGNALS, LandmarkKind.STOP_SIGN)
    private val AHEAD_KINDS = setOf(LandmarkKind.BRIDGE, LandmarkKind.TUNNEL, LandmarkKind.TOLL, LandmarkKind.RAILWAY_CROSSING)

    private fun visibility(k: LandmarkKind): Double = when (k) {
        LandmarkKind.TRAFFIC_SIGNALS -> 3.0
        LandmarkKind.FUEL, LandmarkKind.TOLL, LandmarkKind.BRIDGE, LandmarkKind.RAILWAY_CROSSING -> 2.5
        LandmarkKind.CHARGING, LandmarkKind.SERVICES, LandmarkKind.TUNNEL, LandmarkKind.STOP_SIGN -> 2.0
        LandmarkKind.REST_AREA, LandmarkKind.NAMED_PLACE -> 1.5
        LandmarkKind.PARKING -> 0.5
        else -> 1.5
    }
}

/**
 * Landmarks from a region's road-features pack (`{"v":1,"items":[[kind,lon,lat,label,extra]…]}`).
 * The caller passes the items near the route (the pack is already indexed by
 * the app); this class only maps and picks.
 */
public class FeatureLandmarks(items: List<List<Any?>>) : LandmarkProvider {
    private val candidates: List<LandmarkCandidate> = items.mapNotNull { row ->
        val kind = (row.getOrNull(0) as? String)?.let(LandmarkKind::fromFeatureKind) ?: return@mapNotNull null
        val lon = (row.getOrNull(1) as? Number)?.toDouble() ?: return@mapNotNull null
        val lat = (row.getOrNull(2) as? Number)?.toDouble() ?: return@mapNotNull null
        LandmarkCandidate(kind, LngLat(lon, lat), (row.getOrNull(3) as? String)?.takeIf { it.isNotBlank() })
    }

    override fun landmarkFor(route: List<LngLat>, maneuverAlongMeters: Double, turnSide: Int): Landmark? =
        LandmarkPicker.pick(route, maneuverAlongMeters, candidates, turnSide)
}
