package org.orbitmaps.app.stops

import org.orbitmaps.app.Place
import org.orbitmaps.app.geo.haversine

/** The new list after an edit, and a short note for the user when the edit was refused. */
data class StopChange(val stops: List<Place>, val note: String? = null) {
    val changed: Boolean get() = note == null
}

/**
 * Edits of the stops between the start and the destination (the destination
 * itself is not in the list: it is always last). At most [MAX_TOTAL] places
 * in all, the destination included. Plain list operations, no state.
 */
object StopPlan {
    /** Stops plus the destination. */
    const val MAX_TOTAL = 8

    /** Stops between the start and the destination. */
    const val MAX_STOPS = MAX_TOTAL - 1

    /** A place this close to a stop or the destination is the same place. */
    const val SAME_PLACE_M = 25.0

    fun canAdd(count: Int): Boolean = count < MAX_STOPS

    /** Are [a] and [b] the same place (within [SAME_PLACE_M])? */
    fun sameAs(a: Place, b: Place): Boolean = haversine(a.position, b.position) < SAME_PLACE_M

    private fun same(a: Place, b: Place): Boolean = sameAs(a, b)

    private fun refusal(stops: List<Place>, place: Place, destination: Place?): String? = when {
        !canAdd(stops.size) -> "A route can have up to $MAX_STOPS stops before the destination."
        stops.any { same(it, place) } -> "${place.name} is already a stop."
        destination != null && same(destination, place) -> "${place.name} is already the destination."
        else -> null
    }

    /** [place] as the last stop before the destination. */
    fun add(stops: List<Place>, place: Place, destination: Place?): StopChange =
        refusal(stops, place, destination)?.let { StopChange(stops, it) } ?: StopChange(stops + place)

    /** [place] as the first stop (the next one on a trip). */
    fun addFirst(stops: List<Place>, place: Place, destination: Place?): StopChange =
        refusal(stops, place, destination)?.let { StopChange(stops, it) } ?: StopChange(listOf(place) + stops)

    /** [place] at [index] (0 = first stop). */
    fun insert(stops: List<Place>, index: Int, place: Place, destination: Place?): StopChange =
        refusal(stops, place, destination)?.let { StopChange(stops, it) }
            ?: StopChange(stops.toMutableList().apply { add(index.coerceIn(0, size), place) })

    fun remove(stops: List<Place>, index: Int): List<Place> =
        if (index in stops.indices) stops.filterIndexed { i, _ -> i != index } else stops

    /** The stop at [from] moved to position [to] (clamped); the others keep their order. */
    fun move(stops: List<Place>, from: Int, to: Int): List<Place> {
        if (from !in stops.indices) return stops
        val target = to.coerceIn(0, stops.lastIndex)
        if (target == from) return stops
        val list = stops.toMutableList()
        list.add(target, list.removeAt(from))
        return list
    }

    /** One step up (-1) or down (+1). */
    fun moveBy(stops: List<Place>, index: Int, delta: Int): List<Place> = move(stops, index, index + delta)

    /**
     * Where a place [newAlongM] metres along the route goes among stops that
     * are at [stopsAlongM] (ascending along the route): before the first
     * stop that lies further on.
     */
    fun insertIndexAlong(stopsAlongM: List<Double>, newAlongM: Double): Int {
        val i = stopsAlongM.indexOfFirst { it > newAlongM }
        return if (i < 0) stopsAlongM.size else i
    }

    /** [stops] reordered by [order] (indices into [stops], as [StopOrder.optimise] returns). */
    fun reorder(stops: List<Place>, order: List<Int>): List<Place> =
        if (order.size == stops.size && order.toSet() == stops.indices.toSet()) order.map { stops[it] } else stops
}
