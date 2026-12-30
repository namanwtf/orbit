package org.orbitmaps.guidance.speed

import org.orbitmaps.guidance.Countries
import org.orbitmaps.guidance.SpeedUnit
import kotlin.math.roundToInt

/** Where a speed limit came from. */
public enum class SpeedLimitOrigin {
    /** A numeric `maxspeed` (or `none`/`walk`/`signals`) is tagged on the way. */
    EXPLICIT,

    /** The way is tagged with a rule, not a number (`maxspeed=DE:rural`, `maxspeed:type=FR:urban`). */
    TAGGED_RULE,

    /** Nothing tagged: inferred from country, road class and urban/rural context. */
    INFERRED,
}

/** Direction of travel along the OSM way, for `maxspeed:forward` / `:backward`. */
public enum class TravelDirection { FORWARD, BACKWARD }

/**
 * A speed limit for one way and direction.
 *
 * [value] is in [unit] — the unit of the tag when explicit, else the country's
 * posting unit — so the HUD can draw exactly what the sign shows. It is null
 * when there is no numeric limit ([unlimited]) or the limit is [variable] and
 * no fallback applied.
 */
public data class SpeedLimit(
    val value: Int?,
    val unit: SpeedUnit,
    val origin: SpeedLimitOrigin,
    /** 0..1. Roughly: explicit ≥ 0.9, tagged rule ≈ 0.85, inferred 0.1-0.8 by country and road. */
    val confidence: Double,
    /** No general limit applies (German Autobahn, `maxspeed=none`). */
    val unlimited: Boolean = false,
    /** Advisory speed, when known (`maxspeed:advisory`, DE Richtgeschwindigkeit 130). */
    val advisory: Int? = null,
    /** Variable signs (`maxspeed=signals`); [value] is then the fallback default, if any. */
    val variable: Boolean = false,
    /** The value is a deliberate approximation (US state-agnostic defaults, unknown country). */
    val approximate: Boolean = false,
    /** Short machine-readable reason, e.g. "maxspeed=50", "DE:rural", "NL:motorway". */
    val rule: String,
) {
    public val isExplicit: Boolean get() = origin == SpeedLimitOrigin.EXPLICIT
    public val isInferred: Boolean get() = origin == SpeedLimitOrigin.INFERRED

    /** The limit in km/h, or null if there is no numeric limit. */
    public val kmh: Double? get() = value?.let { unit.toKmh(it.toDouble()) }

    /** The limit converted to [target], rounded to the nearest whole unit. */
    public fun valueIn(target: SpeedUnit): Int? =
        value?.let { if (target == unit) it else target.fromKmh(unit.toKmh(it.toDouble())).roundToInt() }
}

/**
 * Speed limit for a road, from its OSM tags when they say, else inferred from
 * per-country defaults by road class and urban/rural context.
 *
 * @param countryCode ISO 3166-1 alpha-2 ("NL") or a 3166-2 subdivision ("GB-WLS",
 *   "BE-VLG") where rules are regional.
 * @param roadClass the road's class; for `*_link` roads pass the parent class
 *   and `highway=*_link` in [tags] (link roads lower the confidence).
 * @param isUrban whether the road is inside a built-up area. Apps derive it from
 *   the region pack (place polygons / landuse density); tags such as
 *   `maxspeed:type=XX:urban` override it.
 * @param tags the OSM tags of the way; all optional.
 */
public fun inferSpeedLimit(
    countryCode: String,
    roadClass: RoadClass,
    isUrban: Boolean,
    tags: Map<String, String> = emptyMap(),
    direction: TravelDirection = TravelDirection.FORWARD,
): SpeedLimit = SpeedLimits.infer(countryCode, roadClass, isUrban, tags, direction)

public object SpeedLimits {
    /** Country codes with a dedicated rule row (others use a low-confidence worldwide fallback). */
    public val supportedCountries: Set<String> get() = CountryRules.supported

    /** The rule row used for [countryCode] (with subdivision overrides applied), or null. */
    public fun ruleFor(countryCode: String): CountryRule? = CountryRules.find(countryCode)

