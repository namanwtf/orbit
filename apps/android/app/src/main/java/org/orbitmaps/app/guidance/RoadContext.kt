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
 * Valhalla gives an untagged road its default speed for the road class
 * ([RURAL_KMH]), and a lower one where the road network is dense
 * ([URBAN_KMH]), so the expected speed maps back to a class reasonably well on
 * fast roads and poorly on slow ones; the confidence factor says so, and the
 * HUD shows the result as an inferred value only. The two tables overlap (an
 * urban motorway's 89 km/h is a rural trunk road's 90), so the class is read
 * against the table that matches the place: an expressway through a city must
 * not read as a trunk road and get the city-street default.
 */
object RoadContext {
    /**
     * Valhalla's speeds by class when nothing is tagged, km/h: `default_speed`
     * in its graph.lua (infra/valhalla/graph.lua), and `urban_rc_speed`, which
     * its graph enhancer (src/mjolnir/speed_assigner.h) sets on roads where the
     * road density is above `kMaxRuralDensity`. Ramps get their own factors and
     * are not read through these tables.
     */
    private val RURAL_KMH = mapOf(
        RoadClass.MOTORWAY to 105.0, RoadClass.TRUNK to 90.0, RoadClass.PRIMARY to 75.0, RoadClass.SECONDARY to 60.0,
        RoadClass.TERTIARY to 50.0, RoadClass.UNCLASSIFIED to 40.0, RoadClass.RESIDENTIAL to 35.0, RoadClass.SERVICE to 25.0,
    )
    private val URBAN_KMH = mapOf(
        RoadClass.MOTORWAY to 89.0, RoadClass.TRUNK to 73.0, RoadClass.PRIMARY to 57.0, RoadClass.SECONDARY to 49.0,
        RoadClass.TERTIARY to 40.0, RoadClass.UNCLASSIFIED to 35.0, RoadClass.RESIDENTIAL to 30.0, RoadClass.SERVICE to 20.0,
    )

    /**
     * @param densityUrban the pack's place density at the car: true in a town, false
     *   outside, null when the region has no density grid (the old, place-blind bands).
     */
    fun guessRoad(expectedKmh: Double?, onLink: Boolean, densityUrban: Boolean? = null): RoadGuess? {
        val kmh = expectedKmh ?: return null
        val (cls, conf) = when (densityUrban) {
            // Midway between Valhalla's urban speeds: 89 / 73 / 57 / 49 / 40 / 35.
            true -> when {
                kmh >= 81 -> RoadClass.MOTORWAY to 0.75
                kmh >= 65 -> RoadClass.TRUNK to 0.6
                kmh >= 53 -> RoadClass.PRIMARY to 0.6
                kmh >= 45 -> RoadClass.SECONDARY to 0.55
                kmh >= 38 -> RoadClass.TERTIARY to 0.5
                else -> RoadClass.RESIDENTIAL to 0.5
            }
            // Midway between Valhalla's rural speeds: 105 / 90 / 75 / 60 / 50 / 40.
            false -> when {
                kmh >= 98 -> RoadClass.MOTORWAY to 0.8
                kmh >= 83 -> RoadClass.TRUNK to 0.6
                kmh >= 68 -> RoadClass.PRIMARY to 0.6
                kmh >= 55 -> RoadClass.SECONDARY to 0.55
                kmh >= 45 -> RoadClass.TERTIARY to 0.5
                else -> RoadClass.RESIDENTIAL to 0.5
            }
            null -> when {
                kmh >= 90 -> RoadClass.MOTORWAY to 0.8
                kmh >= 70 -> RoadClass.TRUNK to 0.6
                kmh >= 55 -> RoadClass.PRIMARY to 0.6
                kmh >= 45 -> RoadClass.SECONDARY to 0.55
                kmh >= 35 -> RoadClass.TERTIARY to 0.5
                else -> RoadClass.RESIDENTIAL to 0.5
            }
        }
        // Ramps are driven slower than their parent road: a link at 40 km/h
        // belongs to a major road, never to a residential street.
        if (onLink) return RoadGuess(if (cls >= RoadClass.PRIMARY) RoadClass.PRIMARY else cls, true, conf * 0.8)
        return RoadGuess(cls, false, conf)
    }

    /**
     * The road class Valhalla reports for a matched edge (`trace_attributes`
     * `edge.road_class`, `edge.use`): the class of the road actually under the
     * car, so nothing has to be guessed from its speed. Null for values it does
     * not name.
     */
    fun fromValhalla(roadClass: String?, use: String? = null): RoadClass? {
        if (use == "living_street") return RoadClass.LIVING_STREET
        return when (roadClass) {
            "motorway" -> RoadClass.MOTORWAY
            "trunk" -> RoadClass.TRUNK
            "primary" -> RoadClass.PRIMARY
            "secondary" -> RoadClass.SECONDARY
            "tertiary" -> RoadClass.TERTIARY
            "unclassified" -> RoadClass.UNCLASSIFIED
            "residential" -> RoadClass.RESIDENTIAL
            "service_other", "service" -> RoadClass.SERVICE
            else -> null
        }
    }

    /**
     * Built-up area from a known class and Valhalla's expected speed on it: the
     * speed is the class's urban default (or nearer to it than to the rural
     * one) only where Valhalla found the road network dense. Null without a speed.
     */
    fun urbanBySpeed(roadClass: RoadClass, expectedKmh: Double?): Boolean? {
        val kmh = expectedKmh ?: return null
        val rural = RURAL_KMH[roadClass] ?: return null
        val urban = URBAN_KMH[roadClass] ?: return null
        return kmh < (rural + urban) / 2
    }

    /**
     * Valhalla's own switch between its rural and urban road speeds
     * (`kMaxRuralDensity` in src/mjolnir/speed_assigner.h): an edge whose
     * relative road density (0-15, `edge.density`) is above it is urban.
     */
    const val MAX_RURAL_DENSITY = 8

    /** Built-up area from Valhalla's road density on an edge ([MAX_RURAL_DENSITY]); null when unknown. */
    fun urbanByDensity(density: Int?): Boolean? = density?.takeIf { it in 0..15 }?.let { it > MAX_RURAL_DENSITY }

    /**
     * Built-up area from two sources that miss in different places: Valhalla's
     * road density on the edge ([roads]) and the pack's place density at the
     * car ([places]). Either one saying built-up is enough. The place grid
     * counts mapped shops and amenities, which are sparse in many Indian
     * suburbs, so it alone must not make a dense street network "rural" (a
     * residential street in East Delhi was estimated at the 70 of the open
     * road that way); a sparse road network alone must not make a village
     * with a centre rural either. Null when neither knows.
     */
    fun builtUp(roads: Boolean?, places: Boolean?): Boolean? = when {
        roads == true || places == true -> true
        roads == null && places == null -> null
        else -> false
    }

    /**
     * Built-up area: the pack's place density when the region has a search
     * index; otherwise a slow expected speed on a non-motorway road.
     */
    fun isUrban(densityUrban: Boolean?, expectedKmh: Double?, road: RoadClass): Boolean =
        densityUrban ?: (road != RoadClass.MOTORWAY && (expectedKmh ?: 50.0) < 50.0)
}
