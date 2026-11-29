package org.orbitmaps.app.guidance

import org.json.JSONObject
import org.orbitmaps.guidance.speed.RoadClass

/**
 * What one route segment's annotation says (Valhalla's OSRM-format
 * annotations, as Ferrostar passes them per geometry segment):
 * `{"maxspeed":{"speed":50,"unit":"km/h"}|{"none":true}|{"unknown":true},"speed":13.9,…}`.
 */
data class SegmentAnnotation(
    /** Posted limit value and unit when tagged in OSM. */
    val maxspeed: Int?,
    val maxspeedUnit: String?,
    /** `maxspeed=none` (no general limit, e.g. parts of the German Autobahn). */
    val unlimited: Boolean,
    /** Valhalla's expected speed on the segment, km/h (its typical speed for the road class and area). */
    val expectedKmh: Double?,
) {
    /** A limit has to be inferred: nothing tagged and not explicitly unlimited. */
    val needsInference: Boolean get() = maxspeed == null && !unlimited

    companion object {
        val NONE = SegmentAnnotation(null, null, false, null)

        fun parse(json: String?): SegmentAnnotation {
            if (json.isNullOrBlank()) return NONE
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return NONE
            val max = o.optJSONObject("maxspeed")
            val v = max?.takeIf { it.has("speed") }?.optDouble("speed")?.takeIf { it.isFinite() && it > 0 }
            val mps = o.optDouble("speed", Double.NaN)
            return SegmentAnnotation(
                maxspeed = v?.toInt(),
                maxspeedUnit = if (v != null) (if (max.optString("unit") == "mph") "mph" else "km/h") else null,
                unlimited = max?.optBoolean("none", false) == true,
                expectedKmh = if (mps.isFinite() && mps > 0) mps * 3.6 else null,
            )
        }
    }
}

/** The road class guessed for a segment, and how much the guess is worth. */
data class RoadGuess(val roadClass: RoadClass, val isLink: Boolean, val confidence: Double) {
    /** OSM-style tags for guidance-core (`highway=*`, `_link` for ramps). */
    val tags: Map<String, String>
        get() = mapOf("highway" to roadClass.name.lowercase() + if (isLink) "_link" else "")
}

/**
 * Road class and built-up context for speed-limit inference when the route
 * only carries Valhalla's expected speeds (Ferrostar's route model has no OSM
 * highway class or lane counts).
 *
 * Valhalla assigns an untagged road its default speed for the road class,
 * lowered in dense areas, so the expected speed maps back to a class
 * reasonably well on fast roads and poorly on slow ones; the confidence
 * factor says so, and the HUD shows the result as an inferred value only.
 */
object RoadContext {
    fun guessRoad(expectedKmh: Double?, onLink: Boolean): RoadGuess? {
        val kmh = expectedKmh ?: return null
        val (cls, conf) = when {
            kmh >= 90 -> RoadClass.MOTORWAY to 0.8
            kmh >= 70 -> RoadClass.TRUNK to 0.6
            kmh >= 55 -> RoadClass.PRIMARY to 0.6
            kmh >= 45 -> RoadClass.SECONDARY to 0.55
            kmh >= 35 -> RoadClass.TERTIARY to 0.5
            else -> RoadClass.RESIDENTIAL to 0.5
        }
        // Ramps are driven slower than their parent road: a link at 40 km/h
        // belongs to a major road, never to a residential street.
        if (onLink) return RoadGuess(if (cls >= RoadClass.PRIMARY) RoadClass.PRIMARY else cls, true, conf * 0.8)
        return RoadGuess(cls, false, conf)
    }

    /**
     * Built-up area: the pack's place density when the region has a search
     * index; otherwise a slow expected speed on a non-motorway road.
     */
    fun isUrban(densityUrban: Boolean?, expectedKmh: Double?, road: RoadClass): Boolean =
        densityUrban ?: (road != RoadClass.MOTORWAY && (expectedKmh ?: 50.0) < 50.0)
}
