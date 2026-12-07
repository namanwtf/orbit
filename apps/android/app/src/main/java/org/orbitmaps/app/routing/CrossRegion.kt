package org.orbitmaps.app.routing

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.Supersession
import kotlin.math.abs

/**
 * A point where a trip passes from one region's roads to the next: a road both
 * regions' tiles hold. [bearing] is the direction of travel there (the first
 * route part ends heading that way, the second starts heading that way).
 */
data class Crossing(val at: LngLat, val roadRank: Int, val bearing: Double, val label: String)

/**
 * One way to route a trip over several installed regions: the regions in the
 * order they are driven and the crossing between each two of them
 * ([seams] has one fewer entry). [heuristicM] is the straight-line estimate it
 * was ranked by (metres, with a penalty for small roads).
 */
class CrossPlan(val regions: List<InstalledRegion>, val seams: List<Crossing>, val heuristicM: Double) {
    init {
        require(regions.size >= 2 && seams.size == regions.size - 1) { "a plan has n regions and n-1 crossings" }
    }

    val key: String get() = regions.joinToString(">") { it.pack.id } + "@" + seams.joinToString(",") { "%.4f/%.4f".format(it.at.lon, it.at.lat) }
}

/** Why no plan could be made, for the message and for deciding what to offer. */
enum class CrossGap {
    /** Nothing installed holds the start. */
    NO_START,

    /** Nothing installed holds the destination. */
    NO_END,

    /** One installed region holds both ends: the trip is not across regions (the message is the single region's). */
    SAME_REGION,

    /** The installed regions that hold the two ends do not touch: a region between them is missing. */
    NOT_CONNECTED,

    /** Neighbouring regions are installed but their packs list no border gateways (built before the feature). */
    NEEDS_UPDATE,

    /** Neighbouring regions with gateway lists have no road that crosses between them. */
    NO_CROSSING,

    /** The trip needed more part routes than the phone works out for one request: not every crossing was tried. */
    TOO_MANY_PARTS,
}

sealed class CrossPlans {
    class Found(val plans: List<CrossPlan>) : CrossPlans()
    class None(val gap: CrossGap, val regions: List<InstalledRegion> = emptyList()) : CrossPlans()
}

/**
 * Which installed regions a trip can be driven over, one after the other, and where it passes
 * from each to the next. Plain Kotlin, unit-tested. The router joins the parts
 * ([CrossRegionRouter], [RouteStitch]).
 *
 * Regions are tiles of separate builds, so a route cannot run through two of them at once; each
 * part of the trip is routed in one region's tiles and the parts meet at a border gateway
 * (infra/scripts/border_gateways.py). Chains are at most [MAX_REGIONS] regions long (A, B, C).
 */
object CrossRegion {
    const val MAX_REGIONS = 3

    /** Crossings tried per chain of regions (each is a pair of route parts to compute). */
    const val CROSSINGS_PER_CHAIN = 3

    /** Chains of regions looked at, best first. */
    const val MAX_CHAINS = 3

    /** Candidates (a chain and its crossings) returned in all. */
    const val MAX_PLANS = 6

    /** Regions whose boxes are this close are neighbours (their packs overlap or touch). */
    const val NEIGHBOUR_M = 2_000.0

    /** Two crossings of the same road closer together than this are one; chosen candidates are at least this far apart. */
    const val SPACING_M = 4_000.0

    /** Crossings kept per seam before they are combined for a chain of three. */
    private const val PER_SEAM = 8

    /** Distance a crossing counts as longer per road class (motorway … tertiary): the small roads are slow. */
    private val RANK_PENALTY_M = doubleArrayOf(0.0, 0.0, 2_000.0, 6_000.0, 12_000.0)

    private fun penalty(rank: Int) = RANK_PENALTY_M[rank.coerceIn(0, RANK_PENALTY_M.size - 1)]

    /** Metres between two boxes (west, south, east, north); 0 when they overlap. */
    fun gapM(a: List<Double>, b: List<Double>): Double {
        val dx = maxOf(0.0, maxOf(a[0], b[0]) - minOf(a[2], b[2]))
        val dy = maxOf(0.0, maxOf(a[1], b[1]) - minOf(a[3], b[3]))
        val lat = (maxOf(a[1], b[1]) + minOf(a[3], b[3])) / 2
        return kotlin.math.hypot(dx * 111_320.0 * kotlin.math.cos(Math.toRadians(lat)), dy * 110_574.0)
    }

