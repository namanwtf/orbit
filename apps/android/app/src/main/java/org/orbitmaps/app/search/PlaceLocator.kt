package org.orbitmaps.app.search

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import kotlin.math.cos
import kotlin.math.floor

/** A named place found by [PlaceLocator], [distanceM] metres from the point asked about. */
data class NearName(val name: String, val kind: String, val distanceM: Double)

/** A place of the index with its stored position, [distanceM] metres from the point asked about. */
data class LocatedPlace(val name: String, val kind: String, val lon: Double, val lat: Double, val distanceM: Double)

/**
 * Says where a point is, offline, from a region pack's place index: the
 * nearest meaningful named place within a few hundred metres (a landmark, a
 * shop, a station…) and the suburb and city around. Used for a dropped pin
 * ("Near Max Hospital, Sector 29, Gurgaon") instead of bare coordinates.
 *
 * The index holds points, not outlines, so the suburb and city are the
 * nearest ones by their centre points within [AREA_RADIUS_M] and
 * [CITY_RADIUS_M], not a strict "contained in": near a boundary the wrong
 * neighbour can win. Collected in the same pass that builds the place index
 * ([Builder]), immutable afterwards, so any thread can ask.
 */
class PlaceLocator private constructor(
    private val names: Array<String>,
    private val kinds: Array<String>,
    private val lons: DoubleArray,
    private val lats: DoubleArray,
    private val ranks: IntArray,
    /** Landmark grid: sorted cell keys, start of each cell in [cellEntries] (one more than keys). */
    private val cellKeys: LongArray,
    private val cellStart: IntArray,
    private val cellEntries: IntArray,
    private val areas: IntArray,
    private val cities: IntArray,
) {
    val size: Int get() = names.size

    /** The most meaningful named place within [maxM] of [p]: close, and important when it is not the closest. */
    fun landmark(p: LngLat, maxM: Double = LANDMARK_RADIUS_M): NearName? {
        if (cellKeys.isEmpty()) return null
        val dLat = maxM / M_PER_DEG_LAT
        val dLon = maxM / (M_PER_DEG_LON * cos(Math.toRadians(p.lat.coerceIn(-85.0, 85.0))))
        var best = -1
        var bestScore = Double.POSITIVE_INFINITY
        var bestDist = 0.0
        for (r in cell(p.lat - dLat)..cell(p.lat + dLat)) {
            for (c in cell(p.lon - dLon)..cell(p.lon + dLon)) {
                val ci = cellKeys.binarySearch(key(r, c))
                if (ci < 0) continue
                for (j in cellStart[ci] until cellStart[ci + 1]) {
                    val e = cellEntries[j]
                    val d = haversine(p, LngLat(lons[e], lats[e]))
                    if (d > maxM) continue
                    val score = d - RANK_WEIGHT_M * ranks[e]
                    if (score < bestScore) {
                        best = e
                        bestScore = score
                        bestDist = d
                    }
                }
            }
        }
        return if (best < 0) null else NearName(names[best], kinds[best], bestDist)
    }

    /**
     * The places of the [wanted] kinds within [maxM] of [p], nearest first, at most [limit]: one entry per
     * place (its main name), for "Help improve the map" (places/MapQuestions). Settlements are never listed.
     */
    fun around(p: LngLat, maxM: Double, wanted: Set<String>, limit: Int): List<LocatedPlace> {
        if (cellKeys.isEmpty() || limit <= 0) return emptyList()
        val out = ArrayList<LocatedPlace>()
        forEachNear(p, maxM) { e ->
            if (kinds[e] !in wanted) return@forEachNear
            val d = haversine(p, LngLat(lons[e], lats[e]))
            if (d <= maxM) out += LocatedPlace(names[e], kinds[e], lons[e], lats[e], d)
        }
        out.sortBy { it.distanceM }
        return if (out.size > limit) out.subList(0, limit).toList() else out
    }

    /**
     * The place of [kind] at [lon], [lat] (to a few centimetres) when this index holds one, with its exact
     * stored position; null otherwise (a dropped pin, an online result, another region's place).
     */
    fun at(kind: String, lon: Double, lat: Double): LocatedPlace? {
        if (cellKeys.isEmpty() || !lon.isFinite() || !lat.isFinite()) return null
        var found: LocatedPlace? = null
        forEachNear(LngLat(lon, lat), 1.0) { e ->
            if (found == null && kinds[e] == kind && kotlin.math.abs(lons[e] - lon) < SAME_POSITION_DEG && kotlin.math.abs(lats[e] - lat) < SAME_POSITION_DEG) {
                found = LocatedPlace(names[e], kinds[e], lons[e], lats[e], 0.0)
            }
        }
        return found
    }

    private inline fun forEachNear(p: LngLat, maxM: Double, visit: (Int) -> Unit) {
        val dLat = maxM / M_PER_DEG_LAT
        val dLon = maxM / (M_PER_DEG_LON * cos(Math.toRadians(p.lat.coerceIn(-85.0, 85.0))))
        for (r in cell(p.lat - dLat)..cell(p.lat + dLat)) {
            for (c in cell(p.lon - dLon)..cell(p.lon + dLon)) {
                val ci = cellKeys.binarySearch(key(r, c))
                if (ci < 0) continue
                for (j in cellStart[ci] until cellStart[ci + 1]) visit(cellEntries[j])
            }
        }
    }

    /** The nearest suburb, neighbourhood or village centre within [AREA_RADIUS_M]. */
    fun area(p: LngLat): NearName? = nearest(areas, p, AREA_RADIUS_M)

    /** The nearest city or town centre within [CITY_RADIUS_M]. */
    fun city(p: LngLat): NearName? = nearest(cities, p, CITY_RADIUS_M)

    /** "Near Max Hospital, Sector 29, Gurgaon" (see [PinDescription]), or null when the index knows nothing around [p]. */
    fun describe(p: LngLat): String? = PinDescription.compose(landmark(p)?.name, area(p)?.name, city(p)?.name)

    private fun nearest(list: IntArray, p: LngLat, maxM: Double): NearName? {
        var best = -1
        var bestD = maxM
        for (e in list) {
            // cheap reject before the exact distance
            if (kotlin.math.abs(lats[e] - p.lat) * M_PER_DEG_LAT > bestD) continue
            val d = haversine(p, LngLat(lons[e], lats[e]))
            if (d <= bestD) {
                best = e
                bestD = d
            }
        }
        return if (best < 0) null else NearName(names[best], kinds[best], bestD)
    }

    /** Collects the places while the index is read: [add] for every row, then [build]. */
    class Builder {
        private val names = ArrayList<String>()
        private val kinds = ArrayList<String>()
        private var lons = DoubleArray(256)
        private var lats = DoubleArray(256)
        private var ranks = IntArray(256)
        private val seen = HashSet<Long>()

        fun add(name: CharSequence, kind: String, lon: Double, lat: Double, rank: Int) {
            if (kind in EXCLUDED || name.isBlank() || !lon.isFinite() || !lat.isFinite()) return
            // a place's name variants share its kind and position: the main entry came first
            if (!seen.add(PlaceExtra.key("", kind, lon, lat))) return
            if (names.size == lons.size) {
                lons = lons.copyOf(names.size * 2)
                lats = lats.copyOf(names.size * 2)
                ranks = ranks.copyOf(names.size * 2)
            }
            lons[names.size] = lon
            lats[names.size] = lat
            ranks[names.size] = rank
            names.add(name.toString())
            kinds.add(kind)
        }

        fun build(): PlaceLocator {
            val n = names.size
            val areas = ArrayList<Int>()
            val cities = ArrayList<Int>()
            val landmarks = ArrayList<Int>()
            for (i in 0 until n) {
                when (kinds[i]) {
                    "area" -> areas.add(i)
                    "city" -> cities.add(i)
                    else -> landmarks.add(i)
                }
            }
            val keyOf = LongArray(n) { key(cell(lats[it]), cell(lons[it])) }
            val order = landmarks.sortedBy { keyOf[it] }.toIntArray()
            val distinct = ArrayList<Long>()
            val starts = ArrayList<Int>()
            for ((pos, e) in order.withIndex()) {
                if (distinct.isEmpty() || distinct.last() != keyOf[e]) {
                    distinct.add(keyOf[e])
                    starts.add(pos)
                }
            }
            starts.add(order.size)
            return PlaceLocator(
                names.toTypedArray(), kinds.toTypedArray(), lons.copyOf(n), lats.copyOf(n), ranks.copyOf(n),
                distinct.toLongArray(), starts.toIntArray(), order, areas.toIntArray(), cities.toIntArray(),
            )
        }
    }

    companion object {
        /** A pin this close to a named place is "near" it. */
        const val LANDMARK_RADIUS_M = 300.0
        const val AREA_RADIUS_M = 5_000.0
        const val CITY_RADIUS_M = 30_000.0

        /** A place of rank 100 counts as this many times [RANK_WEIGHT_M] metres closer: an important place beats a nearer shop. */
        const val RANK_WEIGHT_M = 2.0

        /** Kinds that are not "near" anything: roads (one entry per km), address entries, settlements (used as the locality), world kinds. */
        private val EXCLUDED = setOf("road", AddressQuery.KIND, "country", "region")

        /**
         * Two positions closer than this (≈ 10 cm) are the same point: the index rounds to 1 m and
         * the search engine keeps micro-degrees, so a hit's position matches its row's to this.
         */
        private const val SAME_POSITION_DEG = 1e-6

        /** Grid cell size in degrees (≈ 330 m). */
        private const val CELL_DEG = 0.003
        private const val M_PER_DEG_LAT = 110_540.0
        private const val M_PER_DEG_LON = 111_320.0

        val EMPTY: PlaceLocator = Builder().build()

        private fun cell(deg: Double): Int = floor(deg / CELL_DEG).toInt()

        private fun key(row: Int, col: Int): Long = (row.toLong() shl 32) or (col.toLong() and 0xFFFFFFFFL)
    }
}

/** The words of a dropped pin's description. Pure, so the wording is unit-tested. */
object PinDescription {
    /** The title of a dropped pin before (or without) a description. */
    const val DEFAULT_TITLE = "Dropped pin"

    /**
     * "Near [landmark], [area], [city]": the locality parts are left out when
     * missing or when one repeats another ("Gurgaon" as both suburb and city),
     * and without a landmark it is the locality alone ("Sector 29, Gurgaon").
     * Null when nothing is known.
     */
    fun compose(landmark: String?, area: String?, city: String?): String? {
        val lm = landmark?.trim()?.ifEmpty { null }
        val parts = ArrayList<String>(2)
        for (raw in listOf(area, city)) {
            val s = raw?.trim()?.ifEmpty { null } ?: continue
            if (parts.none { it.equals(s, ignoreCase = true) } && !s.equals(lm, ignoreCase = true)) parts.add(s)
        }
        val where = parts.joinToString(", ")
        return when {
            lm != null && where.isNotEmpty() -> "Near $lm, $where"
            lm != null -> "Near $lm"
            where.isNotEmpty() -> where
            else -> null
        }
    }
}
