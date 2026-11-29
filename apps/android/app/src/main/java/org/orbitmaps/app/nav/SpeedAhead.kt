package org.orbitmaps.app.nav

import org.json.JSONObject
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.guidance.SegmentAnnotation

/** A stretch of route with one posted limit ([limit] null: none posted), in the route line's metres. */
data class LimitPiece(val start: Double, val end: Double, val limit: SpeedLimit?)

/** A posted limit that starts [distanceM] ahead of the car. */
data class LimitAhead(val limit: SpeedLimit, val distanceM: Double)

/**
 * The posted limits along a route (OSM `maxspeed` in Valhalla's per-segment
 * annotations), built once per route: where the limit ahead changes, for the
 * HUD's "80 | 885 m" callout. Estimated limits are not in here: they are
 * worked out for the segment being driven only.
 */
class LimitProfile(val pieces: List<LimitPiece>) {

    /** The posted limit at [travelled], or null where none is posted. */
    fun at(travelled: Double): SpeedLimit? = pieces.firstOrNull { travelled >= it.start && travelled < it.end }?.limit

    /**
     * The first posted limit ahead within [range] m that differs from
     * [current] (the limit the sign shows now, posted or estimated; null when
     * it shows none). Stretches with nothing posted are skipped: "not tagged"
     * is not a change.
     */
    fun nextChange(travelled: Double, current: SpeedLimit?, range: Double): LimitAhead? {
        for (p in pieces) {
            if (p.end <= travelled) continue
            if (p.start - travelled > range) break
            val l = p.limit ?: continue
            if (p.start <= travelled) continue // the stretch the car is on
            if (current == null || !same(l, current)) return LimitAhead(l, p.start - travelled)
        }
        return null
    }

    companion object {
        val EMPTY = LimitProfile(emptyList())

        /** Two limits read the same on a sign (compared in km/h, a unit apart at most from rounding). */
        fun same(a: SpeedLimit, b: SpeedLimit): Boolean = kotlin.math.abs(kmh(a) - kmh(b)) < 1.5

        fun kmh(l: SpeedLimit): Double = if (l.unit == "mph") l.value * 1.609344 else l.value.toDouble()

        /**
         * From the route's segments in order: (length in the route's metres, posted limit).
         * The annotation lengths are rounded, so they are stretched onto [length]
         * and converted with [toLine] into the line's metres. Neighbours with the same
         * limit become one piece.
         */
        fun fromSegments(segments: List<Pair<Double, SpeedLimit?>>, length: Double, toLine: (Double) -> Double = { it }): LimitProfile {
            val total = segments.sumOf { it.first.coerceAtLeast(0.0) }
            if (total <= 0) return EMPTY
            val k = if (length > 0) length / total else 1.0
            val out = ArrayList<LimitPiece>()
            var at = 0.0
            for ((d, limit) in segments) {
                if (d <= 0) continue
                val start = toLine(at * k)
                val end = toLine((at + d) * k)
                at += d
                val last = out.lastOrNull()
                if (last != null && sameOrNone(last.limit, limit)) out[out.size - 1] = last.copy(end = end) else out += LimitPiece(start, end, limit)
            }
            return LimitProfile(out)
        }

        private fun sameOrNone(a: SpeedLimit?, b: SpeedLimit?): Boolean = if (a == null || b == null) a == b else a.value == b.value && a.unit == b.unit

        /** From a Ferrostar route's annotations (one JSON object per geometry segment, with its "distance"). */
        fun of(info: RouteInfo): LimitProfile {
            val segs = ArrayList<Pair<Double, SpeedLimit?>>()
            for (step in info.route.steps) {
                val ann = step.annotations
                if (ann.isNullOrEmpty()) {
                    segs += step.distance to null
                    continue
                }
                for (a in ann) {
                    val d = runCatching { JSONObject(a).optDouble("distance", 0.0) }.getOrDefault(0.0).takeIf { it.isFinite() } ?: 0.0
                    val s = SegmentAnnotation.parse(a)
                    segs += d to s.maxspeed?.let { SpeedLimit(it, s.maxspeedUnit ?: "km/h") }
                }
            }
            return fromSegments(segs, info.length, info::toLineMetres)
        }
    }
}

/**
 * Notices when the limit the sign shows changes (posted or estimated), so the
 * sign can show the new limit large for a few seconds. The first limit of a
 * trip is not a change; a stretch without any limit in between is skipped
 * (50, none, 50 is no change); a new value counts once it has been seen on
 * [STABLE_FIXES] fixes in a row, so an estimate wobbling for one fix does not
 * set it off.
 */
class LimitChangeDetector {
    private var last: SpeedLimit? = null
    private var candidate: SpeedLimit? = null
    private var seen = 0

    /** Confirmed changes this trip. */
    var changes: Int = 0
        private set

    fun reset() {
        last = null
        candidate = null
        seen = 0
        changes = 0
    }

    /** True on the fix a change is confirmed. */
    fun update(limit: SpeedLimit?): Boolean {
        if (limit == null) return false
        val prev = last
        if (prev == null) {
            last = limit
            return false
        }
        if (LimitProfile.same(prev, limit)) {
            candidate = null
            seen = 0
            return false
        }
        if (candidate != null && LimitProfile.same(candidate!!, limit)) seen++ else {
            candidate = limit
            seen = 1
        }
        if (seen < STABLE_FIXES) return false
        last = limit
        candidate = null
        seen = 0
        changes++
        return true
    }

    companion object {
        const val STABLE_FIXES = 2

        /** How long the sign shows a new limit large. */
        const val CUE_MS = 4_000L
    }
}

/** The small pill by the speed bubble: the next speed camera or limit change, its limit and distance ("80 | 885 m"). */
data class Callout(val kind: Kind, val limit: SpeedLimit?, val distanceM: Double) {
    enum class Kind { CAMERA, LIMIT }
}

object AheadCallout {
    /** Cameras and limit changes this close are called out. */
    const val RANGE_M = 1_500.0

    /**
     * The nearest of: the next speed camera within [RANGE_M] that the camera
     * chip does not show yet (it takes over within [cameraChipM], with its
     * countdown and edge pulse, so the two never show the same camera), and
     * the next posted limit within [RANGE_M] that differs from [current].
     */
    fun pick(
        features: List<RouteFeature>,
        profile: LimitProfile,
        travelled: Double,
        current: SpeedLimit?,
        warnsCameras: Boolean,
        cameraChipM: Double = CAMERA_CHIP_M,
    ): Callout? {
        val cam = if (warnsCameras) {
            features.firstOrNull { it.feature.kind == "camera" && it.at - travelled > cameraChipM && it.at - travelled <= RANGE_M }
        } else {
            null
        }
        val camera = cam?.let { Callout(Callout.Kind.CAMERA, it.feature.cameraLimit?.let { v -> SpeedLimit(v, "km/h") }, it.at - travelled) }
        val change = profile.nextChange(travelled, current, RANGE_M)?.let { Callout(Callout.Kind.LIMIT, it.limit, it.distanceM) }
        return listOfNotNull(camera, change).minByOrNull { it.distanceM }
    }

    /** The camera chip's range (ui/RoadAhead.CAMERA_RANGE_M). */
    const val CAMERA_CHIP_M = 800.0
}