    private fun neighbours(a: InstalledRegion, b: InstalledRegion): Boolean =
        gapM(a.pack.bbox, b.pack.bbox) <= NEIGHBOUR_M &&
            // An old region and the part that replaced it hold the same roads: no crossing between them.
            !Supersession.replaces(a.pack, b.pack) && !Supersession.replaces(b.pack, a.pack)

    /**
     * The crossings from [from] into [to]: [from]'s gateways that may be driven out of it and lie in
     * [to]'s box, and [to]'s gateways that may be driven into it and lie in [from]'s box, thinned so
     * two of the same road (the two lanes, two ways of one road) are one.
     */
    fun crossings(from: InstalledRegion, to: InstalledRegion, gateways: (InstalledRegion) -> RegionGateways): List<Crossing> {
        val all = ArrayList<Crossing>()
        for (g in gateways(from).items) {
            if (g.dir == GateDir.IN) continue
            if (RoutingRegions.distanceOutside(to.pack.bbox, g.at) > RoutingRegions.NEAR_EDGE_M) continue
            all.add(Crossing(g.at, g.roadRank, g.leavingBearing, g.label))
        }
        for (g in gateways(to).items) {
            if (g.dir == GateDir.OUT) continue
            if (RoutingRegions.distanceOutside(from.pack.bbox, g.at) > RoutingRegions.NEAR_EDGE_M) continue
            all.add(Crossing(g.at, g.roadRank, g.enteringBearing, g.label))
        }
        // The same road seen from both packs, or twice in one: keep the best class, then the first.
        val kept = ArrayList<Crossing>()
        for (c in all.sortedWith(compareBy({ it.roadRank }, { it.at.lon }, { it.at.lat }))) {
            if (kept.none { k -> abs(angleDelta(k.bearing, c.bearing)) < 60 && haversine(k.at, c.at) < 400.0 }) kept.add(c)
        }
        return kept
    }

    /** Routing regions that hold [p], or are within [RoutingRegions.NEAR_EDGE_M] of holding it. */
    private fun holding(routable: List<InstalledRegion>, p: LngLat) =
        routable.filter { RoutingRegions.distanceOutside(it.pack.bbox, p) <= RoutingRegions.NEAR_EDGE_M }

    /** Chains of 2..[MAX_REGIONS] neighbouring regions from one that holds [start] to one that holds [end]. */
    fun chains(routable: List<InstalledRegion>, start: List<InstalledRegion>, end: Set<String>): List<List<InstalledRegion>> {
        val out = ArrayList<List<InstalledRegion>>()
        fun walk(path: List<InstalledRegion>) {
            val last = path.last()
            if (path.size >= 2 && last.pack.id in end) out.add(path)
            if (path.size == MAX_REGIONS) return
            for (next in routable) {
                if (path.any { it.pack.id == next.pack.id } || !neighbours(last, next)) continue
                walk(path + next)
            }
        }
        for (s in start) walk(listOf(s))
        return out
    }

    /** Picks the cheapest crossings that are at least [SPACING_M] apart from each other, up to [n]. */
    private fun spaced(cands: List<Pair<Crossing, Double>>, n: Int): List<Pair<Crossing, Double>> {
        val out = ArrayList<Pair<Crossing, Double>>()
        for (c in cands.sortedBy { it.second }) {
            if (out.size == n) break
            if (out.none { haversine(it.first.at, c.first.at) < SPACING_M }) out.add(c)
        }
        return out
    }