    public fun infer(
        countryCode: String,
        roadClass: RoadClass,
        isUrban: Boolean,
        tags: Map<String, String> = emptyMap(),
        direction: TravelDirection = TravelDirection.FORWARD,
    ): SpeedLimit {
        val countryUnit = Countries.speedUnit(countryCode)
        val dirKey = if (direction == TravelDirection.FORWARD) "maxspeed:forward" else "maxspeed:backward"
        val advisory = tags["maxspeed:advisory"]?.let(::parseNumber)?.first
        val raw = tags[dirKey] ?: tags["maxspeed"]
        val ctx = Context.from(roadClass, isUrban, tags, direction)

        if (raw != null) {
            when (val parsed = parseMaxspeed(raw)) {
                is Maxspeed.Numeric -> return SpeedLimit(
                    // OSM convention: a bare number is km/h everywhere; mph is always written out.
                    parsed.value, parsed.unit ?: SpeedUnit.KMH, SpeedLimitOrigin.EXPLICIT,
                    confidence = if (tags.containsKey(dirKey) || !hasDirectionalVariant(tags)) 0.95 else 0.85,
                    advisory = advisory, rule = "maxspeed=$raw",
                )
                Maxspeed.None -> {
                    return SpeedLimit(
                        null, countryUnit, SpeedLimitOrigin.EXPLICIT, 0.95, unlimited = true,
                        advisory = advisory ?: CountryRules.find(countryCode)?.motorwayAdvisory, rule = "maxspeed=none",
                    )
                }
                Maxspeed.Walk -> {
                    val r = CountryRules.findOrWorld(countryCode, countryUnit)
                    return SpeedLimit(r.walk, r.unit, SpeedLimitOrigin.EXPLICIT, 0.8, rule = "maxspeed=walk")
                }
                Maxspeed.Variable -> {
                    val fallback = inferDefault(countryCode, ctx, countryUnit)
                    return fallback.copy(
                        origin = SpeedLimitOrigin.EXPLICIT, variable = true,
                        confidence = fallback.confidence * 0.6, rule = "maxspeed=$raw",
                    )
                }
                is Maxspeed.Rule -> return fromRule(parsed, ctx, countryUnit, advisory)
                Maxspeed.Unparsed -> Unit // fall through to the rule tags and inference
            }
        }

        // A rule tag without a number: maxspeed:type, source:maxspeed, zone:maxspeed, zone:traffic.
        for (key in RULE_KEYS) {
            val v = tags[key] ?: continue
            val parsed = parseMaxspeed(v)
            if (parsed is Maxspeed.Rule) return fromRule(parsed, ctx, countryUnit, advisory)
        }

        val inferred = inferDefault(countryCode, ctx, countryUnit)
        return if (advisory != null && inferred.advisory == null) inferred.copy(advisory = advisory) else inferred
    }

    private val RULE_KEYS = listOf("maxspeed:type", "source:maxspeed", "zone:maxspeed", "zone:traffic")

    private fun hasDirectionalVariant(tags: Map<String, String>) =
        tags.containsKey("maxspeed:forward") || tags.containsKey("maxspeed:backward")

    /** `maxspeed=DE:rural` and friends: the tag names the rule, the table supplies the number. */
    private fun fromRule(rule: Maxspeed.Rule, ctx: Context, countryUnit: SpeedUnit, advisory: Int?): SpeedLimit {
        val code = rule.country
        val unit = if (CountryRules.find(code) != null) Countries.speedUnit(code) else countryUnit
        val tagText = "${rule.country}:${rule.zone}"
        rule.zone.zoneNumber()?.let {
            return SpeedLimit(it, unit, SpeedLimitOrigin.TAGGED_RULE, 0.9, advisory = advisory, rule = tagText)
        }
        val forced = when (rule.zone) {
            "urban", "nsl_restricted" -> ctx.copy(urban = true)
            "rural", "nsl_single" -> ctx.copy(urban = false, dual = false, lanesInDirection = 1)
            "nsl_dual", "dual_carriageway" -> ctx.copy(urban = false, dual = true)
            "motorway" -> ctx.copy(roadClass = RoadClass.MOTORWAY, urban = false)
            "trunk", "motorroad", "expressway" -> ctx.copy(roadClass = RoadClass.TRUNK, motorroad = true, urban = false)
            "living_street", "woonerf" -> ctx.copy(roadClass = RoadClass.LIVING_STREET)
            "bicycle_road", "cyclestreet" -> return SpeedLimit(30, unit, SpeedLimitOrigin.TAGGED_RULE, 0.85, rule = tagText)
            "walk" -> {
                val r = CountryRules.findOrWorld(code, unit)
                return SpeedLimit(r.walk, r.unit, SpeedLimitOrigin.TAGGED_RULE, 0.8, rule = tagText)
            }
            else -> null
        }
        if (forced == null) {
            // A rule we do not know: fall back to inference, but say what was tagged.
            val d = inferDefault(code, ctx, countryUnit)
            return d.copy(confidence = d.confidence * 0.8, rule = tagText)
        }
        val d = inferDefault(code, forced.copy(classFactorOverride = 1.0), countryUnit)
        return d.copy(
            origin = SpeedLimitOrigin.TAGGED_RULE,
            confidence = if (d.approximate) d.confidence else maxOf(0.85, d.confidence),
            advisory = advisory ?: d.advisory,
            rule = tagText,
        )
    }

