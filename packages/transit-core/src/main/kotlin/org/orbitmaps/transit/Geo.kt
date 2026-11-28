package org.orbitmaps.transit

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A WGS84 coordinate in degrees. */
public data class LatLon(val lat: Double, val lon: Double)

public object Geo {
    private const val EARTH_RADIUS_M = 6_371_008.8

    /** Great-circle distance in metres. */
    public fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2).let { it * it } + cos(p1) * cos(p2) * sin(dl / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(a)))
    }
}

/**
 * Uniform grid over the pack's stops for radius queries. Cells are [cellMeters]
 * tall; their width in degrees follows the cosine of each row's latitude.
 */
internal class StopGrid(val latE6: IntArray, val lonE6: IntArray, cellMeters: Double = 250.0) {
    val cellLat = cellMeters / 111_320.0
    val keys: LongArray
    val start: IntArray
    val members: IntArray

    init {
        val n = latE6.size
        val cell = LongArray(n) { keyOf(latE6[it] / 1e6, lonE6[it] / 1e6) }
        val order = (0 until n).sortedWith(compareBy({ cell[it] }, { it }))
        members = order.toIntArray()
        val uniq = ArrayList<Long>()
        val starts = ArrayList<Int>()
        for ((i, s) in order.withIndex()) {
            if (uniq.isEmpty() || uniq.last() != cell[s]) {
                uniq.add(cell[s])
                starts.add(i)
            }
        }
        starts.add(n)
        keys = uniq.toLongArray()
        start = starts.toIntArray()
    }

    fun row(lat: Double): Int = floor(lat / cellLat).toInt()

    fun cellLon(row: Int): Double {
        val centre = kotlin.math.abs(row + 0.5) * cellLat
        return cellLat / max(cos(Math.toRadians(min(centre, 89.0))), 1e-6)
    }

    fun key(row: Int, col: Int): Long = (row.toLong() shl 32) or (col.toLong() and 0xFFFFFFFFL)

    private fun keyOf(lat: Double, lon: Double): Long {
        val r = row(lat)
        return key(r, floor(lon / cellLon(r)).toInt())
    }

    /** Calls [visit] with (stop, metres) for every stop within [radiusMeters]. */
    inline fun forEachWithin(lat: Double, lon: Double, radiusMeters: Double, visit: (Int, Double) -> Unit) {
        val dLat = radiusMeters / 111_320.0
        val dLon = dLat / max(cos(Math.toRadians(min(kotlin.math.abs(lat) + dLat, 89.0))), 1e-6)
        for (r in row(lat - dLat)..row(lat + dLat)) {
            val w = cellLon(r)
            for (c in floor((lon - dLon) / w).toInt()..floor((lon + dLon) / w).toInt()) {
                val k = keys.binarySearch(key(r, c))
                if (k < 0) continue
                for (i in start[k] until start[k + 1]) {
                    val s = members[i]
                    val d = Geo.distanceMeters(lat, lon, latE6[s] / 1e6, lonE6[s] / 1e6)
                    if (d <= radiusMeters) visit(s, d)
                }
            }
        }
    }
}
