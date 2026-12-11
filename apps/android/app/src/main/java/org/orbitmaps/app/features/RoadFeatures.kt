package org.orbitmaps.app.features

import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.geo.projectOnLine
import org.orbitmaps.app.nav.SpeedLimit

/** A row of a pack's features index: {"v":1,"items":[[kind,lon,lat,label,extra]...]}. */
data class RoadFeature(val kind: String, val position: LngLat, val label: String, val extra: String) {
    /** Enforced limit for speed cameras as the sign reads ("maxspeed=50", "maxspeed=30;unit=mph", older "maxspeed=30 mph"). */
    val cameraSpeedLimit: SpeedLimit? get() = CameraLimit.parse(extra)

    /** Enforced limit for speed cameras in km/h (an mph limit converted). */
    val cameraLimit: Int? get() = cameraSpeedLimit?.let(CameraLimit::kmh)

    /** A name to say (the label, or for a petrol pump the brand): landmark rows and branded pumps have one. */
    val hasName: Boolean get() = label.isNotBlank() || (kind == "fuel" && extra.isNotBlank())
}

/**
 * A feature matched onto the route: [at] is its distance along the route (m),
 * [offset] how far it lies from the route line (m).
 */
data class RouteFeature(val feature: RoadFeature, val at: Double, val offset: Double = 0.0)

/**
 * Speed cameras, tolls, services, petrol and charging stations, exits, traffic
 * signals and average-speed zone ends along a route; car parks near the destination. Port of
 * apps/web/src/nav/roadFeatures.ts.
 *
 * [kinds] are the kinds the pack's builder writes (the index's `"kinds"`):
 * a kind listed there with no rows means "none mapped here", a kind not
 * listed means "this pack was built before it" (an older pack has no list
 * at all). The traffic-light count is shown only when [knows] `signals`.
 */
class RoadFeatures(val all: List<RoadFeature>, val kinds: Set<String> = emptySet()) {

    /**
     * [landmarks]: the `landmark` rows and branded petrol pumps within [LANDMARK_NEAR_M] of the route
     * (for "after the HDFC Bank"); [walk]: steps, footbridges, underpasses and level crossings on it
     * (for walking routes, see [WalkFeatures]); [rail]: road level crossings on the route line, one
     * per crossing (for "Railway crossing ahead", see [RailCrossings]); [bumps]: speed breakers on the
     * route line, grouped into warnings (for "Speed breaker ahead", see [SpeedBreakers]).
     */
    data class Matched(
        val ahead: List<RouteFeature>,
        val parking: List<Pair<RoadFeature, Double>>,
        val landmarks: List<RoadFeature> = emptyList(),
        val walk: List<RouteFeature> = emptyList(),
        val rail: List<RouteFeature> = emptyList(),
        val bumps: List<SpeedBreakers.Cluster> = emptyList(),
    )

    /** Whether the pack can have rows of [kind] (listed in its "kinds", or rows of it are there). */
    fun knows(kind: String): Boolean = kind in kinds || kind in present

    private val present: Set<String> by lazy { all.mapTo(HashSet()) { it.kind } }

