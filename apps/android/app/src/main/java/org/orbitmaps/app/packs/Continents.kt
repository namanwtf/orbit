package org.orbitmaps.app.packs

/**
 * The continents the Offline regions list is grouped by, with the slugs the
 * world catalog writes into packs.json ("continent"; Geofabrik's top level,
 * Russia counted as Europe). Manifests without the field (the hand-written
 * city regions, older builds) get the continent of the region's country from
 * [of], a small table of ISO 3166-1 codes built into the app.
 */
object Continents {
    const val OTHER = "other"

    private val NAMES = linkedMapOf(
        "africa" to "Africa",
        "antarctica" to "Antarctica",
        "asia" to "Asia",
        "australia-oceania" to "Australia and Oceania",
        "central-america" to "Central America and the Caribbean",
        "europe" to "Europe",
        "north-america" to "North America",
        "south-america" to "South America",
    )

    private val BY_COUNTRY: Map<String, String> = buildMap {
        fun add(continent: String, codes: String) = codes.split(' ').filter(String::isNotBlank).forEach { put(it, continent) }
        add(
            "europe",
            "AD AL AT AX BA BE BG BY CH CY CZ DE DK EE ES FI FO FR GB GE GG GI GR HR HU IE IM IS IT JE LI LT LU LV " +
                "MC MD ME MK MT NL NO PL PT RO RS RU SE SI SJ SK SM TR UA VA XK",
        )
        add(
            "asia",
            "AE AF AM AZ BD BH BN BT CN HK ID IL IN IQ IR JO JP KG KH KP KR KW KZ LA LB LK MM MN MO MV MY NP OM PH PK " +
                "PS QA SA SG SY TH TJ TL TM TW UZ VN YE",
        )
        add(
            "africa",
            "AO BF BI BJ BW CD CF CG CI CM CV DJ DZ EG EH ER ET GA GH GM GN GQ GW KE KM LR LS LY MA MG ML MR MU MW MZ " +
                "NA NE NG RE RW SC SD SH SL SN SO SS ST SZ TD TG TN TZ UG YT ZA ZM ZW",
        )
        add("north-america", "BM CA GL MX PM US")
        add(
            "central-america",
            "AG AI AW BB BL BQ BS BZ CR CU CW DM DO GD GP GT HN HT JM KN KY LC MF MQ MS NI PA PR SV SX TC TT VC VG VI",
        )
        add("south-america", "AR BO BR CL CO EC FK GF GS GY PE PY SR UY VE")
        add("australia-oceania", "AS AU CK FJ FM GU KI MH MP NC NF NR NU NZ PF PG PN PW SB TK TO TV UM VU WF WS")
        add("antarctica", "AQ BV HM TF")
    }

    /** The continent slug of ISO 3166-1 alpha-2 [country] ("NL" → "europe"), or null when the table has none. */
    fun of(country: String?): String? = country?.let { BY_COUNTRY[it.uppercase(java.util.Locale.ROOT)] }

    /** "europe" → "Europe"; an unknown slug from a newer builder is shown with its words capitalised. */
    fun name(slug: String): String = NAMES[slug] ?: if (slug == OTHER) {
        "Other regions"
    } else {
        slug.split('-').joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(java.util.Locale.ROOT) } }
    }

    /** Sort key: known continents by name, unknown slugs after them, [OTHER] last. */
    fun order(slug: String): Pair<Int, String> = when {
        slug == OTHER -> 2 to slug
        slug in NAMES -> 0 to name(slug)
        else -> 1 to name(slug)
    }
}