    private fun inferDefault(countryCode: String, ctx: Context, countryUnit: SpeedUnit): SpeedLimit {
        val known = CountryRules.find(countryCode)
        val r = known ?: CountryRules.findOrWorld(countryCode, countryUnit)
        val label = "${r.code}:" + ctx.label()
        var conf = r.confidence
        if (r.variesBySubdivision && !ctx.urban) conf *= 0.75
        conf *= ctx.classFactorOverride ?: classFactor(ctx.roadClass)
        if (ctx.isLink) conf *= 0.7

        fun result(v: Int?, factor: Double = 1.0, unlimited: Boolean = false, advisory: Int? = null) = SpeedLimit(
            v, r.unit, SpeedLimitOrigin.INFERRED, (conf * factor).coerceIn(0.05, 0.95), unlimited = unlimited,
            advisory = advisory, approximate = r.approximate || known == null, rule = label,
        )

        val rc = ctx.roadClass
        if (rc == RoadClass.LIVING_STREET) {
            r.livingStreet?.let { return result(it) }
            val v = (if (ctx.urban) r.urbanByClass else r.ruralByClass)[rc]
            if (v != null) return result(v, 0.8)
            return result(if (ctx.urban) r.urban else r.rural, 0.5)
        }
        if (rc == RoadClass.MOTORWAY) {
            val signed = if (r.motorwaySignedOnly) 0.6 else 1.0
            if (r.motorway == null) {
                return result(null, unlimited = r.motorwayAdvisory != null, advisory = r.motorwayAdvisory)
            }
            return result(if (ctx.urban) r.urbanMotorway ?: r.motorway else r.motorway, signed)
        }
        // Motorroad defaults (Kraftfahrstraße, autoweg, route express) apply outside built-up areas.
        if (ctx.motorroad && !ctx.urban && r.motorroad != null) return result(r.motorroad)
        if (ctx.urban) {
            if (r.urbanSingleLane != null && ctx.lanesInDirection == 1 && rc != RoadClass.TRUNK) {
                return result(r.urbanSingleLane)
            }
            if (r.urbanSingleLane != null && ctx.lanesInDirection != null && ctx.lanesInDirection >= 2) {
                return result(r.urban)
            }
            return result(r.urbanByClass[rc] ?: r.urban)
        }
        if (ctx.dual && r.ruralDual != null) return result(r.ruralDual)
        if (ctx.lanesInDirection != null && ctx.lanesInDirection >= 2 && r.ruralMultiLane != null) {
            return result(r.ruralMultiLane)
        }
        return result(r.ruralByClass[rc] ?: r.rural)
    }

    /** How well a country default describes a road of this class in practice. */
    private fun classFactor(rc: RoadClass): Double = when (rc) {
        RoadClass.MOTORWAY -> 0.95
        RoadClass.TRUNK, RoadClass.PRIMARY, RoadClass.SECONDARY -> 0.9
        RoadClass.TERTIARY -> 0.9
        RoadClass.UNCLASSIFIED -> 0.85
        RoadClass.RESIDENTIAL -> 0.85 // many cities sign 30 zones
        RoadClass.LIVING_STREET -> 0.9
        RoadClass.SERVICE -> 0.5 // car parks, driveways: often private or signed lower
    }

