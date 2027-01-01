package org.orbitmaps.app.nav

/**
 * The elevation along a computed route, for the small elevation-vs-distance
 * chart in the route preview (ui/ElevationChart): the climb and the drop over
 * the whole route, its lowest and highest points, and a handful of evenly
 * spaced samples for the chart. Plain data with no Android or Compose, so the
 * climb/drop and the sampling are unit-tested ([ElevationProfileTest]).
 *
 * The elevation comes from on-device data only (no network): Valhalla's
 * `trace_attributes` answer over the pack's tiles carries an `elevation` array
 * when the region's routing tiles were built with elevation
 * ([org.orbitmaps.app.lanes.RouteExtras.parseElevation]). Today the packs
 * carry no elevation, so the router returns none and the chart is not shown;
 * [TODO_DEM_SOURCE] says what has to be wired for it to light up.
 *
 * @property samples `(distance m, elevation m)` along the route, first at 0,
 *   last at the route's length, strictly increasing in distance, at most
 *   [MAX_SAMPLES] (plus the lowest and highest points, so the chart keeps its
 *   extremes).
 * @property ascentM total climb (m), the sum of the rises that clear [NOISE_M]
 *   so sensor and DEM jitter do not inflate it.
 * @property descentM total drop (m), the same for the falls.
 * @property minM lowest elevation on the route (m).
 * @property maxM highest elevation on the route (m).
 */
data class ElevationProfile(
    val samples: List<Sample>,
    val ascentM: Double,
    val descentM: Double,
    val minM: Double,
    val maxM: Double,
) {
    data class Sample(val distanceM: Double, val elevationM: Double)

    /** The route's length in the profile's own metres (the last sample's distance). */
    val totalM: Double get() = samples.lastOrNull()?.distanceM ?: 0.0

    /** Highest minus lowest (m): the chart's vertical span. */
    val reliefM: Double get() = maxM - minM

    companion object {
        /**
         * A rise or fall smaller than this (m) is treated as noise and left out
         * of [ascentM] / [descentM]: a deadband around the last counted height,
         * so small oscillations in the DEM do not add up to a phantom climb.
         */
        const val NOISE_M = 3.0

        /** The chart draws at most this many points (plus the lowest and highest). */
        const val MAX_SAMPLES = 80

        /**
         * Below this relief (m) the route is as good as flat and no chart is
         * worth drawing: [of] returns null so the preview shows nothing rather
         * than a flat line.
         */
        const val MIN_RELIEF_M = 8.0

        /**
         * TODO(elevation data source): the packs carry no elevation yet, so the
         * router returns none and this profile is never built on a phone. To
         * light it up, the region's Valhalla routing tiles have to be built with
         * Copernicus DEM GLO-30 elevation (docs/data-sources.md), the
         * `elevation` key re-enabled in
         * [org.orbitmaps.app.routing.ValhallaConfigWriter] (it is stripped today
         * because packs have no elevation tiles), and — for a profile on bike
         * and foot routes, where it matters most — the on-device
         * `trace_attributes` call made for those modes too (it runs only for
         * motorised modes today, see OfflineRouteProvider). No UI or maths
         * depends on this being done: the chart simply appears once a pack
         * carries elevation.
         */
        const val TODO_DEM_SOURCE = "Copernicus DEM GLO-30 in the routing tiles; re-enable Valhalla elevation"

        /**
         * A profile from parallel [dist] (cumulative metres along the route,
         * non-decreasing) and [elevation] (metres) arrays, or null when the
         * input cannot make a chart: fewer than two points, mismatched lengths,
         * a non-finite value, or a relief below [MIN_RELIEF_M] (as good as flat).
         */
        fun of(dist: DoubleArray, elevation: DoubleArray): ElevationProfile? {
            if (dist.size != elevation.size || dist.size < 2) return null
            if (dist.any { !it.isFinite() } || elevation.any { !it.isFinite() }) return null
            if (dist.first() > dist.last()) return null
            val min = elevation.min()
            val max = elevation.max()
            if (max - min < MIN_RELIEF_M) return null
            val (ascent, descent) = climbAndDrop(elevation)
            return ElevationProfile(sample(dist, elevation), ascent, descent, min, max)
        }

        /**
         * A profile from elevations sampled every [intervalM] metres along the
         * route (Valhalla's `elevation` with an `elevation_interval`): the first
         * at 0, the next at [intervalM], and so on. Null for the same reasons as
         * [of].
         */
        fun fromInterval(intervalM: Double, elevation: List<Double>): ElevationProfile? {
            if (intervalM <= 0 || elevation.size < 2) return null
            val ele = elevation.toDoubleArray()
            val dist = DoubleArray(ele.size) { it * intervalM }
            return of(dist, ele)
        }

        /** The climb and the drop (m), each the sum of the moves that clear [NOISE_M] from the last counted height. */
        internal fun climbAndDrop(ele: DoubleArray): Pair<Double, Double> {
            var ref = ele[0]
            var ascent = 0.0
            var descent = 0.0
            for (i in 1 until ele.size) {
                val d = ele[i] - ref
                when {
                    d >= NOISE_M -> { ascent += d; ref = ele[i] }
                    d <= -NOISE_M -> { descent += -d; ref = ele[i] }
                    // within the deadband: keep the reference and wait for a real move
                }
            }
            return ascent to descent
        }

        /**
         * At most [MAX_SAMPLES] points, picked evenly by index so the first and
         * the last are always kept, with the lowest and highest points added so
         * the chart keeps its extremes; the points stay in order and strictly
         * increasing in distance (points that share a distance are merged).
         */
        internal fun sample(dist: DoubleArray, ele: DoubleArray): List<Sample> {
            val n = dist.size
            val indices = sortedSetOf(0, n - 1)
            if (n <= MAX_SAMPLES) {
                for (i in 0 until n) indices.add(i)
            } else {
                for (k in 0 until MAX_SAMPLES) indices.add(Math.round(k * (n - 1).toDouble() / (MAX_SAMPLES - 1)).toInt())
                var lo = 0
                var hi = 0
                for (i in 0 until n) {
                    if (ele[i] < ele[lo]) lo = i
                    if (ele[i] > ele[hi]) hi = i
                }
                indices.add(lo)
                indices.add(hi)
            }
            val out = ArrayList<Sample>(indices.size)
            for (i in indices) {
                // Keep distance strictly increasing: drop a point that repeats the previous distance.
                if (out.isEmpty() || dist[i] > out.last().distanceM) out.add(Sample(dist[i], ele[i]))
            }
            return out
        }
    }
}
