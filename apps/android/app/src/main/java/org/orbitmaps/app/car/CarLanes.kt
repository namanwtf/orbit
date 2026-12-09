package org.orbitmaps.app.car

import org.orbitmaps.app.nav.Lane

/** One lane of the car screen's lanes image: the arrow drawn ([Lane.shown]), and how it is drawn. */
data class CarLaneCell(val shown: String, val recommended: Boolean, val closed: Boolean)

/**
 * Everything the car screen's lanes image is drawn from, and so the key it is cached by
 * ([CarLaneImageCache]): the lanes, the driving side (U-turn arrows) and whether they are an estimate.
 * Distances, times and road names are not in it, so the 1 Hz guidance updates between two
 * junctions reuse one bitmap.
 */
data class CarLaneSignature(
    val cells: List<CarLaneCell>,
    val leftHandTraffic: Boolean,
    /** Estimated from the map's lane counts, not the router's lanes: drawn with dashed cells and a "≈". */
    val estimated: Boolean,
)

/**
 * The turn card's lanes on the car screen, by the phone's rules: shown only with two or more lanes
 * (the phone's TurnCardLanes), the lane to take marked recommended, a lane closed to cars never, and
 * an estimate drawn as one. Pure, so it runs in plain JVM tests.
 */
object CarLanes {
    /** Fewer lanes than this are not worth a strip (the phone's turn card shows none either). */
    const val MIN_LANES = 2

    fun shown(lanes: List<Lane>): Boolean = lanes.size >= MIN_LANES

    /** The host's lane model: one entry per lane, its markings as `LaneDirection` shapes. Empty below [MIN_LANES]. */
    fun shapes(lanes: List<Lane>, leftHandTraffic: Boolean): List<List<CarLaneShape>> =
        if (shown(lanes)) lanes.map { CarManeuvers.laneShapes(it, leftHandTraffic) } else emptyList()

    /** What the lanes image shows, or null when there is no strip to show. */
    fun signature(lanes: List<Lane>, leftHandTraffic: Boolean, estimated: Boolean): CarLaneSignature? {
        if (!shown(lanes)) return null
        val cells = lanes.map { CarLaneCell(it.shown.replace('_', ' ').trim(), recommended = it.valid && !it.closed, closed = it.closed) }
        return CarLaneSignature(cells, leftHandTraffic, estimated)
    }
}

/**
 * The last few lanes images, by [CarLaneSignature]: a junction's image is drawn once, not on every
 * guidance update (battery). Small on purpose: a trip only ever needs the current junction's image
 * and the one before it, and each is a bitmap.
 */
class CarLaneImageCache<V : Any>(private val maxEntries: Int = 3, private val draw: (CarLaneSignature) -> V) {
    private val entries = object : LinkedHashMap<CarLaneSignature, V>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CarLaneSignature, V>?): Boolean = size > maxEntries
    }

    @Synchronized
    fun get(signature: CarLaneSignature): V = entries.getOrPut(signature) { draw(signature) }

    val size: Int @Synchronized get() = entries.size
}