    private fun String.zoneNumber(): Int? {
        // "zone30", "zone:30", "zone 30", "30" (as in "DE:30")
        val digits = removePrefix("zone").trimStart(':', ' ')
        return digits.toIntOrNull()?.takeIf { it in 1..200 }
    }
}

/** Road context used by inference; derived from the arguments and tags. */
internal data class Context(
    val roadClass: RoadClass,
    val urban: Boolean,
    val dual: Boolean,
    val motorroad: Boolean,
    val lanesInDirection: Int?,
    val isLink: Boolean,
    val classFactorOverride: Double? = null,
) {
    fun label(): String = when {
        roadClass == RoadClass.MOTORWAY -> "motorway"
        roadClass == RoadClass.LIVING_STREET -> "living_street"
        motorroad -> "motorroad"
        urban -> "urban"
        dual -> "rural_dual"
        else -> "rural"
    }

    companion object {
        fun from(rc: RoadClass, isUrban: Boolean, tags: Map<String, String>, dir: TravelDirection): Context {
            val oneway = tags["oneway"].let { it == "yes" || it == "1" || it == "-1" || it == "true" } ||
                tags["junction"] == "roundabout" || rc == RoadClass.MOTORWAY
            val lanesDir = when {
                oneway -> tags["lanes"]?.toIntOrNull()
                dir == TravelDirection.FORWARD -> tags["lanes:forward"]?.toIntOrNull()
                else -> tags["lanes:backward"]?.toIntOrNull()
            } ?: tags["lanes"]?.toIntOrNull()?.let { if (!oneway && it >= 2 && it % 2 == 0) it / 2 else if (!oneway && it == 1) 1 else null }
            val dual = tags["dual_carriageway"] == "yes" ||
                (oneway && (rc == RoadClass.TRUNK || rc == RoadClass.MOTORWAY) && tags["junction"] != "roundabout")
            val link = tags["highway"]?.endsWith("_link") == true
            return Context(rc, isUrban, dual, tags["motorroad"] == "yes", lanesDir, link)
        }
    }
}

/** A parsed `maxspeed` value. */
internal sealed interface Maxspeed {
    data class Numeric(val value: Int, val unit: SpeedUnit?) : Maxspeed
    data class Rule(val country: String, val zone: String) : Maxspeed
    data object None : Maxspeed
    data object Walk : Maxspeed
    data object Variable : Maxspeed
    data object Unparsed : Maxspeed
}

/**
 * Parses OSM `maxspeed` syntax: "50", "50 km/h", "30 mph", "none", "walk",
 * "signals", "variable", "DE:urban", "BE-VLG:rural", "DE:zone30", "GB:nsl_single".
 * For lists ("50;30") the first value wins.
 */
internal fun parseMaxspeed(raw: String): Maxspeed {
    val v = raw.trim().substringBefore(';').trim()
    if (v.isEmpty()) return Maxspeed.Unparsed
    when (v.lowercase()) {
        "none", "unlimited" -> return Maxspeed.None
        "walk" -> return Maxspeed.Walk
        "signals", "variable" -> return Maxspeed.Variable
    }
    parseNumber(v)?.let { (n, unit) -> return Maxspeed.Numeric(n, unit) }
    val colon = v.indexOf(':')
    if (colon in 2..6) {
        val country = v.substring(0, colon).uppercase().let { if (it == "UK") "GB" else it }
        val zone = v.substring(colon + 1).trim().lowercase()
        if (country.substringBefore('-').length == 2 && zone.isNotEmpty()) return Maxspeed.Rule(country, zone)
    }
    return Maxspeed.Unparsed
}

private val NUMBER = Regex("""^(\d{1,3})(?:\.\d+)?\s*(km/h|kmh|kph|mph|knots)?$""", RegexOption.IGNORE_CASE)

/** "50" → (50, null), "30 mph" → (30, MPH). Knots and out-of-range values are rejected. */
internal fun parseNumber(v: String): Pair<Int, SpeedUnit?>? {
    val m = NUMBER.matchEntire(v.trim()) ?: return null
    val n = m.groupValues[1].toInt()
    if (n == 0 || n > 300) return null
    val unit = when (m.groupValues[2].lowercase()) {
        "" -> null
        "mph" -> SpeedUnit.MPH
        "knots" -> return null
        else -> SpeedUnit.KMH
    }
    return n to unit
}
