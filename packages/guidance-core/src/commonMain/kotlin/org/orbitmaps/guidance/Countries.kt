package org.orbitmaps.guidance

/** Which side of the road traffic keeps to. */
public enum class DrivingSide { LEFT, RIGHT }

/** Unit of a speed value. */
public enum class SpeedUnit(public val kmhFactor: Double, public val symbol: String) {
    KMH(1.0, "km/h"),
    MPH(1.609344, "mph"),
    ;

    public fun toKmh(v: Double): Double = v * kmhFactor
    public fun fromKmh(kmh: Double): Double = kmh / kmhFactor
}

/**
 * How distances are spoken and shown.
 * - [METRIC]: metres and kilometres.
 * - [IMPERIAL_US]: feet below a tenth of a mile, then miles (US practice).
 * - [IMPERIAL_UK]: yards below a quarter mile, then miles (UK road signs and satnavs).
 */
public enum class UnitSystem { METRIC, IMPERIAL_US, IMPERIAL_UK }

/**
 * Per-country conventions that guidance needs before any map data is read:
 * driving side, the unit speed limits are posted in, and distance units.
 * Codes are ISO 3166-1 alpha-2; ISO 3166-2 subdivision codes ("GB-WLS") are
 * accepted and resolved to their country. Unknown codes fall back to the
 * worldwide majority: right-hand traffic, km/h, metric.
 */
public object Countries {
    /**
     * Left-hand traffic countries and territories. Source: OSM wiki
     * "Key:driving_side" and the widely reproduced list of left-hand traffic
     * jurisdictions; matches the driving-side check in infra/.
     */
    private val leftHandTraffic: Set<String> = setOf(
        "AG", "AI", "AU", "BB", "BD", "BM", "BN", "BS", "BT", "BW", "CC", "CK", "CX", "CY", "DM", "FJ",
        "FK", "GB", "GD", "GG", "GY", "HK", "ID", "IE", "IM", "IN", "JE", "JM", "JP", "KE", "KI", "KN",
        "KY", "LC", "LK", "LS", "MO", "MS", "MT", "MU", "MV", "MW", "MY", "MZ", "NA", "NF", "NP", "NR",
        "NU", "NZ", "PG", "PK", "PN", "SB", "SC", "SG", "SH", "SR", "SZ", "TC", "TH", "TK", "TL", "TO",
        "TT", "TV", "TZ", "UG", "VC", "VG", "VI", "WS", "ZA", "ZM", "ZW",
    )

    /**
     * Speed limits posted in miles per hour: the US and its territories, the UK
     * and the Crown dependencies, Liberia and a few Caribbean and Atlantic
     * territories. Everyone else posts km/h. Small territories not listed here
     * fall back to km/h; an explicit "NN mph" maxspeed tag always wins.
     */
    private val mphCountries: Set<String> = setOf(
        "US", "PR", "VI", "GU", "AS", "MP", "GB", "IM", "JE", "GG", "LR", "BS", "BZ", "KY", "VG", "TC",
        "AI", "MS", "FK",
    )

    /** Countries whose road distances are miles (and which unit is used below a mile). */
    private val imperialUk: Set<String> = setOf("GB", "IM", "JE", "GG")
    private val imperialUs: Set<String> = setOf("US", "PR", "VI", "GU", "AS", "MP", "LR")

    /** Upper-cased country part of an ISO 3166-1 or 3166-2 code. */
    public fun countryOf(code: String): String = code.trim().substringBefore('-').uppercase()

    public fun drivingSide(code: String): DrivingSide =
        if (countryOf(code) in leftHandTraffic) DrivingSide.LEFT else DrivingSide.RIGHT

    public fun speedUnit(code: String): SpeedUnit =
        if (countryOf(code) in mphCountries) SpeedUnit.MPH else SpeedUnit.KMH

    public fun unitSystem(code: String): UnitSystem = when (countryOf(code)) {
        in imperialUk -> UnitSystem.IMPERIAL_UK
        in imperialUs -> UnitSystem.IMPERIAL_US
        else -> UnitSystem.METRIC
    }
}
