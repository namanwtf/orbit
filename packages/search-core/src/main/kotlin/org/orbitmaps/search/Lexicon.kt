package org.orbitmaps.search

/**
 * Word knowledge used on both sides of the index: abbreviations, spelling
 * variants, generic words a query may leave unmatched, and compound suffixes.
 * All keys and values are normalized (see [TextNormalizer.normalize]).
 *
 * The lists are deliberately global: street and place words of the languages
 * whose abbreviations people type most (English, Dutch, German, French,
 * Spanish, Portuguese, Nordic, Hindi/Urdu place words in Latin script).
 */
internal object Lexicon {

    /** Abbreviation → the full words it may stand for (ambiguous ones list several). */
    val EXPANSIONS: Map<String, List<String>> = buildMap {
        fun put(full: List<String>, vararg abbr: String) = abbr.forEach { put(it, full) }
        put(listOf("street", "saint", "sankt", "sint"), "st")
        put(listOf("strasse", "street"), "str")
        put(listOf("sainte"), "ste")
        put(listOf("avenue", "avenida"), "ave", "av")
        put(listOf("avenida"), "avda")
        put(listOf("road"), "rd")
        put(listOf("boulevard"), "blvd", "bd", "blv")
        put(listOf("place", "platz", "plaza", "plein"), "pl")
        put(listOf("platz", "plaza"), "plz")
        put(listOf("square"), "sq", "sqr")
        put(listOf("sector"), "sec", "sect")
        put(listOf("station"), "stn", "sta")
        put(listOf("hauptbahnhof"), "hbf")
        put(listOf("bahnhof"), "bf", "bhf")
        put(listOf("international"), "intl")
        put(listOf("national"), "natl")
        put(listOf("airport"), "arpt", "apt")
        put(listOf("highway"), "hwy")
        put(listOf("freeway"), "fwy")
        put(listOf("expressway"), "expy", "expwy")
        put(listOf("parkway"), "pkwy")
        put(listOf("lane"), "ln")
        put(listOf("drive", "doctor"), "dr")
        put(listOf("court"), "ct")
        put(listOf("crescent"), "cres")
        put(listOf("terrace"), "tce")
        put(listOf("mount", "mountain"), "mt")
        put(listOf("fort"), "ft")
        put(listOf("point", "port"), "pt")
        put(listOf("junction"), "jn", "jct", "jnc")
        put(listOf("university"), "univ", "uni")
        put(listOf("hospital"), "hosp")
        put(listOf("government"), "govt")
        put(listOf("market"), "mkt")
        put(listOf("nagar"), "ngr")
        put(listOf("center", "centre"), "ctr", "cntr")
        put(listOf("museum"), "mus")
        put(listOf("north"), "n", "nth")
        put(listOf("south"), "s", "sth")
        put(listOf("east"), "e")
        put(listOf("west"), "w")
        put(listOf("praca"), "pca")
        put(listOf("centraal"), "cs")
    }

    /** Spelling variants that mean the same word. */
    val SYNONYMS: Map<String, List<String>> = buildMap {
        fun pair(a: String, b: String) {
            put(a, listOf(b))
            put(b, listOf(a))
        }
        pair("centre", "center")
        pair("theatre", "theater")
        pair("harbour", "harbor")
        pair("metre", "meter")
        pair("grey", "gray")
    }

    /**
     * Generic words a query may contain without the place's name having them
     * ("dam sq" for "Dam", "schiphol airport" for "Schiphol"). A missing
     * generic word costs score instead of excluding the place.
     */
    val GENERIC: Set<String> = setOf(
        "street", "road", "avenue", "avenida", "boulevard", "square", "place", "platz", "plaza", "plein",
        "lane", "drive", "station", "airport", "park", "museum", "market", "the", "of", "de", "het",
        "la", "le", "el", "der", "die", "das", "and", "en", "et", "y", "metro", "stop", "bus", "temple",
        "church", "mosque", "hotel", "mall", "hospital", "university", "college", "school", "city",
        "town", "village", "centre", "center", "gate", "bridge", "marg", "chowk", "nagar", "sector",
        "central", "centraal", "national", "international", "terminal", "junction",
    )

    /**
     * Query words that name a kind of place: "amstel station" finds the
     * station "Amsterdam Amstel", "kashmere gate metro" the metro station.
     * The word counts as matched for an entry of that kind.
     */
    val KIND_WORDS: Map<String, Set<String>> = buildMap {
        fun put(kinds: Set<String>, vararg words: String) = words.forEach { put(it, kinds) }
        put(setOf("station", "metro"), "station", "stn", "railway", "train")
        put(setOf("metro"), "metro", "subway", "underground", "ubahn", "mrt")
        put(setOf("airport"), "airport", "aeropuerto", "aeroporto", "flughafen", "luchthaven")
        put(setOf("stop"), "stop", "tram", "bus", "halte", "haltestelle")
        put(setOf("park"), "park", "garden", "gardens")
        put(setOf("landmark"), "museum", "monument", "fort", "tower", "memorial")
        put(setOf("hospital"), "hospital", "clinic")
        put(setOf("mall"), "mall")
        put(setOf("hotel"), "hotel", "hostel")
        put(setOf("education"), "school", "university", "college")
        put(setOf("worship"), "temple", "mosque", "church", "mandir", "masjid", "gurudwara", "kerk", "kirche")
        put(setOf("food"), "restaurant", "cafe")
        put(setOf("fuel"), "fuel", "petrol", "gas")
        put(setOf("road"), "road", "street", "highway", "marg")
        put(setOf("city"), "city", "town")
    }

    /**
     * Suffixes of compound words that are also typed on their own
     * ("vondel park" → Vondelpark, "anne frank straat" → Anne Frankstraat).
     * Index words ending in one get the stem and the suffix as extra words.
     */
    val COMPOUND_SUFFIXES: List<String> = listOf(
        "strasse", "straat", "gracht", "plein", "platz", "plaats", "park", "weg", "laan", "kade", "dijk",
        "markt", "brug", "haven", "kerk", "kirche", "museum", "station", "bahnhof", "gasse", "allee",
        "berg", "burg", "dorf", "buurt", "singel", "gatan", "gata", "vagen", "vej", "gade", "torget",
        "plads", "nagar", "pur", "abad", "ganj", "garh", "vihar", "bagh",
    ).sortedByDescending { it.length }

    const val MIN_STEM = 3
}
