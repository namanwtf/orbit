package org.orbitmaps.transit

import java.util.PriorityQueue
import kotlin.math.roundToInt

/**
 * A pedestrian graph the router may walk over instead of straight-line
 * estimates: the region pack's road/features foot network, fed in by the app.
 * transit-core itself fetches nothing — the app builds the graph from the
 * routing/features it already has on the device and hands it to [TransitRouter].
 *
 * Distances returned are real metres walked along the graph, so the router does
 * not pad them with its detour factor (unlike a straight-line estimate). When a
 * query asks for [stepFree], only step-free edges are walked, so a change or
 * access that can only be made by steps is reported unreachable.
 *
 * Implementations must be safe to call from the router's synchronised query
 * thread; they are read-only over a graph built once.
 */
public interface WalkGraph {
    /**
     * Walking distance in metres from the coordinate ([lat], [lon]) to each of
     * [stops] (pack stop indices), parallel to [stops]. A stop that cannot be
     * reached on foot within [maxMeters] (or, when [stepFree], with no step-free
     * path) is [Double.POSITIVE_INFINITY].
     */
    public fun accessMeters(
        pack: TransitPack,
        lat: Double,
        lon: Double,
        stops: IntArray,
        maxMeters: Double,
        stepFree: Boolean,
    ): DoubleArray

    /**
     * Walking distance in metres on the graph between stops [from] and [to], or
     * [Double.POSITIVE_INFINITY] when unreachable within [maxMeters] (or, when
     * [stepFree], with no step-free path).
     */
    public fun transferMeters(pack: TransitPack, from: Int, to: Int, maxMeters: Double, stepFree: Boolean): Double
}

/**
 * A [WalkGraph] over an in-memory pedestrian graph: nodes with coordinates and
 * undirected foot edges, each edge either step-free or not. Queries snap a
 * coordinate (or a stop) to the nearest node within [snapMeters] and run
 * Dijkstra; the result is the snap residual plus the shortest path plus the
 * target's snap residual. A coordinate with no node within [snapMeters] is
 * unreachable (so a partial graph leaves the rest to the router's straight-line
 * estimate). Build one with [Builder]; it is immutable and thread-safe
 * afterwards.
 */
