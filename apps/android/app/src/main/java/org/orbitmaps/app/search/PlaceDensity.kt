package org.orbitmaps.app.search

import org.orbitmaps.app.geo.LngLat
import kotlin.math.cos
import kotlin.math.floor

/**
 * How many named places (shops, cafés, offices, schools, named streets…) the
 * region's search index has around a point: a coarse, offline signal for
 * "built-up area" that needs no extra pack data. Cells are about 500 m square.
 *
 * It is a heuristic: OSM coverage varies (dense in Amsterdam, sparse in parts
 * of Delhi NCR), so the threshold is low and callers combine it with other
 * hints. Memory: two arrays, one entry per non-empty cell.
 */
class PlaceDensity private constructor(private val keys: LongArray, private val counts: IntArray) {

    val cells: Int get() = keys.size

    /** Named places in the 3 × 3 cells around [p] (about 1.5 km × 1.5 km). */
    fun around(p: LngLat): Int {
        if (keys.isEmpty()) return 0
        val row = row(p.lat)
        var n = 0
        for (r in row - 1..row + 1) {
            val col = col(p.lon, r)
            for (c in col - 1..col + 1) {
                val i = keys.binarySearch(key(r, c))
                if (i >= 0) n += counts[i]
            }
        }
        return n
    }

    /** True when [p] lies in a built-up area by this index, null when the index has nothing to say. */
    fun isUrban(p: LngLat): Boolean? = if (keys.isEmpty()) null else around(p) >= URBAN_THRESHOLD

    class Builder {
        private val map = HashMap<Long, Int>()

        fun add(kind: String, lon: Double, lat: Double) {
            if (kind !in COUNTED || !lon.isFinite() || !lat.isFinite()) return
            val r = row(lat)
            val k = key(r, col(lon, r))
            map[k] = (map[k] ?: 0) + 1
        }

        fun build(): PlaceDensity {
            val keys = map.keys.toLongArray().also { it.sort() }
            return PlaceDensity(keys, IntArray(keys.size) { map.getValue(keys[it]) })
        }
    }

    companion object {
        /** Cell height in degrees of latitude (≈ 500 m). */
        private const val CELL_DEG = 0.0045

        /**
         * Places in 3 × 3 cells for "urban". A village centre with a few shops and
         * named streets passes; open country with a fuel station does not.
         */
        const val URBAN_THRESHOLD = 20

        /** Kinds that mark where people live and work; cities/areas are labels, not density. */
        private val COUNTED = setOf(
            "road", "shop", "food", "amenity", "office", "education", "worship", "hotel",
            "mall", "hospital", "stop", "metro", "station", "landmark", "park", "residential",
        )

        val EMPTY = PlaceDensity(LongArray(0), IntArray(0))

        private fun row(lat: Double): Int = floor(lat / CELL_DEG).toInt()

        private fun col(lon: Double, row: Int): Int {
            val lat = (row + 0.5) * CELL_DEG
            val w = CELL_DEG / cos(Math.toRadians(lat.coerceIn(-85.0, 85.0)))
            return floor(lon / w).toInt()
        }

        private fun key(row: Int, col: Int): Long = (row.toLong() shl 32) or (col.toLong() and 0xFFFFFFFFL)
    }
}