    /**
     * The ways to drive from [origin] to [destination] over several installed regions, best first by
     * straight-line cost: [origin] to the crossing, crossing to the next, … to [destination], plus a penalty
     * for small roads. [None] says what is missing.
     */
    fun plans(
        regions: List<InstalledRegion>,
        origin: LngLat,
        destination: LngLat,
        gateways: (InstalledRegion) -> RegionGateways,
    ): CrossPlans {
        val routable = regions.filter { it.file(PackKind.ROUTING) != null }
        val start = holding(routable, origin)
        if (start.isEmpty()) return CrossPlans.None(CrossGap.NO_START)
        val end = holding(routable, destination)
        if (end.isEmpty()) return CrossPlans.None(CrossGap.NO_END)
        val chains = chains(routable, start, end.mapTo(HashSet()) { it.pack.id })
        if (chains.isEmpty()) {
            val together = start.any { s -> end.any { it.pack.id == s.pack.id } }
            return CrossPlans.None(if (together) CrossGap.SAME_REGION else CrossGap.NOT_CONNECTED)
        }

        val ranked = ArrayList<CrossPlan>()
        for (chain in chains) {
            val seams = chain.zipWithNext().map { (a, b) -> crossings(a, b, gateways) }
            if (seams.any { it.isEmpty() }) continue
            ranked.addAll(chainPlans(chain, seams, origin, destination))
        }
        if (ranked.isEmpty()) {
            // Neighbours with no gateway list at all: packs from before the feature.
            val stale = chains.flatten().distinctBy { it.pack.id }.filter { !gateways(it).known }
            return if (stale.isNotEmpty()) CrossPlans.None(CrossGap.NEEDS_UPDATE, stale) else CrossPlans.None(CrossGap.NO_CROSSING)
        }
        // A chain's crossings may not all be good: best plans over all chains, a few chains at most.
        val byChain = ranked.groupBy { p -> p.regions.joinToString(">") { it.pack.id } }
            .values.sortedBy { plans -> plans.minOf { it.heuristicM } }.take(MAX_CHAINS)
        val flat = byChain.flatten().sortedBy { it.heuristicM }.take(MAX_PLANS)
        return CrossPlans.Found(flat)
    }

    private fun chainPlans(chain: List<InstalledRegion>, seams: List<List<Crossing>>, o: LngLat, d: LngLat): List<CrossPlan> {
        if (chain.size == 2) {
            val scored = seams[0].map { c -> c to haversine(o, c.at) + haversine(c.at, d) + penalty(c.roadRank) }
            return spaced(scored, CROSSINGS_PER_CHAIN).map { (c, cost) -> CrossPlan(chain, listOf(c), cost) }
        }
        // Three regions: the best few crossings of each seam by detour, then their combinations.
        val first = spaced(seams[0].map { c -> c to haversine(o, c.at) + haversine(c.at, d) + penalty(c.roadRank) }, PER_SEAM)
        val second = spaced(seams[1].map { c -> c to haversine(o, c.at) + haversine(c.at, d) + penalty(c.roadRank) }, PER_SEAM)
        val combos = ArrayList<Triple<Crossing, Crossing, Double>>()
        for ((a, _) in first) for ((b, _) in second) {
            combos.add(Triple(a, b, haversine(o, a.at) + haversine(a.at, b.at) + haversine(b.at, d) + penalty(a.roadRank) + penalty(b.roadRank)))
        }
        val picked = ArrayList<Triple<Crossing, Crossing, Double>>()
        for (c in combos.sortedBy { it.third }) {
            if (picked.size == CROSSINGS_PER_CHAIN) break
            // Candidates that differ: not both crossings close to an accepted one.
            if (picked.none { haversine(it.first.at, c.first.at) < SPACING_M && haversine(it.second.at, c.second.at) < SPACING_M }) picked.add(c)
        }
        return picked.map { (a, b, cost) -> CrossPlan(chain, listOf(a, b), cost) }
    }

    /**
     * The words for a trip that cannot be routed across regions ([gap]); null when there is
     * nothing more to say than the generic message.
     */
    fun message(gap: CrossGap, regions: List<InstalledRegion>): String? = when (gap) {
        CrossGap.NEEDS_UPDATE ->
            "No offline route across regions yet: update " +
                (regions.map { it.pack.name }.distinct().takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "your regions") +
                " in Offline regions (the new data lists where roads cross between regions), " +
                "or turn off Private mode in Settings to route online."
        CrossGap.NOT_CONNECTED ->
            "No offline route: the regions on this trip do not meet. Download the regions between them in Offline regions, " +
                "or turn off Private mode in Settings to route online."
        CrossGap.NO_CROSSING ->
            "No offline route: no road joins these regions in the offline data. " +
                "Turn off Private mode in Settings to route online."
        CrossGap.TOO_MANY_PARTS ->
            "No offline route: this trip crosses between regions too often to work out on the phone in one go. " +
                "Try it with fewer stops, or turn off Private mode in Settings to route online."
        CrossGap.NO_START, CrossGap.NO_END, CrossGap.SAME_REGION -> null
    }
}
