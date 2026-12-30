package org.orbitmaps.guidance.signs

import org.orbitmaps.guidance.Countries

/** Which kind of road a direction sign stands on: countries colour motorway signs apart from the rest. */
public enum class SignRoad {
    /** Motorways, expressways and their exits and forks. */
    MOTORWAY,

    /** Every other road with direction signs. */
    OTHER,
}

/**
 * Colours of a direction (guide) sign, as 0xAARRGGBB.
 *
 * @property known false for the neutral sign Orbit draws where it has no
 *   rule for the country (the colours then say nothing about the real sign).
 */
public data class GuideSignStyle(
    val background: Long,
    val text: Long,
    val border: Long,
    val known: Boolean,
) {
    public companion object {
        public val GREEN: GuideSignStyle = GuideSignStyle(0xFF00704AL, WHITE, WHITE, true)
        public val BLUE: GuideSignStyle = GuideSignStyle(0xFF1F4E9AL, WHITE, WHITE, true)
        public val YELLOW: GuideSignStyle = GuideSignStyle(0xFFF6C80EL, BLACK, BLACK, true)

        /** Dark slate with white text: Orbit's own, for countries without a rule here. */
        public val NEUTRAL: GuideSignStyle = GuideSignStyle(0xFF374151L, WHITE, 0xFFD1D5DBL, false)
    }
}

private const val WHITE = 0xFFFFFFFFL
private const val BLACK = 0xFF111111L

/**
 * Background colours of direction signs per country, for the signboard the
 * map draws at a junction. Only countries whose convention is well known are
 * listed; every other country gets [GuideSignStyle.NEUTRAL], so Orbit never
 * claims a colour it does not know. ISO 3166-2 codes resolve to their country.
 *
 * Sources: the national sign manuals named per row (and the Wikipedia
 * "Comparison of European road signs" and "Road signs in …" articles that
 * reproduce them). Corrections are welcome; a row is easy to add.
 */
public object GuideSigns {
    private data class Rule(val motorway: GuideSignStyle, val other: GuideSignStyle)

    private val G = GuideSignStyle.GREEN
    private val B = GuideSignStyle.BLUE
    private val Y = GuideSignStyle.YELLOW
    private val N = GuideSignStyle.NEUTRAL

    private val rules: Map<String, Rule> = mapOf(
        // GB 5768.2: expressway guide signs green, other roads blue.
        "CN" to Rule(G, B),
        // Taiwan: national freeways green, provincial and county roads blue.
        "TW" to Rule(G, B),
        // Japan (道路標識令): expressways green, general roads blue.
        "JP" to Rule(G, B),
        // MUTCD 2009 ch. 2D/2E: guide signs are green with white legends.
        "US" to Rule(G, G), "PR" to Rule(G, G), "GU" to Rule(G, G), "VI" to Rule(G, G),
        // Canada (TAC MUTCDC): green guide signs.
        "CA" to Rule(G, G),
        // AS 1742.2 / NZ TCD: green direction signs on motorways and major roads.
        "AU" to Rule(G, G), "NZ" to Rule(G, G),
        // IRC:67: green direction signs on national highways and expressways (city signs vary).
        "IN" to Rule(G, G),
        // RVV 1990 / ANWB: blue direction signs on motorways and main roads.
        "NL" to Rule(B, B),
        // StVO / RWB: Autobahn blue; yellow on other roads outside built-up areas.
        "DE" to Rule(B, Y),
        // France (IISR): autoroutes blue, main roads green.
        "FR" to Rule(B, G),
        // UK (TSRGD): motorways blue, primary routes green.
        "GB" to Rule(B, G), "IE" to Rule(B, G),
        // Italy (Codice della strada): autostrade green, other roads blue.
        "IT" to Rule(G, B),
        // Switzerland (SSV): motorways green, main roads blue.
        "CH" to Rule(G, B),
        // Spain and Portugal: motorways blue; others vary by road owner.
        "ES" to Rule(B, N), "PT" to Rule(B, N),
        // Greece, Croatia, Slovenia: motorways green, other roads blue.
        "GR" to Rule(G, B), "HR" to Rule(G, B), "SI" to Rule(G, B),
    )

    /** The sign colours for [country] (ISO 3166-1 or 3166-2; null or unknown → neutral) on [road]. */
    public fun style(country: String?, road: SignRoad): GuideSignStyle {
        val rule = country?.let { rules[Countries.countryOf(it)] } ?: return GuideSignStyle.NEUTRAL
        return if (road == SignRoad.MOTORWAY) rule.motorway else rule.other
    }

    /** Whether [country] has a rule here (else [style] is the neutral sign). */
    public fun knows(country: String?): Boolean = country != null && Countries.countryOf(country) in rules
}
