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

    /** Spelling variants that mean the same word (and the `synonym` lines of lexicon.tsv). */
    val SYNONYMS: Map<String, List<String>> = HashMap<String, MutableSet<String>>().also { m ->
        fun group(words: List<String>) {
            for (w in words) m.getOrPut(w) { LinkedHashSet() }.addAll(words.filter { it != w })
        }
        group(listOf("centre", "center"))
        group(listOf("theatre", "theater"))
        group(listOf("harbour", "harbor"))
        group(listOf("metre", "meter"))
        group(listOf("grey", "gray"))
        for (line in Data.lines) if (line[0] == "synonym") group(line.drop(1).distinct())
    }.mapValues { it.value.toList() }

    /**
     * Short forms that stand for a phrase ("cp" → connaught place), from the
     * `alias` lines of lexicon.tsv: the query is also searched with the
     * phrase in place of the short form.
     */
    val ALIASES: Map<String, List<List<String>>> = HashMap<String, MutableList<List<String>>>().also { m ->
        for (line in Data.lines) if (line[0] == "alias" && line.size >= 3 && ' ' !in line[1]) {
            m.getOrPut(line[1]) { ArrayList() }.add(TextNormalizer.tokens(line[2]))
        }
    }

    /**
     * Phrases of two or three words that stand for another phrase, from the `alias` lines of
     * lexicon.tsv whose short form has several words: a brand's old or other name ("reliance smart"
     * → smart bazaar). Keyed by the words joined by a space.
     */
    val ALIAS_PHRASES: Map<String, List<List<String>>> = HashMap<String, MutableList<List<String>>>().also { m ->
        for (line in Data.lines) if (line[0] == "alias" && line.size >= 3 && ' ' in line[1]) {
            m.getOrPut(line[1]) { ArrayList() }.add(TextNormalizer.tokens(line[2]))
        }
    }

    /** The most words an [ALIAS_PHRASES] key has. */
    const val MAX_ALIAS_WORDS = 3

    /**
     * A category of place that a query can name instead of a place ("petrol
     * pump", "atm", "hospital"): its places are those of one of [kinds] (any
     * kind when null) whose name has one of [words] (any name when null).
     */
    class Category(val label: String, val phrases: List<List<String>>, val kinds: Set<String>?, val words: Set<String>?)

    /** The `category` lines of lexicon.tsv. */
    val CATEGORIES: List<Category> = Data.lines.filter { it[0] == "category" && it.size >= 4 }.map { line ->
        fun set(v: String) = if (v == "-") null else v.split(',').filter { it.isNotEmpty() }.toSet()
        val phrases = line[1].split(',').map { TextNormalizer.tokens(it) }.filter { it.isNotEmpty() }
        Category(phrases.first().joinToString(" "), phrases, set(line[2]), set(line[3]))
    }

    /**
     * Kinds left out of a category given by name words only (a road or bus stop named after a
     * hospital is not one, nor is a housing society called "Police Colony" or "Bank Apartments").
     */
    val NOT_IN_WORD_CATEGORY: Set<String> = setOf("road", "stop", "address", "building", "residential")

    /**
     * Words that say "near here" rather than name a place: dropped from a
     * query that has other words ("atm near me", "petrol pump nearby").
     */
    val FILLER: Set<String> = setOf(
        "near", "nearby", "nearest", "me", "around", "closest", "paas", "najdik", "nazdeek",
        // Hinglish: "petrol pump kahan hai", "atm kidhar hai"
        "kahan", "kaha", "kidhar", "hai", "hain", "milega",
    )

    /** Words that do not count as a name's own words when judging how fully a query covers it ("Medanta The Medicity"). */
    val NAME_STOPWORDS: Set<String> = setOf("the", "of", "and", "de", "het", "la", "le", "el", "der", "die", "das", "ka", "ki", "ke")

    /**
     * Where lexicon.tsv is, as an absolute resource path: the Android release build's shrinker
     * (R8) renames this class and moves it out of its package, and a lookup relative to it then
     * finds nothing, which left the shipped app without any alias, synonym or category word.
     */
    internal const val RESOURCE = "/org/orbitmaps/search/lexicon.tsv"

    /** lexicon.tsv: tab-separated fields, each comma-separated part normalized. */
    private object Data {
        val lines: List<List<String>> by lazy {
            val stream = Lexicon::class.java.getResourceAsStream(RESOURCE) ?: return@lazy emptyList()
            stream.bufferedReader(Charsets.UTF_8).useLines { seq ->
                seq.map { it.trimEnd() }.filter { it.isNotEmpty() && !it.startsWith("#") }
                    .map { l -> l.split('\t').mapIndexed { i, f -> if (i == 0) f.trim() else normalizeField(f) } }
                    .filter { it.size >= 2 }.toList()
            }
        }

        private fun normalizeField(f: String): String =
            if (f.trim() == "-") "-" else f.split(',').joinToString(",") { TextNormalizer.normalize(it.trim()) }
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
        "central", "centraal", "national", "international", "terminal", "junction", "block",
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
        // a market or shopping complex is filed as a mall: "brahmaputra market" finds "Brahmaputra Complex"
        put(setOf("mall"), "mall", "market", "bazaar", "bazar")
        put(setOf("hotel"), "hotel", "hostel")
        put(setOf("education"), "school", "university", "college")
        put(setOf("worship"), "temple", "mosque", "church", "mandir", "masjid", "gurudwara", "kerk", "kirche")
        put(setOf("food"), "restaurant", "cafe")
        put(setOf("fuel"), "fuel", "petrol", "gas")
        put(setOf("road"), "road", "street", "highway", "marg")
        put(setOf("city"), "city", "town")
        // a housing society or apartment complex: "galaxy vega society" finds "Galaxy Vega"
        put(setOf("residential"), "society", "societies", "apartment", "apartments", "flats")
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
