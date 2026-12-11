package org.orbitmaps.app.map

import org.orbitmaps.app.geo.LngLat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * The time badges on the other route options in the route preview: a small
 * "+3 min" on each alternative line, against the selected route, where the
 * alternative runs farthest from it (so the badge is clearly on that line,
 * and a tap on it is a tap on the line: map/RouteLineTap picks it). Worked
 * out once per set of routes (MapController.setRoutes), never per frame;
 * while navigating there is one route and no badge. Pure, unit-tested.
 */
object RouteBadges {
    /** The badges' GeoJSON source and symbol layer (map/RouteExtras). */
    const val SOURCE = "orbit-route-badges"

    /** Feature property: the badge's text. */
    const val TEXT = "t"

    /** No badge where the two routes never part by more than this (metres): it would sit on the selected one. */
    const val MIN_APART_M = 60.0

    /** Points of each line looked at (the rest are skipped evenly): enough to find where two routes part. */
    private const val SAMPLES = 160

    /** "+3 min" slower than the selected route, "−2 min" faster, "Same time" within half a minute; hours past 60 minutes. */
    fun label(deltaSeconds: Double): String {
        val minutes = (abs(deltaSeconds) / 60.0).roundToInt()
        if (minutes == 0) return "Same time"
        val sign = if (deltaSeconds > 0) "+" else "−"
        val text = if (minutes < 60) "$minutes min" else "${minutes / 60} h" + (minutes % 60).let { if (it == 0) "" else " $it min" }
        return sign + text
    }

    /** The point of [alternative] farthest from [selected] (both sampled), or null when they never part by [MIN_APART_M]. */
    fun anchor(alternative: List<LngLat>, selected: List<LngLat>): LngLat? {
        if (alternative.isEmpty() || selected.isEmpty()) return null
        val alt = sample(alternative)
        val sel = sample(selected)
        val k = cos(Math.toRadians(alternative[alternative.size / 2].lat))
        var best: LngLat? = null
        var bestD = -1.0
        for (p in alt) {
            var near = Double.MAX_VALUE
            for (q in sel) {
                val dx = (p.lon - q.lon) * k
                val dy = p.lat - q.lat
                val d = dx * dx + dy * dy
                if (d < near) near = d
            }
            if (near > bestD) {
                bestD = near
                best = p
            }
        }
        val metres = Math.sqrt(bestD) * 111_320.0
        return best.takeIf { metres >= MIN_APART_M }
    }

    private fun sample(line: List<LngLat>): List<LngLat> {
        if (line.size <= SAMPLES) return line
        val step = line.size.toDouble() / SAMPLES
        return List(SAMPLES) { line[(it * step).toInt()] } + line.last()
    }

    /**
     * The badges for [lines] (each route's line) taking [seconds] (each route's time), against
     * route [selected]: one point per other route, with its label ([TEXT]).
     */
    fun geoJson(lines: List<List<LngLat>>, seconds: List<Double>, selected: Int): String {
        val sel = lines.getOrNull(selected) ?: return RouteExtras.EMPTY
        val base = seconds.getOrNull(selected) ?: return RouteExtras.EMPTY
        val features = lines.indices.filter { it != selected }.mapNotNull { i ->
            val at = anchor(lines[i], sel) ?: return@mapNotNull null
            val t = label((seconds.getOrNull(i) ?: return@mapNotNull null) - base)
            String.format(Locale.ROOT, """{"type":"Feature","properties":{"$TEXT":"%s"},"geometry":{"type":"Point","coordinates":[%.6f,%.6f]}}""", t, at.lon, at.lat)
        }
        return """{"type":"FeatureCollection","features":[${features.joinToString(",")}]}"""
    }
}