    /**
     * The features along [line]. [leftHandTraffic], the route's driving side (null when unknown),
     * tells a camera of the other carriageway from one of the route's own ([CameraFit]).
     */
    fun matchRoute(line: List<LngLat>, leftHandTraffic: Boolean? = null): Matched {
        if (line.size < 2) return Matched(emptyList(), emptyList())
        val cum = cumulative(line)
        val length = cum.last()
        val minX = line.minOf { it.lon } - PAD
        val maxX = line.maxOf { it.lon } + PAD
        val minY = line.minOf { it.lat } - PAD
        val maxY = line.maxOf { it.lat } + PAD
        val dest = line.last()
        val ahead = ArrayList<RouteFeature>()
        val parking = ArrayList<Pair<RoadFeature, Double>>()
        val landmarks = ArrayList<RoadFeature>()
        val walk = ArrayList<RouteFeature>()
        val rail = ArrayList<RouteFeature>()
        val bumps = ArrayList<RouteFeature>()
        // Packs with traffic signals have thousands of rows per city: look only at the route's segments near each one.
        val near = SegmentGrid(line)
        for (f in all) {
            val p = f.position
            if (f.kind == "parking") {
                val d = haversine(dest, p)
                if (d <= PARKING_RADIUS_M) parking.add(f to d)
                continue
            }
            val max = MATCH_M[f.kind]
            val landmark = f.kind == "landmark" || (f.kind == "fuel" && f.hasName)
            val onFoot = f.kind in WalkFeatures.KINDS
            val bump = SpeedBreakers.isBump(f)
            if (max == null && !landmark && !onFoot && !bump) continue
            if (p.lon < minX || p.lon > maxX || p.lat < minY || p.lat > maxY) continue
            val (offset, at) = near.project(cum, p) ?: continue
            if (landmark && offset <= LANDMARK_NEAR_M) landmarks.add(f)
            if (onFoot && offset <= WalkFeatures.MATCH_M) walk.add(RouteFeature(f, at, offset))
            if (offset <= RailCrossings.MATCH_M && at > 5 && at < length - 5 && RailCrossings.isRoad(f)) rail.add(RouteFeature(f, at, offset))
            if (bump && offset <= SpeedBreakers.MATCH_M && at > 5 && at < length - 5) bumps.add(RouteFeature(f, at, offset))
            if (max != null && offset <= max && at > 5 && at < length - 5) {
                if (f.kind == "camera" && !CameraFit.onRoute(f, offset, at, line, cum, leftHandTraffic)) continue
                ahead.add(RouteFeature(f, at, offset))
            }
        }
        ahead.sortBy { it.at }
        walk.sortBy { it.at }
        rail.sortBy { it.at }
        bumps.sortBy { it.at }
        // Two nodes for one toll plaza / camera pair / signalled junction within 60 m: keep one
        // (the two ends of different average-speed zones are both kept).
        val deduped = oneSidePerServiceArea(
            ahead.filterIndexed { i, f ->
                (0 until i).none { j -> sameThing(ahead[j], f) }
            },
        )
        parking.sortBy { it.second }
        return Matched(deduped, parking.take(5), landmarks, WalkFeatures.dedupe(walk), RailCrossings.dedupe(rail), SpeedBreakers.clusters(bumps))
    }

    /**
     * The route's segments in a grid of cells larger than the widest match
     * distance, so a feature is projected only onto the segments near it.
     * Same result as [projectOnLine] for any feature within that distance
     * of the line (the nearest segment is always in the 3×3 cells around it).
     */
    private class SegmentGrid(private val line: List<LngLat>) {
        private val cellLat = CELL_DEG
        private val cellLon = CELL_DEG / kotlin.math.cos(Math.toRadians(line.sumOf { it.lat } / line.size)).coerceAtLeast(0.1)
        private val cells = HashMap<Long, MutableList<Int>>()

        /** A segment spanning very many cells (a long diagonal): project onto the whole line instead. */
        private var whole = false

        init {
            for (i in 0 until line.size - 1) {
                val a = line[i]
                val b = line[i + 1]
                val xs = cx(minOf(a.lon, b.lon))..cx(maxOf(a.lon, b.lon))
                val ys = cy(minOf(a.lat, b.lat))..cy(maxOf(a.lat, b.lat))
                if ((xs.last - xs.first + 1).toLong() * (ys.last - ys.first + 1) > MAX_CELLS_PER_SEGMENT) {
                    whole = true
                    cells.clear()
                    break
                }
                for (cx in xs) for (cy in ys) cells.getOrPut(key(cx, cy)) { ArrayList(2) }.add(i)
            }
        }

        private fun cx(lon: Double) = kotlin.math.floor(lon / cellLon).toInt()
        private fun cy(lat: Double) = kotlin.math.floor(lat / cellLat).toInt()
        private fun key(x: Int, y: Int) = (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)

