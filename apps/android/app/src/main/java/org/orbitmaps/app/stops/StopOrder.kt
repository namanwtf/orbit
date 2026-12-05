package org.orbitmaps.app.stops

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine

/**
 * "Optimise order": the visiting order of the stops between a fixed start
 * and a fixed destination with the shortest straight-line total: nearest
 * neighbour from the start, then 2-opt swaps until no reversal of a
 * stretch shortens it. Straight-line distances only (works offline and
 * instantly for a handful of stops); the destination stays last. When the
 * result is not clearly shorter than the given order, that order is kept.
 */
object StopOrder {
    /** Fewer stops than this have nothing worth reordering (the sheet offers it from here). */
    const val MIN_STOPS = 3

    private const val MIN_GAIN = 0.005
    private const val MAX_PASSES = 50

    /** The new order as indices into [stops]: a permutation, the identity when nothing is gained. */
    fun optimise(start: LngLat, stops: List<LngLat>, destination: LngLat): List<Int> {
        val identity = stops.indices.toList()
        if (stops.size < 2) return identity
        val improved = twoOpt(start, stops, destination, nearestNeighbour(start, stops))
        val before = length(start, stops, destination, identity)
        val after = length(start, stops, destination, improved)
        return if (after < before * (1 - MIN_GAIN)) improved else identity
    }

    /** Straight-line metres start, then the stops in [order], then the destination. */
    fun length(start: LngLat, stops: List<LngLat>, destination: LngLat, order: List<Int>): Double {
        var total = 0.0
        var at = start
        for (i in order) {
            total += haversine(at, stops[i])
            at = stops[i]
        }
        return total + haversine(at, destination)
    }

    private fun nearestNeighbour(start: LngLat, stops: List<LngLat>): List<Int> {
        val left = stops.indices.toMutableList()
        val order = ArrayList<Int>(stops.size)
        var at = start
        while (left.isNotEmpty()) {
            val next = left.minBy { haversine(at, stops[it]) }
            left.remove(next)
            order.add(next)
            at = stops[next]
        }
        return order
    }

    private fun twoOpt(start: LngLat, stops: List<LngLat>, destination: LngLat, from: List<Int>): List<Int> {
        val order = from.toMutableList()
        var best = length(start, stops, destination, order)
        var improved = true
        var passes = 0
        while (improved && passes++ < MAX_PASSES) {
            improved = false
            for (i in 0 until order.size - 1) {
                for (j in i + 1 until order.size) {
                    val candidate = order.toMutableList().apply { subList(i, j + 1).reverse() }
                    val l = length(start, stops, destination, candidate)
                    if (l < best - 1e-6) {
                        best = l
                        order.clear()
                        order.addAll(candidate)
                        improved = true
                    }
                }
            }
        }
        return order
    }
}