public class OsmWalkGraph private constructor(
    private val nodeLat: DoubleArray,
    private val nodeLon: DoubleArray,
    private val edgeStart: IntArray,
    private val edgeTo: IntArray,
    private val edgeLen: DoubleArray,
    private val edgeStepFree: BooleanArray,
    private val snapMeters: Double,
) : WalkGraph {
    private val nodeCount = nodeLat.size
    private val grid = StopGrid(IntArray(nodeCount) { (nodeLat[it] * 1e6).roundToInt() }, IntArray(nodeCount) { (nodeLon[it] * 1e6).roundToInt() })

    // Stop -> nearest node (and straight residual), computed once per pack and reused.
    private var snapPack: TransitPack? = null
    private var stopNode: IntArray = IntArray(0)
    private var stopResidual: DoubleArray = DoubleArray(0)

    private class Entry(val node: Int, val dist: Double)

    @Synchronized
    private fun ensureSnap(pack: TransitPack) {
        if (snapPack === pack) return
        val n = pack.stopCount
        val node = IntArray(n)
        val residual = DoubleArray(n)
        for (s in 0 until n) {
            val snap = nearest(pack.stopLat(s), pack.stopLon(s))
            node[s] = snap.node
            residual[s] = snap.residual
        }
        stopNode = node
        stopResidual = residual
        snapPack = pack
    }

    private class Snap(val node: Int, val residual: Double)

    private fun nearest(lat: Double, lon: Double): Snap {
        var best = -1
        var bestD = Double.POSITIVE_INFINITY
        grid.forEachWithin(lat, lon, snapMeters) { node, d ->
            if (d < bestD) {
                bestD = d
                best = node
            }
        }
        return Snap(best, if (best < 0) Double.POSITIVE_INFINITY else bestD)
    }

    /** Shortest-path metres from [src] to every node within [cap]; [Double.POSITIVE_INFINITY] beyond. */
    private fun dijkstra(src: Int, cap: Double, stepFree: Boolean): DoubleArray {
        val dist = DoubleArray(nodeCount) { Double.POSITIVE_INFINITY }
        if (src < 0) return dist
        dist[src] = 0.0
        val pq = PriorityQueue<Entry>(compareBy { it.dist })
        pq.add(Entry(src, 0.0))
        while (pq.isNotEmpty()) {
            val e = pq.poll()
            if (e.dist > dist[e.node]) continue
            if (e.dist > cap) break
            for (i in edgeStart[e.node] until edgeStart[e.node + 1]) {
                if (stepFree && !edgeStepFree[i]) continue
                val v = edgeTo[i]
                val nd = e.dist + edgeLen[i]
                if (nd < dist[v]) {
                    dist[v] = nd
                    pq.add(Entry(v, nd))
                }
            }
        }
        return dist
    }

    override fun accessMeters(
        pack: TransitPack,
        lat: Double,
        lon: Double,
        stops: IntArray,
        maxMeters: Double,
        stepFree: Boolean,
    ): DoubleArray {
        ensureSnap(pack)
        val out = DoubleArray(stops.size) { Double.POSITIVE_INFINITY }
        val src = nearest(lat, lon)
        if (src.node < 0) return out
        val dist = dijkstra(src.node, maxMeters, stepFree)
        for (i in stops.indices) {
            val s = stops[i]
            val sn = stopNode[s]
            if (sn < 0) continue
            val d = dist[sn]
            if (!d.isFinite()) continue
            val m = src.residual + d + stopResidual[s]
            if (m <= maxMeters) out[i] = m
        }
        return out
    }

    override fun transferMeters(pack: TransitPack, from: Int, to: Int, maxMeters: Double, stepFree: Boolean): Double {
        ensureSnap(pack)
        if (from !in stopNode.indices || to !in stopNode.indices) return Double.POSITIVE_INFINITY
        val a = stopNode[from]
        val b = stopNode[to]
        if (a < 0 || b < 0) return Double.POSITIVE_INFINITY
        val dist = dijkstra(a, maxMeters, stepFree)
        val d = dist[b]
        if (!d.isFinite()) return Double.POSITIVE_INFINITY
        val m = stopResidual[from] + d + stopResidual[to]
        return if (m <= maxMeters) m else Double.POSITIVE_INFINITY
    }

    /**
     * Builds an [OsmWalkGraph]. Add nodes (the coordinates of path junctions and
     * endpoints), keep each returned index, then connect them with undirected
     * foot edges; [build] freezes the graph.
     */
    public class Builder {
        private val lat = ArrayList<Double>()
        private val lon = ArrayList<Double>()
        private val from = ArrayList<Int>()
        private val to = ArrayList<Int>()
        private val len = ArrayList<Double>()
        private val stepFree = ArrayList<Boolean>()

        /** Adds a node at ([lat], [lon]); returns its index for [edge]. */
        public fun node(lat: Double, lon: Double): Int {
            this.lat.add(lat)
            this.lon.add(lon)
            return this.lat.size - 1
        }

        /**
         * A walkable edge between nodes [a] and [b], [meters] long (>= 0), in
         * both directions. [stepFree] is false when it involves steps or a
         * barrier that a step-free route must avoid.
         */
        public fun edge(a: Int, b: Int, meters: Double, stepFree: Boolean = true): Builder {
            require(a in lat.indices && b in lat.indices) { "edge between unknown nodes" }
            require(meters >= 0.0 && meters.isFinite()) { "edge length must be finite and non-negative" }
            from.add(a); to.add(b); len.add(meters); this.stepFree.add(stepFree)
            from.add(b); to.add(a); len.add(meters); this.stepFree.add(stepFree)
            return this
        }

        /** [meters] taken as the straight-line distance between [a] and [b]. */
        public fun straightEdge(a: Int, b: Int, stepFree: Boolean = true): Builder {
            val m = Geo.distanceMeters(lat[a], lon[a], lat[b], lon[b])
            return edge(a, b, m, stepFree)
        }

        /** Freeze into an [OsmWalkGraph]; [snapMeters] is how far a coordinate may be from a node to use it. */
        public fun build(snapMeters: Double = 150.0): OsmWalkGraph {
            val n = lat.size
            val m = from.size
            val deg = IntArray(n + 1)
            for (f in from) deg[f + 1]++
            for (i in 0 until n) deg[i + 1] += deg[i]
            val start = deg.copyOf()
            val fill = deg.copyOf()
            val eTo = IntArray(m)
            val eLen = DoubleArray(m)
            val eSf = BooleanArray(m)
            for (i in 0 until m) {
                val at = fill[from[i]]++
                eTo[at] = to[i]
                eLen[at] = len[i]
                eSf[at] = stepFree[i]
            }
            return OsmWalkGraph(lat.toDoubleArray(), lon.toDoubleArray(), start, eTo, eLen, eSf, snapMeters)
        }
    }
}