        /** Offset from the line and distance along it (m), or null when no segment is near. */
        fun project(cum: DoubleArray, p: LngLat): Pair<Double, Double>? {
            if (whole) return projectOnLine(line, cum, p)
            val x = cx(p.lon)
            val y = cy(p.lat)
            val seen = java.util.TreeSet<Int>()
            for (dx in -1..1) for (dy in -1..1) cells[key(x + dx, y + dy)]?.let(seen::addAll)
            if (seen.isEmpty()) return null
            var best: Pair<Double, Double>? = null
            // In index order, as projectOnLine, so ties resolve the same way.
            for (i in seen) {
                val r = projectOnLine(listOf(line[i], line[i + 1]), doubleArrayOf(cum[i], cum[i + 1]), p)
                if (best == null || r.first < best.first) best = r
            }
            return best
        }
    }

    companion object {
        /** Grid cell (degrees of latitude, ~220 m): larger than every match distance in [MATCH_M]. */
        private const val CELL_DEG = 0.002
        private const val MAX_CELLS_PER_SEGMENT = 4_096L

        private fun sameThing(a: RouteFeature, b: RouteFeature): Boolean {
            if (a.feature.kind != b.feature.kind || kotlin.math.abs(a.at - b.at) >= 60) return false
            return !a.feature.kind.startsWith("avgspeed_") || a.feature.extra == b.feature.extra
        }

        private const val PAD = 0.003 // ~300 m

        /** Landmarks must stand within this of the route; the picker then wants them within 50 m of a turn. */
        const val LANDMARK_NEAR_M = 60.0

        /** Service areas on both sides of a motorway, mapped as two areas with one name, are this close along it. */
        private const val TWIN_SERVICES_M = 800.0

        /**
         * A motorway service area is often mapped twice, one area per
         * carriageway, with the same name. Both lie within the match
         * distance of the route; the one on the car's side is next to its
         * carriageway, so the one closer to the route line stays.
         */
        fun oneSidePerServiceArea(ahead: List<RouteFeature>): List<RouteFeature> {
            val drop = HashSet<Int>()
            for (i in ahead.indices) {
                val a = ahead[i]
                if (a.feature.kind != "services" && a.feature.kind != "rest_area") continue
                for (j in i + 1 until ahead.size) {
                    val b = ahead[j]
                    if (b.at - a.at > TWIN_SERVICES_M) break
                    if (b.feature.kind != a.feature.kind || b.feature.label.trim() != a.feature.label.trim()) continue
                    drop += if (b.offset < a.offset) i else j
                }
            }
            return if (drop.isEmpty()) ahead else ahead.filterIndexed { i, _ -> i !in drop }
        }
        private const val PARKING_RADIUS_M = 800.0

        /** How far from the route line a feature may be and still count as "on" it. */
        /**
         * How far from the route line a feature may be and still count as "on" it.
         * Signals are nodes of the road itself: 10 m keeps out those of a parallel
         * service road or the other carriageway, and the cross street's own nodes.
         */
        private val MATCH_M = mapOf(
            "camera" to 30.0, "toll" to 45.0, "exit" to 25.0, "services" to 150.0, "rest_area" to 150.0,
            "signals" to 10.0, "avgspeed_start" to 40.0, "avgspeed_end" to 40.0,
            // Petrol and charging stations (the highway panel): points beside the road, like service areas.
            "fuel" to 150.0, "charging" to 150.0,
        )

        val EMPTY = RoadFeatures(emptyList())

        fun parse(json: String): RoadFeatures {
            val root = JSONObject(json)
            val items = root.getJSONArray("items")
            val list = ArrayList<RoadFeature>(items.length())
            for (i in 0 until items.length()) {
                val r = items.optJSONArray(i) ?: continue
                if (r.length() < 3) continue
                list.add(RoadFeature(r.optString(0), LngLat(r.optDouble(1), r.optDouble(2)), r.optString(3), r.optString(4)))
            }
            val kinds = root.optJSONArray("kinds")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotEmpty) }.toSet() }
            return RoadFeatures(list, kinds.orEmpty())
        }

        /** Next feature of [kinds] within [range] m ahead of [travelled] m. */
        fun next(ahead: List<RouteFeature>, travelled: Double, kinds: Set<String>, range: Double): RouteFeature? =
            ahead.firstOrNull { it.at > travelled && it.at - travelled <= range && it.feature.kind in kinds }
    }
}
