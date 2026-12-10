package org.orbitmaps.app.search.categories

import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.search.PlaceExtra
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One place a category search can return. [name] is never blank (an unnamed place gets its category's word). */
data class CategoryPlace(
    val name: String,
    /** The search-index kind ("food", "amenity"…), null for a place only the road-features index knows. */
    val kind: String?,
    val position: LngLat,
    /** Short facts from the pack: "Paid · Underground", a fuel brand, a charger count. */
    val detail: String?,
    val category: SearchCategory,
    /** Phone, opening hours, website… from the pack's index (v3), when it has them. */
    val extra: PlaceExtra? = null,
) {
    /** The OSM `opening_hours` text, for the "Open now" filter and the card. */
    val hours: String? get() = extra?.hours
}

/** A place near the user: straight-line [distanceM] and the compass [bearingDeg] to it from where the search was made. */
data class NearbyPlace(val place: CategoryPlace, val distanceM: Double, val bearingDeg: Double)

/** The places of a category in the map's view: up to the cap, nearest to the centre first, and how many the view holds in all. */
data class InView(val places: List<CategoryPlace>, val total: Int)

/**
 * A place along the route ahead: [aheadM] along the route from the car to the
 * point nearest the place, [offRouteM] straight-line from that point to it.
 * [detourM] is the extra distance to leave the route and come back
 * (twice [offRouteM]): an estimate, roads are not straight lines.
 */
data class AlongRoutePlace(val place: CategoryPlace, val aheadM: Double, val offRouteM: Double) {
    val detourM: Double get() = 2 * offRouteM
}

/**
 * The places of every category in one region: the search index's category
 * entries ([CategoryCandidates]) merged with the road-features index (fuel,
 * charging, car parks, also unnamed ones), in flat arrays with a coarse grid
 * (cells of about 1 km). Built once per region, the first time the user opens
 * a category; immutable afterwards, so queries can run on any thread.
 *
 * - [nearest]: the closest places of a category, by straight-line distance.
 * - [alongRoute]: places of a category within a corridor around the route
 *   ahead, ranked by detour (see [AlongRoutePlace]); only grid cells the route
 *   passes near are visited.
 * - [inView]: places of a category in the map's view (the category pins),
 *   capped, nearest to the view's centre first; only the cells under the view
 *   are visited.
 */
class CategoryPlaces private constructor(
    private val names: Array<String>,
    private val kinds: Array<String?>,
    private val details: Array<String?>,
    private val extras: Array<PlaceExtra?>,
    private val lons: DoubleArray,
    private val lats: DoubleArray,
    private val masks: IntArray,
    /** Per category: its places, in index order. */
    private val byCategory: Array<IntArray>,
    /** Grid: sorted cell keys, start of each cell in [cellEntries] (one more than keys). */
    private val cellKeys: LongArray,
    private val cellStart: IntArray,
    private val cellEntries: IntArray,
    private val availableMask: Int,
) {
    /** Number of places (a place in two categories counts once). */
    val size: Int get() = names.size

    /** Number of places in [category]. */
    fun count(category: SearchCategory): Int = byCategory[category.ordinal].size

    /** Whether this region's data can answer [category] at all (older packs lack some, see [SearchCategory]). */
    fun available(category: SearchCategory): Boolean = availableMask and category.bit != 0

    /**
     * Up to [limit] places of [category] closest to [from], within [maxM]
     * metres, nearest first. A linear pass over the category's places with a
     * flat-earth distance, then exact distances for the few kept.
     */
    fun nearest(category: SearchCategory, from: LngLat, limit: Int = 30, maxM: Double = 50_000.0): List<NearbyPlace> {
        val list = byCategory[category.ordinal]
        if (list.isEmpty() || limit <= 0) return emptyList()
        val kx = M_PER_DEG_LON * cos(Math.toRadians(from.lat))
        val maxSq = maxM * maxM
        // Bounded max-heap of the best [limit] by squared distance.
        val heapIdx = IntArray(limit)
        val heapD = DoubleArray(limit)
        var n = 0
        for (e in list) {
            val dx = (lons[e] - from.lon) * kx
            val dy = (lats[e] - from.lat) * M_PER_DEG_LAT
            val d = dx * dx + dy * dy
            if (d > maxSq) continue
            if (n < limit) {
                heapIdx[n] = e
                heapD[n] = d
                siftUp(heapIdx, heapD, n)
                n++
            } else if (d < heapD[0]) {
                heapIdx[0] = e
                heapD[0] = d
                siftDown(heapIdx, heapD, n)
            }
        }
        val out = ArrayList<NearbyPlace>(n)
        for (i in 0 until n) {
            val e = heapIdx[i]
            val p = LngLat(lons[e], lats[e])
            out.add(NearbyPlace(place(e, category), haversine(from, p), bearing(from, p)))
        }
        out.sortWith(compareBy({ it.distanceM }, { it.place.name }))
        return out
    }

    /**
     * Places of [category] within [corridorM] of the route [line] ahead of
     * [travelled] metres (along [line], with cumulative distances [cum]), at
     * least [minAheadM] ahead, best first by `detour + AHEAD_WEIGHT × ahead`:
     * mostly the smallest detour, with a place much further down the road
     * ranked after a close one that costs a little more.
     */
    fun alongRoute(
        category: SearchCategory,
        line: List<LngLat>,
        cum: DoubleArray,
        travelled: Double,
        corridorM: Double = DEFAULT_CORRIDOR_M,
        limit: Int = 30,
        minAheadM: Double = 0.0,
    ): List<AlongRoutePlace> {
        if (line.size < 2 || cum.size != line.size || byCategory[category.ordinal].isEmpty() || cellKeys.isEmpty()) return emptyList()
        val bit = category.bit
        val total = cum.last()
        val from = travelled.coerceIn(0.0, total)
        // First segment that ends ahead of the car.
        var s0 = 0
        while (s0 < line.size - 2 && cum[s0 + 1] <= from) s0++
        val startT = if (cum[s0 + 1] > cum[s0]) ((from - cum[s0]) / (cum[s0 + 1] - cum[s0])).coerceIn(0.0, 1.0) else 0.0

        // 1. The grid cells within the corridor of each segment ahead, and which segments reach each cell.
        val cellSegs = HashMap<Long, LongArray>()
        val dLat = corridorM / M_PER_DEG_LAT
        for (i in s0 until line.size - 1) {
            val a = if (i == s0) lerp(line[i], line[i + 1], startT) else line[i]
            val b = line[i + 1]
            val south = min(a.lat, b.lat) - dLat
            val north = max(a.lat, b.lat) + dLat
            val dLon = corridorM / (M_PER_DEG_LON * cos(Math.toRadians(max(abs(south), abs(north)).coerceAtMost(85.0))))
            val west = min(a.lon, b.lon) - dLon
            val east = max(a.lon, b.lon) + dLon
            for (r in row(south)..row(north)) {
                for (c in col(west, r)..col(east, r)) {
                    val k = key(r, c)
                    val segs = cellSegs[k]
                    if (segs == null) cellSegs[k] = longArrayOf(i.toLong(), i.toLong()) else segs[1] = i.toLong()
                }
            }
        }

        // 2. Each place in those cells, projected onto the segments that reach its cell.
        val out = ArrayList<AlongRoutePlace>()
        for ((k, segs) in cellSegs) {
            val ci = cellKeys.binarySearch(k)
            if (ci < 0) continue
            for (j in cellStart[ci] until cellStart[ci + 1]) {
                val e = cellEntries[j]
                if (masks[e] and bit == 0) continue
                val px = lons[e]
                val py = lats[e]
                val kx = M_PER_DEG_LON * cos(Math.toRadians(py))
                var bestOff = Double.POSITIVE_INFINITY
                var bestAt = 0.0
                for (i in segs[0].toInt()..segs[1].toInt()) {
                    val a = if (i == s0) lerp(line[i], line[i + 1], startT) else line[i]
                    val b = line[i + 1]
                    val ax = (a.lon - px) * kx
                    val ay = (a.lat - py) * M_PER_DEG_LAT
                    val dx = (b.lon - px) * kx - ax
                    val dy = (b.lat - py) * M_PER_DEG_LAT - ay
                    val len2 = dx * dx + dy * dy
                    val t = if (len2 > 0) (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0) else 0.0
                    val ox = ax + t * dx
                    val oy = ay + t * dy
                    val off = sqrt(ox * ox + oy * oy)
                    if (off < bestOff) {
                        bestOff = off
                        val segStart = if (i == s0) from else cum[i]
                        bestAt = segStart + t * (cum[i + 1] - segStart)
                    }
                }
                val ahead = bestAt - from
                // ahead == 0: nearest to the car's own position, i.e. behind it.
                if (bestOff <= corridorM && ahead > BEHIND_M && ahead >= minAheadM) out.add(AlongRoutePlace(place(e, category), ahead, bestOff))
            }
        }
        out.sortWith(compareBy({ score(it) }, { it.aheadM }))
        return if (out.size > limit) out.subList(0, limit).toList() else out
    }

    /**
     * The places of [category] inside the box [west], [south], [east], [north]
     * (the map's view), at most [limit] of them, nearest to [center] first,
     * with [InView.total] the count in the box before the cap. Only the grid
     * cells under the box are visited; a box with more cells than the category
     * has places (zoomed far out) is one linear pass over the category instead.
     * A box with west > east (across the antimeridian) is read as the two
     * sides; a box with a bound that is not a number finds nothing.
     */
    fun inView(
        category: SearchCategory,
        west: Double,
        south: Double,
        east: Double,
        north: Double,
        center: LngLat,
        limit: Int = VIEW_LIMIT,
    ): InView {
        val list = byCategory[category.ordinal]
        if (list.isEmpty() || limit <= 0 || cellKeys.isEmpty()) return InView(emptyList(), 0)
        if (!west.isFinite() || !south.isFinite() || !east.isFinite() || !north.isFinite() || south > north) return InView(emptyList(), 0)
        if (!center.lon.isFinite() || !center.lat.isFinite()) return InView(emptyList(), 0)
        val across = west > east
        val bit = category.bit
        val kx = M_PER_DEG_LON * cos(Math.toRadians(center.lat.coerceIn(-85.0, 85.0)))
        val heapIdx = IntArray(limit)
        val heapD = DoubleArray(limit)
        var n = 0
        var total = 0

        fun consider(e: Int) {
            val lon = lons[e]
            val lat = lats[e]
            if (lat < south || lat > north) return
            if (if (across) lon < west && lon > east else lon < west || lon > east) return
            total++
            val dx = (lon - center.lon) * kx
            val dy = (lat - center.lat) * M_PER_DEG_LAT
            val d = dx * dx + dy * dy
            if (n < limit) {
                heapIdx[n] = e
                heapD[n] = d
                siftUp(heapIdx, heapD, n)
                n++
            } else if (d < heapD[0]) {
                heapIdx[0] = e
                heapD[0] = d
                siftDown(heapIdx, heapD, n)
            }
        }

        val r0 = row(south.coerceAtLeast(-90.0))
        val r1 = row(north.coerceAtMost(90.0))
        val widthDeg = if (across) 360.0 - (west - east) else east - west
        // At most this many cells (a cell is never narrower than CELL_DEG): enough to choose the pass.
        val cells = (r1 - r0 + 1).toDouble() * (widthDeg / CELL_DEG + 2)
        if (across || cells > list.size) {
            for (e in list) consider(e)
        } else {
            for (r in r0..r1) {
                for (c in col(west, r)..col(east, r)) {
                    val ci = cellKeys.binarySearch(key(r, c))
                    if (ci < 0) continue
                    for (j in cellStart[ci] until cellStart[ci + 1]) {
                        val e = cellEntries[j]
                        if (masks[e] and bit != 0) consider(e)
                    }
                }
            }
        }
        // Nearest first; ties by name so the order (and the drawn pins) are stable.
        val order = (0 until n).sortedWith(compareBy({ heapD[it] }, { names[heapIdx[it]] }))
        return InView(order.map { place(heapIdx[it], category) }, total)
    }

    private fun place(e: Int, category: SearchCategory): CategoryPlace =
        CategoryPlace(names[e].ifBlank { category.placeLabel }, kinds[e], LngLat(lons[e], lats[e]), details[e], category, extras[e])

    /**
     * Builds the store: search-index candidates first, then each road feature
     * that is not the same place as one already added (see [sameAs]): a named
     * fuel station in both indexes is listed once, with the features index's
     * facts added.
     */
    class Builder {
        private val names = ArrayList<String>()
        private val kinds = ArrayList<String?>()
        private val details = ArrayList<String?>()
        private val extras = ArrayList<PlaceExtra?>()
        private val lons = ArrayList<Double>()
        private val lats = ArrayList<Double>()
        private val masks = ArrayList<Int>()
        private var available = 0
        /** ~100 m cells of places that a road feature could duplicate. */
        private val near = HashMap<Long, MutableList<Int>>()
        /** Places that came from the road-features index. */
        private val fromFeatures = HashSet<Int>()

        fun addCandidates(c: CategoryCandidates): Builder {
            available = available or c.answers
            for (i in 0 until c.size) {
                val e = add(c.names[i], c.kinds[i], null, c.lons[i], c.lats[i], c.masks[i], c.extras.getOrNull(i))
                if (c.masks[i] and SearchCategory.FEATURE_MASK != 0) near.getOrPut(nearKey(c.lons[i], c.lats[i])) { ArrayList(2) }.add(e)
            }
            return this
        }

        fun addFeatures(features: List<RoadFeature>): Builder {
            for (f in features) {
                val mask = SearchCategory.maskOfFeature(f.kind)
                if (mask == 0) continue
                available = available or mask
                val lon = f.position.lon
                val lat = f.position.lat
                if (!lon.isFinite() || !lat.isFinite()) continue
                val detail = featureDetail(f)
                // An unnamed fuel station goes by its brand ("Indian Oil"); the brand is then not repeated as a detail.
                val brand = if (f.kind == "fuel") f.extra.trim().take(40) else ""
                val name = f.label.trim().ifEmpty { brand }
                val same = sameAs(lon, lat, mask, name)
                if (same >= 0) {
                    if (details[same] == null && detail != null) details[same] = detail
                    continue
                }
                val e = add(name, null, detail?.takeIf { it != name }, lon, lat, mask)
                fromFeatures.add(e)
                near.getOrPut(nearKey(lon, lat)) { ArrayList(2) }.add(e)
            }
            return this
        }

        private fun add(name: String, kind: String?, detail: String?, lon: Double, lat: Double, mask: Int, extra: PlaceExtra? = null): Int {
            names.add(name)
            kinds.add(kind)
            details.add(detail)
            extras.add(extra)
            lons.add(lon)
            lats.add(lat)
            masks.add(mask)
            return names.size - 1
        }

        /**
         * The place a road feature duplicates: a search-index place of its category within
         * [SAME_PLACE_M] (both indexes come from the same OSM objects), or an earlier road
         * feature there with the same label (one car park mapped as two nodes), else -1.
         */
        private fun sameAs(lon: Double, lat: Double, mask: Int, label: String): Int {
            val r = floor(lat / NEAR_DEG).toLong()
            val c = floor(lon / NEAR_DEG).toLong()
            val kx = M_PER_DEG_LON * cos(Math.toRadians(lat))
            for (dr in -1L..1L) for (dc in -1L..1L) {
                val list = near[((r + dr) shl 32) or ((c + dc) and 0xFFFFFFFFL)] ?: continue
                for (e in list) {
                    if (masks[e] and mask == 0) continue
                    if (e in fromFeatures && !names[e].equals(label, ignoreCase = true)) continue
                    val dx = (lons[e] - lon) * kx
                    val dy = (lats[e] - lat) * M_PER_DEG_LAT
                    if (dx * dx + dy * dy <= SAME_PLACE_M * SAME_PLACE_M) return e
                }
            }
            return -1
        }

        fun build(): CategoryPlaces {
            val n = names.size
            val lonArr = DoubleArray(n) { lons[it] }
            val latArr = DoubleArray(n) { lats[it] }
            val maskArr = IntArray(n) { masks[it] }
            val byCategory = Array(SearchCategory.entries.size) { ci ->
                val bit = 1 shl ci
                var count = 0
                for (m in maskArr) if (m and bit != 0) count++
                val ids = IntArray(count)
                var j = 0
                for (e in 0 until n) if (maskArr[e] and bit != 0) ids[j++] = e
                ids
            }
            // Grid in compressed rows: entries sorted by cell key.
            val keyOf = LongArray(n) { val r = row(latArr[it]); key(r, col(lonArr[it], r)) }
            val order = (0 until n).sortedBy { keyOf[it] }.toIntArray()
            val distinct = ArrayList<Long>()
            val starts = ArrayList<Int>()
            for ((pos, e) in order.withIndex()) {
                if (distinct.isEmpty() || distinct.last() != keyOf[e]) {
                    distinct.add(keyOf[e])
                    starts.add(pos)
                }
            }
            starts.add(n)
            return CategoryPlaces(
                names = names.toTypedArray(),
                kinds = kinds.toTypedArray(),
                details = details.toTypedArray(),
                extras = extras.toTypedArray(),
                lons = lonArr,
                lats = latArr,
                masks = maskArr,
                byCategory = byCategory,
                cellKeys = distinct.toLongArray(),
                cellStart = starts.toIntArray(),
                cellEntries = order,
                availableMask = available,
            )
        }

        private fun nearKey(lon: Double, lat: Double): Long =
            (floor(lat / NEAR_DEG).toLong() shl 32) or (floor(lon / NEAR_DEG).toLong() and 0xFFFFFFFFL)
    }

    companion object {
        /** How far from the route line a place may be in the along-route search (m). */
        const val DEFAULT_CORRIDOR_M = 1_000.0

        /** Metres of detour that one metre further ahead is worth in the along-route ranking. */
        const val AHEAD_WEIGHT = 0.02

        /** At most this many pins of a category on the map at once ([inView]), the nearest to the centre. */
        const val VIEW_LIMIT = 300

        /** A road feature this close to a search-index place of its category is that place. */
        const val SAME_PLACE_M = 40.0

        /** A place whose nearest route point is the car's own position (or this little ahead of it) is behind. */
        private const val BEHIND_M = 0.5

        private const val M_PER_DEG_LAT = 110_540.0
        private const val M_PER_DEG_LON = 111_320.0

        /** Grid cell height (degrees of latitude, ≈ 1.1 km); the width follows the row's latitude. */
        private const val CELL_DEG = 0.01

        /** Duplicate check cells (≈ 110 m, wider than [SAME_PLACE_M]). */
        private const val NEAR_DEG = 0.001

        val EMPTY: CategoryPlaces = Builder().build()

        fun build(candidates: CategoryCandidates, features: List<RoadFeature>): CategoryPlaces =
            Builder().addCandidates(candidates).addFeatures(features).build()

        fun score(p: AlongRoutePlace): Double = p.detourM + AHEAD_WEIGHT * p.aheadM

        private fun row(lat: Double): Int = floor(lat / CELL_DEG).toInt()

        private fun col(lon: Double, row: Int): Int {
            val lat = (row + 0.5) * CELL_DEG
            val w = CELL_DEG / cos(Math.toRadians(lat.coerceIn(-85.0, 85.0)))
            return floor(lon / w).toInt()
        }

        private fun key(row: Int, col: Int): Long = (row.toLong() shl 32) or (col.toLong() and 0xFFFFFFFFL)

        private fun lerp(a: LngLat, b: LngLat, t: Double): LngLat =
            if (t <= 0.0) a else LngLat(a.lon + (b.lon - a.lon) * t, a.lat + (b.lat - a.lat) * t)

        /** "Paid · Underground · 200 spaces" for car parks, the brand for fuel, the operator, sockets and charger count for charging. */
        fun featureDetail(f: RoadFeature): String? {
            val extra = f.extra.trim()
            if (extra.isEmpty()) return null
            return when (f.kind) {
                "parking" -> extra.split(',').mapNotNull { bit ->
                    when {
                        bit == "fee" -> "Paid"
                        bit == "free" -> "Free"
                        bit == "underground" -> "Underground"
                        bit == "multi-storey" -> "Multi-storey"
                        bit.startsWith("capacity=") -> bit.removePrefix("capacity=").toIntOrNull()?.takeIf { it > 0 }?.let { "$it spaces" }
                        else -> null
                    }
                }.joinToString(" · ").ifEmpty { null }
                // Operator, sockets and points as OSM tags them (ev/ChargerInfo; older packs: the points only).
                "charging" -> org.orbitmaps.app.ev.ChargerInfo.parse(f.label, extra).detail()
                "fuel" -> extra.takeIf { it != f.label.trim() }?.take(40)
                else -> null
            }
        }

        private fun siftUp(idx: IntArray, d: DoubleArray, i0: Int) {
            var i = i0
            while (i > 0) {
                val p = (i - 1) / 2
                if (d[p] >= d[i]) return
                swap(idx, d, p, i)
                i = p
            }
        }

        private fun siftDown(idx: IntArray, d: DoubleArray, n: Int) {
            var i = 0
            while (true) {
                val l = 2 * i + 1
                if (l >= n) return
                val r = l + 1
                val c = if (r < n && d[r] > d[l]) r else l
                if (d[i] >= d[c]) return
                swap(idx, d, i, c)
                i = c
            }
        }

        private fun swap(idx: IntArray, d: DoubleArray, a: Int, b: Int) {
            val ti = idx[a]; idx[a] = idx[b]; idx[b] = ti
            val td = d[a]; d[a] = d[b]; d[b] = td
        }
    }
}
