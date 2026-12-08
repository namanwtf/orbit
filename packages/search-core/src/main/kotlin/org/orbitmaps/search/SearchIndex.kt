package org.orbitmaps.search

import java.io.Reader
import java.io.StringReader
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt

/** A point in WGS84 degrees. */
data class LngLat(val lon: Double, val lat: Double)

/**
 * One search result: a place, shown by its main name.
 *
 * @property matchedName the name variant that matched (alt/old/local-language
 *   name) when it is not the main name, else null.
 * @property distanceM metres from the search origin, NaN without one.
 */
data class SearchHit(
    val name: String,
    val kind: String,
    val lon: Double,
    val lat: Double,
    val rank: Int,
    val distanceM: Double,
    val matchedName: String?,
    val region: String?,
    val score: Double,
)

/**
 * Offline place search over one or more region-pack search indexes.
 *
 * Built once per loaded pack set (≈0.3 s for 100k entries on a desktop JVM),
 * then answers each keystroke from an in-memory word index:
 *
 *  1. The query is normalized ([TextNormalizer]) and split into tokens;
 *     words that only mean "near here" ("near me", "nearby") are dropped.
 *  2. Each token is matched against the sorted vocabulary: exact, prefix
 *     (binary search), abbreviation/synonym expansions, bounded typo
 *     tolerance (Damerau-Levenshtein, 1 edit from 4 letters, 2 from 8, also
 *     against word prefixes so a half-typed word with a typo still matches)
 *     and a phonetic skeleton. Token results are cached across keystrokes.
 *  3. Posting lists give the entries; each entry sums the best quality per
 *     token. All tokens must match, except generic words ("street", "sq",
 *     "station"), which only cost score, and one token in queries of three
 *     or more tokens ("sec 18 noida" still finds "Sector 18").
 *  4. The query is also tried in other forms (variants): short forms
 *     replaced by what they stand for ("cp" → connaught place, from
 *     lexicon.tsv), a word written as one split into two index words
 *     ("cyberhub" → cyber hub), two words joined ("select city walk" →
 *     citywalk). A place keeps its best score over the forms.
 *  5. Score = 1000 × match (+ a bonus when the query covers the whole name)
 *     + 2 × importance rank − a distance cost that grows with the logarithm
 *     of the distance and weighs less for important places, so a nearby
 *     exact match beats a far one and a famous far place still shows.
 *  6. A query that names a category ("petrol pump", "atm", "hospital",
 *     lexicon.tsv) lists that category's places, nearest first; a name with
 *     a category ("hp petrol pump", "apollo pharmacy") lists the places of
 *     the category with that name, nearer first.
 *  7. A query that ends with where to look ("mcdonalds sector 18",
 *     "sector 29 gurgaon", "starbucks khan market") is also searched as the
 *     first words around the place the last words name.
 *  8. Entries collapse to places (name variants share the kind and
 *     coordinates of the main entry) and same-name pieces of one road.
 *
 * `search` is synchronized: it reuses scratch buffers instead of allocating
 * large arrays per keystroke (no GC churn on phones).
 *
 * Memory: entries live in primitive columns ([EntryTable]); posting lists
 * are one int array; the words an address shares with every other address
 * of its street ("…, Linnaeusstraat, Amsterdam") are posted once for the
 * street and expanded to its entries while scoring. Amsterdam's 793k
 * entries take about 50 MB of heap instead of 230 MB.
 */
class SearchIndex private constructor(
    private val entries: EntryTable,
    /** Distinct words of the name, parenthesised parts and words like "the" left out. */
    private val coreWords: ByteArray,
    /** How many of those words say what the place is, by its kind ("Gurdwara" of a place of worship). */
    private val descriptive: ByteArray,
    private val placeOf: IntArray,
    /** Bits: the entry is a name variant in another script than its place's main name. */
    private val crossScript: LongArray,
    private val vocab: Array<String>,
    private val vocabMask: IntArray,
    /** Number of entries that have each word. */
    private val wordCount: IntArray,
    /** Postings of word w: post[postStart[w] until postStart[w + 1]], entries or shared tails ([TAIL_FLAG]). */
    private val postStart: IntArray,
    private val post: IntArray,
    /** The entries indexed under shared tail t: tailEntries[tailStart[t] until tailStart[t + 1]]. */
    private val tailStart: IntArray,
    private val tailEntries: IntArray,
    private val skels: Array<String>,
    private val skelMask: IntArray,
    private val skelWords: Array<IntArray>,
    private val translit: Transliterator,
) {
    /** Number of entries (names, including variants). */
    val size: Int get() = entries.size

    /** Number of distinct places. */
    val places: Int = placeOf.indices.count { placeOf[it] == it }

    /** Number of distinct index words. */
    val vocabularySize: Int get() = vocab.size

    private val cityCode = entries.codeOf("city")
    private val areaCode = entries.codeOf("area")
    private val stopCode = entries.codeOf("stop")
    private val anchorKind = BooleanArray(entries.kindCount) { entries.kindName(it) in ANCHOR_KINDS }

    // ---- per-search scratch (guarded by `this`), allocated on the first search ----
    private val fuzzy = Fuzzy()
    private var stamp = IntArray(0)

    /** Per entry: bits of the query words matched (low 8), and of those matched by the entry's kind (next 8). */
    private var mask = IntArray(0)
    private var sum = FloatArray(0)

    /** Per entry: the best quality of the current query word. */
    private var tokenBest = FloatArray(0)
    private var touched = IntArray(0)
    private var touchedCount = 0
    private var generation = 0
    private val wordStamp = IntArray(vocab.size)
    private val wordQLast = FloatArray(vocab.size)
    private val wordQInner = FloatArray(vocab.size)
    private var wordGeneration = 0
    private var categoryBits = LongArray(0)
    private var stampedMembers: IntArray? = null
    private val categoryMembers = HashMap<Lexicon.Category, IntArray>()
    private val cache = object : LinkedHashMap<String, TokenMatches>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TokenMatches>) = size > 96
    }

    private class TokenMatches(
        val words: IntArray,
        val qLast: FloatArray,
        val qInner: FloatArray,
        val orderLast: IntArray,
        val orderInner: IntArray,
        val generic: Boolean,
        /** Kinds of place this token names ("station" → station, metro), or null. */
        val kinds: Set<String>?,
    )

    /**
     * The best entry found for one place, over all the forms of the query tried.
     *
     * @property allTokens every query word matched the name (not only its kind).
     * @property quality the mean match quality of the query words (1 = all exact).
     * @property unmatched words of the name no query word matched.
     */
    private class Candidate(
        val entry: Int,
        val score: Double,
        val allTokens: Boolean,
        val quality: Double,
        val unmatched: Int,
        val showVariant: Boolean,
    )

    /** Candidates by place; a place keeps its best-scored entry. */
    private class Pool {
        val byPlace = HashMap<Int, Candidate>()

        /** Places that one of the forms of the query matched with every word (by any of their names). */
        val named = HashSet<Int>()

        /** A place's whole name is the query, every word spelt right: the query names it. */
        var exact = false

        fun offer(place: Int, c: Candidate) {
            val old = byPlace[place]
            if (old == null || c.score > old.score) byPlace[place] = c
            if (c.allTokens) named.add(place)
        }

        fun best(): Candidate? = byPlace.values.maxByOrNull { it.score }
    }

    /** Which entries a scoring pass may return. */
    private enum class Only { ALL, CATEGORY, ANCHOR }

    /**
     * Settings of one scoring pass: distances from [origin], weighed by [weight]; [adjust] added
     * to the match; with [radiusM], only places that close to [origin] and no cities (a search
     * around a named place).
     */
    private class Pass(
        val origin: LngLat?,
        val only: Only = Only.ALL,
        val weight: Double = DISTANCE_WEIGHT,
        val adjust: Double = 0.0,
        val radiusM: Double = Double.POSITIVE_INFINITY,
        /** Only places whose whole name the words are (descriptive words aside), spelt right. */
        val wholeName: Boolean = false,
    ) {
        val cosLat = origin?.let { cos(Math.toRadians(it.lat)) } ?: 1.0

        fun adjusted(by: Double) = Pass(origin, only, weight, adjust + by, radiusM, wholeName)
    }

    @Synchronized
    fun search(query: String, near: LngLat? = null, limit: Int = 8): List<SearchHit> {
        val qNorm = TextNormalizer.normalize(query, translit)
        if (qNorm.isEmpty() || limit <= 0) return emptyList()
        if (qNorm.length < 2 && qNorm[0].code < 0x2E80) return emptyList() // one Latin letter: wait (CJK may be 1 char)
        val lastComplete = query.isNotEmpty() && !query.last().isLetterOrDigit()
        val tokens = withoutFiller(TextNormalizer.tokens(qNorm)).take(MAX_TOKENS)
        val cap = limit * 4 + 8
        // "aiims metro", "akshardham station": the query asks for the station, not the place it is named after
        val transitAsked = tokens.any { t -> matches(t).kinds?.any { it in TRANSIT_KINDS } == true }

        val category = findCategory(tokens)
        if (category != null && category.second == tokens.size) {
            // only a category ("petrol pump", "atm near me"): its places, nearest first; name matches after them
            val pool = Pool()
            scanCategory(category.first, Pass(near), pool, cap)
            val out = collapse(pool, near, limit, transitAsked)
            if (out.size >= limit) return out
            val rest = Pool()
            textSearch(tokens, lastComplete, Pass(near), rest, cap)
            val shown = out.map { it.name to it.kind }.toHashSet()
            return out + collapse(rest, near, limit, transitAsked).filter { (it.name to it.kind) !in shown }.take(limit - out.size)
        }

        val pool = Pool()
        textSearch(tokens, lastComplete, Pass(near), pool, cap)
        var categoryNamed = false
        if (category != null) {
            // a name and a category ("hp petrol pump", "apollo pharmacy"): the category's places with that name, nearer first
            val (cat, len, atEnd) = category
            val subject = if (atEnd) tokens.subList(0, tokens.size - len) else tokens.subList(len, tokens.size)
            stampCategory(cat)
            val inCategory = Pool()
            textSearch(subject, lastComplete || !atEnd, Pass(near, Only.CATEGORY, CATEGORY_WEIGHT), inCategory, cap)
            categoryNamed = inCategory.named.isNotEmpty()
            for ((place, c) in inCategory.byPlace) pool.offer(place, c)
            pool.exact = pool.exact || inCategory.exact
        }
        // where to look, named at the end ("… near <place>") unless a category is ("hp petrol pump" is not near a
        // "pump"), else at the start ("cyber hub starbucks") unless a category is ("petrol pump sector 18");
        // a category no place of which has the other words may end a place's name ("starbucks khan market").
        // Not when a place is named exactly by the query ("amsterdam zuid" is the station, not Amsterdam near Zuid)
        val categoryAtEnd = category?.third == true && categoryNamed
        val categoryAtStart = category?.third == false && categoryNamed
        if (tokens.size >= 2 && !pool.exact) searchAround(tokens, lastComplete, near, pool, cap, tryEnd = !categoryAtEnd, tryStart = !categoryAtStart)
        if (tokens.size == 1 && near != null) preferLocalBrand(tokens[0], near, pool)
        return collapse(pool, near, limit, transitAsked)
    }

    /**
     * "amrapali" near Greater Noida West: one word that begins the names of several places around
     * the user (a builder's housing societies, a market's shops) names those places, as much as a
     * place called just that word further away (a jeweller "Amrapali" 20 km off). The places within
     * [LOCAL_BRAND_M] whose name starts with the whole word get the bonus of an equal name instead of
     * that of a prefix, when at least [LOCAL_BRAND_MIN] of them are there. Not when the word is
     * itself the name of a town or neighbourhood ("noida": the city), nor while it is being typed
     * ("amra": the next letters may say which).
     */
    private fun preferLocalBrand(token: String, near: LngLat, pool: Pool) {
        if (token.length < LOCAL_BRAND_MIN_LEN || TextNormalizer.isNumeric(token)) return
        val m = matches(token)
        if (m.generic || m.kinds != null) return
        val word = token.toByteArray(Charsets.UTF_8)
        val lead = "$token ".toByteArray(Charsets.UTF_8)
        val cosLat = cos(Math.toRadians(near.lat))
        val local = ArrayList<Int>()
        for ((place, c) in pool.byPlace) {
            val e = c.entry
            val kind = entries.kindCode(e)
            if ((kind == cityCode || kind == areaCode) && (entries.normMatches(e, word, EntryTable.EQUAL) || entries.coreMatches(e, word, EntryTable.EQUAL))) return
            if (!c.allTokens || !entries.normMatches(e, lead, EntryTable.PREFIX)) continue
            if (approxMetres(near, entries.lon(place), entries.lat(place), cosLat) <= LOCAL_BRAND_M) local.add(place)
        }
        if (local.size < LOCAL_BRAND_MIN) return
        for (place in local) {
            val c = pool.byPlace.getValue(place)
            pool.byPlace[place] = Candidate(c.entry, c.score + (EQUAL_BONUS - PREFIX_BONUS) * 1000.0, c.allTokens, c.quality, c.unmatched, c.showVariant)
        }
    }

    /**
     * "mcdonalds sector 18", "sector 29 gurgaon", "cp delhi": when the last
     * one to three words name a place (a city, area, station, landmark, mall…)
     * well (every word, spelt right) and that place does not itself carry the
     * first words, the first words are also searched around that place:
     * within [AROUND_CITY_M] of a city, [AROUND_AREA_M] of an area and
     * [AROUND_M] of anything smaller, nearness to it weighing [AROUND_WEIGHT].
     * Failing that, the first words may name the place ("cyber hub starbucks").
     */
    private fun searchAround(tokens: List<String>, lastComplete: Boolean, near: LngLat?, pool: Pool, cap: Int, tryEnd: Boolean, tryStart: Boolean) {
        var atEnd = true
        var town = false
        var found = if (tryEnd) findAnchor(tokens, true, lastComplete, near, pool) else null
        val start = if (tryStart) findAnchor(tokens, false, lastComplete, near, pool) else null
        // "gurugram sector 29", "noida mcdonalds", "indirapuram shipra mall": a town or neighbourhood named first
        // says where the rest is (townFirst); "cyber hub starbucks": where to look first, when no place has all
        // the words ("kashmiri gate isbt" has)
        if (start != null) {
            town = townFirst(start.first, found?.first, tokens.subList(start.second, tokens.size))
            if (town || (found == null && pool.named.isEmpty())) {
                found = start
                atEnd = false
            }
        }
        val (a, anchorLen) = found ?: return
        val at = LngLat(entries.lon(a.entry), entries.lat(a.entry))
        val radius = when (entries.kindCode(a.entry)) {
            cityCode -> AROUND_CITY_M
            areaCode -> AROUND_AREA_M
            else -> AROUND_M
        }
        val subject = if (atEnd) tokens.subList(0, tokens.size - anchorLen) else tokens.subList(anchorLen, tokens.size)
        // after a place named first, the words must be a whole name, spelt out ("… starbucks"): not a word of one
        // ("artis zoo" is not the Zooful shop near the zoo Artis), not the start of one while typing; after a town,
        // any name in it ("gn expo mart": India Expo Mart in Greater Noida)
        val subjectComplete = true
        val whole = !atEnd && !town
        val category = findCategory(subject)
        when {
            category != null && category.second == subject.size -> scanCategory(category.first, Pass(at, adjust = AROUND, radiusM = radius), pool, cap)
            category != null -> {
                val (cat, len, catAtEnd) = category
                stampCategory(cat)
                val name = if (catAtEnd) subject.subList(0, subject.size - len) else subject.subList(len, subject.size)
                textSearch(name, subjectComplete || !catAtEnd, Pass(at, Only.CATEGORY, AROUND_WEIGHT, AROUND, radius, whole), pool, cap)
            }
            else -> {
                val around = Pool()
                textSearch(subject, subjectComplete, Pass(at, Only.ALL, AROUND_WEIGHT, AROUND, radius, whole), around, cap)
                // "igi t3": the first words name a place of the same kind around the last ones' (the airport of its
                // terminal), so they only say which of those the last words mean: that one is wanted. Not when a place
                // of that kind has all the words ("humayun tomb" is Humayun's Tomb, not a tomb near the Humayun Museum)
                val kind = entries.kindCode(a.entry)
                val named = pool.named.any { place -> pool.byPlace[place]?.let { entries.kindCode(it.entry) } == kind }
                val container = if (named) null else around.byPlace.entries
                    .filter { (place, c) -> c.allTokens && c.quality >= ANCHOR_QUALITY && entries.kindCode(c.entry) == kind && place != placeOf[a.entry] }
                    .maxByOrNull { it.value.score }?.value
                for ((place, c) in around.byPlace) pool.offer(place, c)
                if (atEnd && container != null) {
                    pool.offer(placeOf[a.entry], Candidate(a.entry, maxOf(a.score, container.score + 1.0), true, a.quality, a.unmatched, a.showVariant))
                }
            }
        }
    }

    /**
     * [start], named by the first words, is a town or neighbourhood that says where the [rest] of the
     * query is, rather than the rest saying where to look for it: a city, unless [end] (the place the
     * last words name, if any) is a city too ("noida mcdonalds" is not Noida near a McDonald's; "sector
     * 18 noida" is Sector 18 of Noida); an area, unless [end] is a city or an area.
     */
    private fun townFirst(start: Candidate, end: Candidate?, rest: List<String>): Boolean {
        // "gk 1", "dlf phase 3": a short number after a place's name is part of the name (a PIN code is not)
        if (rest.all { TextNormalizer.isNumeric(it) && it.length < PIN_MIN_DIGITS }) return false
        val kind = entries.kindCode(start.entry)
        if (kind != cityCode && kind != areaCode) return false
        val endKind = end?.let { entries.kindCode(it.entry) } ?: return true
        return endKind != cityCode && (kind == cityCode || endKind != areaCode)
    }

    /**
     * The place named well by the last (or, with [atEnd] false, the first) one to three of
     * [tokens], and how many tokens name it; null when there is none or when that place also
     * carries the other words (the query is then its own name: "advant navis").
     */
    private fun findAnchor(tokens: List<String>, atEnd: Boolean, lastComplete: Boolean, near: LngLat?, pool: Pool): Pair<Candidate, Int>? {
        val n = tokens.size
        // "amstel s": a word just begun names no place yet ("… cp" does)
        if (atEnd && !lastComplete && tokens[n - 1].length < 2 && !TextNormalizer.isNumeric(tokens[n - 1])) return null
        for (len in minOf(MAX_ANCHOR_TOKENS, n - 1) downTo 1) {
            val where = if (atEnd) tokens.subList(n - len, n) else tokens.subList(0, len)
            // generic words ("station", or "statio" while typing it) and numbers alone name no place
            if (where.all { matches(it).generic } || where.all { TextNormalizer.isNumeric(it) }) continue
            if (findCategory(where)?.second == len) continue // "… mandir" is a category, not a place
            // "mall of india", "humayun ka makbara": words joined by "of" / "ka" are one name
            val first = if (atEnd) where[0] else tokens[len]
            val before = if (atEnd) tokens[n - len - 1] else where[len - 1]
            if (first in Lexicon.NAME_STOPWORDS || before in Lexicon.NAME_STOPWORDS) continue
            // "ambience mall gurgaon": a word saying what the place is belongs to the words before it, not to
            // "Gurgaon Central Mall" (but "… sector 18 noida" is a place: "sector" says no kind; nor does "pari",
            // which is only a typo away from "park")
            if (atEnd && len >= 2 && where[0] in Lexicon.KIND_WORDS) continue
            val found = Pool()
            textSearch(where, !atEnd || lastComplete, Pass(near, Only.ANCHOR), found, 8)
            // the best place these words name well; a city or an area ("Dwarka") before a station that once had its name
            val best = found.byPlace.values
                .filter { it.allTokens && it.quality >= ANCHOR_QUALITY && it.unmatched <= (if (len >= 2) 1 else 0) }
                .maxByOrNull { it.score + if (entries.kindCode(it.entry).let { k -> k == cityCode || k == areaCode }) LOCALITY_PREFERENCE else 0.0 }
                ?: continue
            if (placeOf[best.entry] in pool.named) continue
            return best to len
        }
        return null
    }

    /** Drops words that only say "near here" ("atm near me"), unless nothing else is left. */
    private fun withoutFiller(tokens: List<String>): List<String> {
        if (tokens.none { it in Lexicon.FILLER || it == "in" }) return tokens
        val kept = tokens.filterIndexed { i, t -> t !in Lexicon.FILLER && !(t == "in" && i > 0 && i < tokens.size - 1) }
        return kept.ifEmpty { tokens }
    }

    /**
     * The category named at the start or end of [tokens] (the longest such phrase): the category,
     * how many tokens it takes, and whether it is at the end. Category words are matched whole,
     * with one typo allowed from six letters ("hospitl").
     */
    private fun findCategory(tokens: List<String>): Triple<Lexicon.Category, Int, Boolean>? {
        if (tokens.isEmpty()) return null
        var best: Triple<Lexicon.Category, Int, Boolean>? = null
        for (c in Lexicon.CATEGORIES) for (phrase in c.phrases) {
            val len = phrase.size
            if (len > tokens.size || (best != null && len <= best.second)) continue
            if (phraseAt(tokens, tokens.size - len, phrase)) best = Triple(c, len, true)
            else if (len < tokens.size && phraseAt(tokens, 0, phrase)) best = Triple(c, len, false)
        }
        return best
    }

    private fun phraseAt(tokens: List<String>, from: Int, phrase: List<String>): Boolean {
        for ((i, w) in phrase.withIndex()) {
            val t = tokens[from + i]
            if (t == w) continue
            if (w.length < 6 || t.length < 6) return false
            val k = Fuzzy.maxEdits(minOf(t.length, w.length))
            if (!fuzzy.compare(t, w, k) || fuzzy.full > k) return false
        }
        return true
    }

    /** The entries of [c], computed once per category. */
    private fun membersOf(c: Lexicon.Category): IntArray = categoryMembers.getOrPut(c) {
        val out = IntList()
        val words = c.words
        if (words == null) {
            // places (main entries) of the kinds
            for (k in c.kinds.orEmpty()) {
                val code = entries.codeOf(k)
                if (code < 0) continue
                for (e in 0 until size) if (placeOf[e] == e && entries.kindCode(e) == code) out.add(e)
            }
        } else {
            val seen = HashSet<Int>()
            fun consider(e: Int) {
                val kind = entries.kind(e)
                val ok = if (c.kinds == null) kind !in Lexicon.NOT_IN_WORD_CATEGORY else kind in c.kinds
                if (ok && seen.add(e)) out.add(e)
            }
            for (w in words) {
                val id = find(vocab, w)
                if (id < 0) continue
                for (i in postStart[id] until postStart[id + 1]) {
                    val p = post[i]
                    if (p and EXTRA_FLAG != 0) continue
                    if (p and TAIL_FLAG != 0) {
                        val t = p and ID_MASK
                        for (k in tailStart[t] until tailStart[t + 1]) consider(tailEntries[k])
                    } else consider(p and ID_MASK)
                }
            }
        }
        out.toArray()
    }

    /** Marks the entries of [c] for a [Only.CATEGORY] pass. */
    private fun stampCategory(c: Lexicon.Category) {
        if (categoryBits.isEmpty()) categoryBits = LongArray((size + 63) ushr 6)
        stampedMembers?.forEach { categoryBits[it ushr 6] = 0L }
        val members = membersOf(c)
        for (e in members) categoryBits[e ushr 6] = categoryBits[e ushr 6] or (1L shl e)
        stampedMembers = members
    }

    private fun inCategory(e: Int): Boolean = categoryBits[e ushr 6] and (1L shl e) != 0L

    /** Every place of [c], scored by nearness to the pass's origin (then importance). */
    private fun scanCategory(c: Lexicon.Category, pass: Pass, pool: Pool, cap: Int) {
        val members = membersOf(c)
        if (members.isEmpty()) return
        val origin = pass.origin
        val heap = Heap(minOf(cap, members.size))
        for (e in members) {
            var s = (CATEGORY_MATCH + pass.adjust) * 1000.0 + entries.rank(e)
            if (origin != null) {
                val d = approxMetres(origin, entries.lon(e), entries.lat(e), pass.cosLat)
                if (d > pass.radiusM) continue
                s -= CATEGORY_WEIGHT * ln(1.0 + d / 1000.0)
            }
            heap.offer(e, s)
        }
        for (h in 0 until heap.n) {
            val e = heap.e[h]
            pool.offer(placeOf[e], Candidate(e, heap.s[h], allTokens = true, quality = 1.0, unmatched = 0, showVariant = false))
        }
    }

    // ------------------------------------------------------------------ query forms

    /** Scores [tokens] and the other forms of them (short forms spelt out, words split or joined) into [pool]. */
    private fun textSearch(tokens: List<String>, lastComplete: Boolean, pass: Pass, pool: Pool, cap: Int) {
        if (tokens.isEmpty()) return
        scoreTokens(tokens, lastComplete, pass, pool, cap)
        var forms = 0
        fun form(t: List<String>, complete: Boolean, penalty: Double, required: Int = 0) {
            if (forms++ < MAX_FORMS) scoreTokens(t.take(MAX_TOKENS), complete, pass.adjusted(-penalty), pool, cap, required)
        }
        val n = tokens.size
        for ((i, t) in tokens.withIndex()) {
            val isLast = i == n - 1
            Lexicon.ALIASES[t]?.forEach { phrase ->
                form(tokens.subList(0, i) + phrase + tokens.subList(i + 1, n), lastComplete || isLast, ALIAS_PENALTY)
            }
            splitWord(t, isLast && !lastComplete)?.let { parts ->
                // the parts of a word written as one are all required: "amster" + "d" is not anything with a "d…" word
                val partBits = ((1 shl parts.size) - 1) shl i
                form(tokens.subList(0, i) + parts + tokens.subList(i + 1, n), lastComplete, SPLIT_PENALTY, partBits and TOKEN_BITS)
            }
        }
        // "reliance smart" → smart bazaar: a phrase that stands for another (the last word may be the one being typed)
        for (i in 0 until n - 1) for (len in 2..minOf(Lexicon.MAX_ALIAS_WORDS, n - i)) {
            Lexicon.ALIAS_PHRASES[tokens.subList(i, i + len).joinToString(" ")]?.forEach { phrase ->
                form(tokens.subList(0, i) + phrase + tokens.subList(i + len, n), lastComplete || i + len == n, ALIAS_PENALTY)
            }
        }
        for (i in 0 until n - 1) {
            val joined = tokens[i] + tokens[i + 1]
            if (TextNormalizer.isNumeric(tokens[i]) || TextNormalizer.isNumeric(tokens[i + 1])) continue
            val typing = i + 1 == n - 1 && !lastComplete
            if (find(vocab, joined) >= 0 || (typing && joined.length >= 5 && hasPrefix(joined))) {
                form(tokens.subList(0, i) + joined + tokens.subList(i + 2, n), lastComplete, JOIN_PENALTY)
            }
        }
    }

    /**
     * Two (or three) index words that [token] is made of when written as one ("cyberhub" → cyber hub,
     * "selectcitywalk" → select citywalk, "mallofindia" → mall of india), or null. Only for words that
     * are rare or absent in the index; the most common split wins. The middle of three parts is at least
     * three letters or a joining word ("of"). The last part may be a prefix when the word is being typed.
     */
    private fun splitWord(token: String, typing: Boolean): List<String>? {
        if (token.length < 6 || !token.all { it in 'a'..'z' }) return null
        val own = find(vocab, token)
        if (own >= 0 && wordCount[own] >= SPLIT_MAX_POSTINGS) return null
        var best: List<String>? = null
        var bestDf = 0
        fun df(w: String): Int = find(vocab, w).let { if (it < 0) 0 else wordCount[it] }
        for (i in 3..token.length - (if (typing) 1 else 3)) {
            val a = token.substring(0, i)
            val dfA = df(a)
            if (dfA == 0) continue
            val b = token.substring(i)
            val dfB = df(b).let { if (it == 0 && typing && hasPrefix(b)) 1 else it }
            if (dfB > 0 && minOf(dfA, dfB) > bestDf) {
                best = listOf(a, b)
                bestDf = minOf(dfA, dfB)
            }
        }
        if (best != null) return best
        for (i in 3..token.length - 5) {
            val a = token.substring(0, i)
            if (df(a) == 0) continue
            for (j in i + 2..token.length - 3) {
                val b = token.substring(i, j)
                // "mallofindia": a short joining word ("of", "ka") between two words
                if (b.length < 3 && b !in Lexicon.NAME_STOPWORDS) continue
                val c = token.substring(j)
                if (df(b) > 0 && (df(c) > 0 || (typing && hasPrefix(c)))) return listOf(a, b, c)
            }
        }
        return null
    }

    private fun hasPrefix(p: String): Boolean {
        val i = lowerBound(vocab, p)
        return i < vocab.size && vocab[i].startsWith(p)
    }

    // ------------------------------------------------------------------ scoring

    /** One scoring pass over the entries [tokens] match; the best [cap] go to [pool]. */
    private fun scoreTokens(tokens: List<String>, lastComplete: Boolean, pass: Pass, pool: Pool, cap: Int, required: Int = 0) {
        val n = tokens.size
        if (n == 0) return
        ensureScratch()
        if (++generation == Int.MAX_VALUE) { stamp.fill(0); generation = 1 }
        val gen = generation
        touchedCount = 0
        var optionalMask = 0
        var stopWanted = false
        // with required tokens, the one with the fewest entries goes first and the others only refine what it found
        var first = -1
        if (required != 0) {
            var least = Long.MAX_VALUE
            for (i in tokens.indices) {
                if (required and (1 shl i) == 0) continue
                val v = volume(matches(tokens[i]), i == n - 1 && !lastComplete)
                if (v < least) { least = v; first = i }
            }
        }
        for (step in 0 until n) {
            val i = if (first < 0) step else if (step == 0) first else if (step <= first) step - 1 else step
            val t = tokens[i]
            val m = matches(t)
            if (m.generic) optionalMask = optionalMask or (1 shl i)
            if (m.kinds?.contains("stop") == true) stopWanted = true
            val isLast = i == n - 1 && !lastComplete
            val q = if (isLast) m.qLast else m.qInner
            val order = if (isLast) m.orderLast else m.orderInner
            val bit = 1 shl i
            val need = if (first >= 0 && i != first && required and bit != 0) 1 shl first else 0
            for (o in order) {
                val qWord = q[o]
                if (qWord <= 0f) break
                val w = m.words[o]
                for (pi in postStart[w] until postStart[w + 1]) {
                    val p = post[pi]
                    // words an entry only has as extras (expansions, compound parts, acronyms) count a bit less
                    val qv = if (p and EXTRA_FLAG != 0) qWord * EXTRA else qWord
                    if (p and TAIL_FLAG != 0) {
                        val tl = p and ID_MASK
                        for (k in tailStart[tl] until tailStart[tl + 1]) visit(tailEntries[k], qv, bit, gen, need)
                    } else {
                        val e = p and ID_MASK
                        visit(e, qv, bit, gen, need)
                        if (p and ACRONYM_FLAG != 0 && stamp[e] == gen && mask[e] and bit != 0) mask[e] = mask[e] or ACRONYM_BIT
                    }
                }
            }
        }
        if (touchedCount == 0) return
        // a word naming a kind of place ("station", "metro", "airport") matches entries of that kind
        for ((i, t) in tokens.withIndex()) {
            val kindsOfToken = matches(t).kinds ?: continue
            val bit = 1 shl i
            val named = BooleanArray(entries.kindCount) { entries.kindName(it) in kindsOfToken }
            for (k in 0 until touchedCount) {
                val e = touched[k]
                if (mask[e] and bit == 0 && named[entries.kindCode(e)]) {
                    mask[e] = mask[e] or bit or (bit shl KIND_SHIFT)
                    sum[e] += KIND_MATCH
                }
            }
        }
        val full = (1 shl n) - 1
        if (optionalMask == full) optionalMask = 0 // a query of only generic words: all required
        val requiredMask = full and optionalMask.inv()
        val minMatched = if (n <= 2) 1 else n - 1
        val qNorm = tokens.joinToString(" ")
        val qBytes = qNorm.toByteArray(Charsets.UTF_8)
        val qCompact = qNorm.replace(" ", "").toByteArray(Charsets.UTF_8)
        val qThe = "the $qNorm".toByteArray(Charsets.UTF_8)
        val q0 = if (qBytes.isEmpty()) 0.toByte() else qBytes[0]
        val origin = pass.origin
        val around = pass.radiusM < Double.POSITIVE_INFINITY

        val heap = Heap(minOf(touchedCount, cap))
        for (k in 0 until touchedCount) {
            val e = touched[k]
            val kind = entries.kindCode(e)
            when (pass.only) {
                Only.ALL -> {}
                Only.CATEGORY -> if (!inCategory(e)) continue
                Only.ANCHOR -> if (!anchorKind[kind]) continue
            }
            if (around && kind == cityCode) continue
            val m = mask[e] and TOKEN_BITS
            val kindMatched = (mask[e] ushr KIND_SHIFT) and TOKEN_BITS
            // a word matched the name's acronym ("gbu"): it stands for every word of the name
            val acronym = mask[e] and ACRONYM_BIT != 0
            val matched = Integer.bitCount(m)
            if (matched < minMatched) continue
            if (requiredMask != 0 && m and requiredMask == 0) continue
            if (m and required != required) continue
            var match = (sum[e] + 0.5f * Integer.bitCount(optionalMask and m.inv())) / n.toDouble()
            val nameMatched = Integer.bitCount(m and kindMatched.inv())
            // words that say what the place is ("Gurdwara", "Hospital", "Metro Station") need not be typed
            val isComplete = m == full && (acronym || nameMatched + descriptive[e] >= coreWords[e])
            // once the heap is full, an entry that cannot beat its worst even with the best bonus it could get is
            // skipped early: most of 600k addresses touched by "am…" never get to the name comparisons or the logarithm
            val rank = entries.rank(e)
            val floor = heap.floor()
            val bonusMax = when {
                entries.normFirstByte(e) == q0 || entries.hasCore(e) -> EQUAL_BONUS
                isComplete -> COMPLETE_BONUS
                entries.normFirstByte(e) == T_BYTE -> PREFIX_BONUS
                else -> 0.0
            }
            val best = (match + bonusMax + pass.adjust) * 1000.0 + rank * 2.0 + 1e-6
            if (best <= floor) continue
            var cost = 0.0
            if (origin != null) {
                val d = approxMetres(origin, entries.lon(e), entries.lat(e), pass.cosLat)
                if (d > pass.radiusM) continue
                cost = distanceCost(d, rank, pass.weight)
                if (best - cost <= floor) continue
            }
            val equal = entries.normMatches(e, qBytes, EntryTable.EQUAL) || entries.coreMatches(e, qBytes, EntryTable.EQUAL)
            val bonus = when {
                equal -> EQUAL_BONUS
                isComplete -> COMPLETE_BONUS
                entries.normMatches(e, qCompact, EntryTable.COMPACT) || entries.coreMatches(e, qCompact, EntryTable.COMPACT) -> COMPLETE_BONUS
                // "great india" begins "The Great India Place"
                entries.normMatches(e, qBytes, EntryTable.PREFIX) || entries.normMatches(e, qThe, EntryTable.PREFIX) -> PREFIX_BONUS
                else -> 0.0
            }
            if (pass.wholeName && (bonus < COMPLETE_BONUS || sum[e] < ANCHOR_QUALITY * n)) continue
            match += bonus
            if (isCrossScript(e)) match -= CROSS_SCRIPT_PENALTY // matched through another script's name: less certain
            // the query is the name ("yatharth hospital" of "Yatharth Hospital, Gautam Buddha Nagar") or its acronym
            val unmatchedWords = if (acronym || equal) 0 else coreWords[e] - nameMatched
            if (unmatchedWords > 0) match -= minOf(0.1, 0.02 * unmatchedWords)
            if (!stopWanted && kind == stopCode) match -= STOP_PENALTY // a bus stop named after a place is rarely what is meant
            match += pass.adjust
            heap.offer(e, match * 1000.0 + rank * 2.0 - cost)
        }
        for (h in 0 until heap.n) {
            val e = heap.e[h]
            val p = placeOf[e]
            // show the variant only when the main name itself did not match the same words
            val showVariant = e != p && !(stamp[p] == gen && mask[p] or mask[e] and TOKEN_BITS == mask[p] and TOKEN_BITS)
            val kindMatched = (mask[e] ushr KIND_SHIFT) and TOKEN_BITS
            val all = mask[e] and TOKEN_BITS == full && kindMatched == 0
            val unmatched = if (mask[e] and ACRONYM_BIT != 0) 0 else coreWords[e] - Integer.bitCount(mask[e] and TOKEN_BITS and kindMatched.inv())
            val quality = sum[e].toDouble() / n
            if (all && quality >= 1.0 && pass.only == Only.ALL && (entries.normMatches(e, qBytes, EntryTable.EQUAL) || entries.coreMatches(e, qBytes, EntryTable.EQUAL))) {
                pool.exact = true
            }
            pool.offer(p, Candidate(e, heap.s[h], all, quality, unmatched, showVariant))
        }
    }

    /** Number of entries the matches of a token reach (an estimate of the work of scoring it). */
    private fun volume(m: TokenMatches, last: Boolean): Long {
        val q = if (last) m.qLast else m.qInner
        var v = 0L
        for (o in m.words.indices) if (q[o] > 0f) v += wordCount[m.words[o]]
        return v
    }

    /**
     * Entry [e] has a posting for query word [bit] of quality [qv]: keeps the word's best quality in its sum.
     * With [need], only an entry that already has those words is updated.
     */
    private fun visit(e: Int, qv: Float, bit: Int, gen: Int, need: Int) {
        if (need != 0 && (stamp[e] != gen || mask[e] and need == 0)) return // lacks a required word found first
        if (stamp[e] != gen) {
            stamp[e] = gen; mask[e] = 0; sum[e] = 0f
            if (touchedCount == touched.size) touched = touched.copyOf(minOf(size, touched.size * 2))
            touched[touchedCount++] = e
        }
        val m = mask[e]
        if (m and bit == 0) {
            mask[e] = m or bit
            tokenBest[e] = qv
            sum[e] += qv
        } else if (qv > tokenBest[e]) {
            sum[e] += qv - tokenBest[e]
            tokenBest[e] = qv
        }
    }

    private fun ensureScratch() {
        if (stamp.size == size) return
        stamp = IntArray(size)
        mask = IntArray(size)
        sum = FloatArray(size)
        tokenBest = FloatArray(size)
        touched = IntArray(minOf(size, 4096))
    }

    private fun isCrossScript(e: Int): Boolean = crossScript[e ushr 6] and (1L shl e) != 0L

    /**
     * Score lost to distance: grows with the logarithm of the distance (1 km costs as much as the
     * next 2 km, then the next 4…), and important places (rank ≥ 40, up to half less at rank 100)
     * lose less: a city or a famous landmark is worth showing from further away than a shop.
     */
    private fun distanceCost(metres: Double, rank: Int, weight: Double): Double {
        val importance = 1.0 - 0.5 * ((rank - 40).coerceIn(0, 60) / 60.0)
        return weight * ln(1.0 + metres / 1000.0) * importance
    }

    /**
     * Best places of [pool], one per place and per same-name road or place mapped twice, best first.
     * A station named after the place beside it comes after that place unless [transitAsked].
     */
    private fun collapse(pool: Pool, near: LngLat?, limit: Int, transitAsked: Boolean): List<SearchHit> {
        val scores = HashMap<Int, Double>(pool.byPlace.size * 2)
        for ((p, c) in pool.byPlace) scores[p] = c.score
        if (!transitAsked) afterNamesakes(pool, scores)
        val order = pool.byPlace.entries.sortedByDescending { scores.getValue(it.key) }
        val out = ArrayList<SearchHit>(limit)
        val accepted = ArrayList<Int>(limit)
        for ((p, c) in order) {
            // pieces of one road (or a place mapped twice, or under two names) close together: keep the best
            if (accepted.any { a -> samePlace(a, p) }) continue
            accepted.add(p)
            val lon = entries.lon(p)
            val lat = entries.lat(p)
            val d = if (near != null) haversine(near.lon, near.lat, lon, lat) else Double.NaN
            out.add(
                SearchHit(
                    name = entries.name(p), kind = entries.kind(p), lon = lon, lat = lat, rank = entries.rank(p),
                    distanceM = d, matchedName = if (c.showVariant) entries.name(c.entry) else null,
                    region = entries.region(p), score = scores.getValue(p),
                ),
            )
            if (out.size >= limit) break
        }
        return out
    }

    /**
     * "aiims delhi" is the institute, not the metro station A.I.I.M.S. at its gate: a station or stop
     * that the query names and that lies within [NAMESAKE_M] of a hospital, campus, landmark, mall,
     * park, temple or airport the query names just as well (every word of the query and of that
     * place's name, no typos: not the "Sikandarpur Pond" beside Sikanderpur station) is named after
     * that place, and is listed right after it. [scores] are the places' scores, changed in place.
     */
    private fun afterNamesakes(pool: Pool, scores: HashMap<Int, Double>) {
        for ((s, c) in pool.byPlace) {
            if (!c.allTokens || entries.kindName(entries.kindCode(s)) !in TRANSIT_KINDS) continue
            val cosLat = cos(Math.toRadians(entries.lat(s)))
            var best = Double.NEGATIVE_INFINITY
            for ((p, d) in pool.byPlace) {
                if (d.score >= c.score || d.score <= best || !d.allTokens || d.unmatched > 0 || d.quality < NAMESAKE_QUALITY) continue
                if (entries.kindName(entries.kindCode(p)) !in NAMESAKE_KINDS) continue
                if (approxMetres(LngLat(entries.lon(s), entries.lat(s)), entries.lon(p), entries.lat(p), cosLat) > NAMESAKE_M) continue
                best = d.score
            }
            if (best > Double.NEGATIVE_INFINITY) scores[s] = best - 0.001
        }
    }

    /**
     * Two hits that are one place: the same kind, and the same name within [SAME_PLACE_M] (pieces of
     * one road, a station's platforms); or, within [SAME_SITE_M], the same name but for a ", Town"
     * qualifier ("Ambience Mall" and "Ambience Mall, Gurugram", 20 m apart: an outline and a point)
     * or one name the initials of the other ("JIIT" and "Jaypee Institute of Information Technology"),
     * or one a part of the other listed after it ("Logix Cyber Park Block B" after "Logix Cyber Park").
     * Branches of a chain further apart stay separate.
     */
    private fun samePlace(a: Int, p: Int): Boolean {
        if (entries.kindCode(a) != entries.kindCode(p)) return false
        val d = approxMetres(LngLat(entries.lon(a), entries.lat(a)), entries.lon(p), entries.lat(p), cos(Math.toRadians(entries.lat(a))))
        if (d >= SAME_PLACE_M) return false
        if (entries.sameNorm(a, p)) return true
        if (d >= SAME_SITE_M) return false
        val ca = entries.coreString(a)
        val cp = entries.coreString(p)
        if (ca == cp || isInitialsOf(ca, cp) || isInitialsOf(cp, ca)) return true
        // a part of the place listed before it ("Logix Cyber Park Block B" under "Logix Cyber Park")
        val na = entries.normString(a)
        val np = entries.normString(p)
        return np.length > na.length + 1 && np[na.length] == ' ' && np.startsWith(na)
    }

    /** [short] is one word, the initials of [long]'s words (with or without "of", "the"…): "jiit", "jioit". */
    private fun isInitialsOf(short: String, long: String): Boolean {
        if (short.length < 3 || ' ' in short) return false
        val words = long.split(' ').filter { it.isNotEmpty() && !TextNormalizer.isNumeric(it) }
        if (words.size != short.length && words.count { it !in Lexicon.NAME_STOPWORDS } != short.length) return false
        return words.joinToString("") { it.take(1) } == short ||
            words.filter { it !in Lexicon.NAME_STOPWORDS }.joinToString("") { it.take(1) } == short
    }

    /** The [capacity] best (entry, score) pairs offered: a min-heap on score. */
    private class Heap(capacity: Int) {
        val e = IntArray(capacity)
        val s = DoubleArray(capacity)
        var n = 0

        /** The score an entry must beat to get in (the worst kept, once full). */
        fun floor(): Double = when {
            e.isEmpty() -> Double.POSITIVE_INFINITY
            n < e.size -> Double.NEGATIVE_INFINITY
            else -> s[0]
        }

        fun offer(entry: Int, score: Double) {
            if (e.isEmpty()) return
            if (n < e.size) {
                e[n] = entry; s[n] = score
                siftUp(n++)
            } else if (score > s[0]) {
                e[0] = entry; s[0] = score
                siftDown(0)
            }
        }

        private fun siftUp(i0: Int) {
            var i = i0
            while (i > 0) {
                val p = (i - 1) / 2
                if (s[p] <= s[i]) break
                swap(p, i); i = p
            }
        }

        private fun siftDown(i0: Int) {
            var i = i0
            while (true) {
                val l = 2 * i + 1
                if (l >= n) break
                var c = l
                if (l + 1 < n && s[l + 1] < s[l]) c = l + 1
                if (s[i] <= s[c]) break
                swap(i, c); i = c
            }
        }

        private fun swap(a: Int, b: Int) {
            val te = e[a]; e[a] = e[b]; e[b] = te
            val ts = s[a]; s[a] = s[b]; s[b] = ts
        }
    }

    // ------------------------------------------------------------------ token matching

    private fun matches(token: String): TokenMatches = cache.getOrPut(token) { computeMatches(token) }

    private fun computeMatches(token: String): TokenMatches {
        if (++wordGeneration == Int.MAX_VALUE) { wordStamp.fill(0); wordGeneration = 1 }
        val wg = wordGeneration
        val list = ArrayList<Int>()
        fun offer(w: Int, last: Float, inner: Float) {
            if (wordStamp[w] != wg) {
                wordStamp[w] = wg; wordQLast[w] = 0f; wordQInner[w] = 0f; list.add(w)
            }
            if (last > wordQLast[w]) wordQLast[w] = last
            if (inner > wordQInner[w]) wordQInner[w] = inner
        }
        val numeric = TextNormalizer.isNumeric(token)
        val alternatives = ArrayList<Pair<String, Float>>()
        alternatives.add(token to 1f)
        Lexicon.EXPANSIONS[token]?.forEach { alternatives.add(it to EXPANSION) }
        Lexicon.SYNONYMS[token]?.forEach { alternatives.add(it to EXPANSION) }
        for ((alt, f) in alternatives) {
            find(vocab, alt).let { if (it >= 0) offer(it, f, f) }
            if (alt.length < 2 && alt == token && alternatives.size > 1) continue // "n", "s": expansions only
            if (alt.length < 2 && alt != token) continue // "1" → "i": the whole word only
            val lo = lowerBound(vocab, alt)
            var w = lo
            while (w < vocab.size && vocab[w].startsWith(alt)) {
                if (vocab[w].length > alt.length) {
                    val ratio = alt.length.toFloat() / vocab[w].length
                    offer(w, (PREFIX_LAST + PREFIX_SPAN * ratio) * f, if (numeric) 0f else (PREFIX_INNER + PREFIX_SPAN * ratio) * f)
                }
                w++
            }
        }
        if (!numeric) {
            val k = Fuzzy.maxEdits(token.length)
            if (k > 0) typoScan(token, k, wg, ::offer)
            val sk = TextNormalizer.skeleton(token)
            if (sk != null) skeletonMatches(sk, ::offer)
        }
        val words = list.toIntArray()
        val qLast = FloatArray(words.size) { wordQLast[words[it]] }
        val qInner = FloatArray(words.size) { wordQInner[words[it]] }
        val orderLast = words.indices.sortedByDescending { qLast[it] }.toIntArray()
        val orderInner = words.indices.sortedByDescending { qInner[it] }.toIntArray()
        return TokenMatches(words, qLast, qInner, orderLast, orderInner, isGeneric(token), kindsNamedBy(token))
    }

    private fun kindsNamedBy(token: String): Set<String>? {
        Lexicon.KIND_WORDS[token]?.let { return it }
        Lexicon.EXPANSIONS[token]?.firstNotNullOfOrNull { Lexicon.KIND_WORDS[it] }?.let { return it }
        val k = Fuzzy.maxEdits(token.length)
        if (k == 0) return null
        return Lexicon.KIND_WORDS.entries.firstOrNull { (w, _) -> w.length >= 4 && fuzzy.compare(token, w, k) && fuzzy.full <= k }?.value
    }

    private inline fun typoScan(token: String, k: Int, wg: Int, offer: (Int, Float, Float) -> Unit) {
        val la = token.length
        val tMask = Fuzzy.letterMask(token)
        // one wrong letter in a long word says less than in a short one: "akshardam" is nearly "akshardham"
        val q1 = TYPO1 + TYPO_LONG * ((la - 5).coerceIn(0, 5) / 5f)
        val q2 = TYPO2 + TYPO_LONG * ((la - 8).coerceIn(0, 6) / 6f)
        for (w in vocab.indices) {
            val word = vocab[w]
            val lw = word.length
            if (lw < la - k) continue
            if (Integer.bitCount(tMask and vocabMask[w].inv()) > k) continue
            if (wordStamp[w] == wg && wordQInner[w] >= TYPO1) continue // already an exact/prefix match
            if (word[0].isDigit()) continue
            if (!fuzzy.compare(token, word, k)) continue
            if (fuzzy.full <= k && lw <= la + k) {
                val q = if (fuzzy.full <= 1) q1 else q2
                offer(w, q, q)
            } else if (fuzzy.prefix <= k && lw > la) {
                if (fuzzy.prefix <= 1) offer(w, TYPO_PREFIX1, TYPO_PREFIX1 - 0.1f) else offer(w, TYPO_PREFIX2, TYPO_PREFIX2 - 0.07f)
            }
        }
    }

    private inline fun skeletonMatches(sk: String, offer: (Int, Float, Float) -> Unit) {
        find(skels, sk).let { s -> if (s >= 0) for (w in skelWords[s]) offer(w, PHONETIC, PHONETIC) }
        if (sk.length >= 3) {
            var s = lowerBound(skels, sk)
            while (s < skels.size && skels[s].startsWith(sk)) {
                if (skels[s].length > sk.length) for (w in skelWords[s]) offer(w, PHONETIC_PREFIX, PHONETIC_PREFIX - 0.15f)
                s++
            }
        }
        if (sk.length >= 4) {
            val la = sk.length
            val m = Fuzzy.letterMask(sk)
            for (s in skels.indices) {
                val sw = skels[s]
                if (sw.length < la - 1 || Integer.bitCount(m and skelMask[s].inv()) > 1) continue
                if (!fuzzy.compare(sk, sw, 1)) continue
                if (fuzzy.full <= 1 && sw.length <= la + 1) {
                    for (w in skelWords[s]) offer(w, PHONETIC_TYPO, PHONETIC_TYPO)
                } else if (fuzzy.prefix <= 1 && sw.length > la) {
                    for (w in skelWords[s]) offer(w, PHONETIC_TYPO - 0.05f, PHONETIC_TYPO - 0.15f)
                }
            }
        }
    }

    private fun isGeneric(token: String): Boolean {
        if (token in Lexicon.GENERIC) return true
        if (Lexicon.EXPANSIONS[token]?.any { it in Lexicon.GENERIC } == true) return true
        val k = Fuzzy.maxEdits(token.length)
        if (k == 0) return false
        return Lexicon.GENERIC.any { g -> g.length >= 5 && fuzzy.compare(token, g, k) && fuzzy.full <= k }
    }

    /**
     * Collects entries and builds the index. Entries sharing region, kind and
     * coordinates form one place; the first one added is its main name (the
     * pack builder writes the main name before its variants).
     *
     * Each entry is normalized and split into words as it is added, so a pack
     * streams through without its names being held as Strings. [build] is
     * meant to be called once.
     */
    class Builder(private val translit: Transliterator = Transliterator.default) {
        private val entries = EntryTable.Builder()
        private val coreWords = ByteChunks()
        private val descriptive = ByteChunks()

        /** Bits: the name is in Latin script. */
        private var latinBits = LongArray(16)
        private val vocabList = ArrayList<String>()

        /** Open addressing: vocabulary ids by the hash of their word ([vocabHashes], String.hashCode), -1 for an empty slot. */
        private var vocabSlots = IntArray(1 shl 12).also { it.fill(-1) }
        private var vocabHashes = IntArray(1024)
        private var wordCount = IntArray(1024)

        /** Words of entry e not covered by its shared tail: ownWords[ownStart[e] until ownStart[e + 1]], [EXTRA_FLAG] on extras. */
        private val ownWords = IntChunks()
        private val ownStart = IntChunks()

        /** Words of each shared tail, [EXTRA_FLAG] on extras; computed when an entry is first indexed under it. */
        private val tailWords = ArrayList<IntArray?>()
        private val normalizeTail: (String) -> String = { TextNormalizer.normalize(it, translit) }

        val size: Int get() = entries.size

        /**
         * Adds an entry. [name] may be a buffer the caller reuses (a row read by [JsonReader]): it is
         * read during the call only, and most addresses ("2, Linnaeusstraat, Amsterdam") are added
         * from it without any String being made ([addAddress]).
         */
        fun add(name: CharSequence, kind: String, lon: Double, lat: Double, rank: Int, latin: String? = null, region: String? = null): Builder {
            if (plainAddresses && kind == ADDRESS_KIND && (latin == null || latin.isBlank()) && addAddress(name, kind, lon, lat, rank, region)) return this
            return addName(name.toString(), kind, lon, lat, rank, latin, region)
        }

        /** Whether plain addresses take [addAddress] (tests turn it off to compare with the general path). */
        internal var plainAddresses = true

        /** Scratch: the name being added, and a normalized form. */
        private var chars = CharArray(256)
        private var normChars = CharArray(512)

        /**
         * [addName] for a plain address: ASCII, a ", " tail with words, no brackets, apostrophes or
         * Latin form. It stores and indexes what [addName] would (same bytes, same words in the
         * same order) from the characters of [name]. Returns false, having added nothing, when the
         * name is not such an address (its tail may have been registered: [addName] finds it).
         */
        private fun addAddress(name: CharSequence, kind: String, lon: Double, lat: Double, rank: Int, region: String?): Boolean {
            val n = name.length
            if (n == 0 || n > EntryTable.MAX_NAME) return false
            val c: CharArray
            if (name is TextBuffer) {
                c = name.chars
            } else {
                if (n > chars.size) chars = CharArray(maxOf(n, chars.size * 2))
                c = chars
                if (name is String) name.toCharArray(c, 0, 0, n) else for (i in 0 until n) c[i] = name[i]
            }
            var blank = true
            var cut = -1
            for (i in 0 until n) {
                val ch = c[i]
                if (ch.code >= 0x80 || ch == '(' || ch == '[' || ch == '\'') return false
                if (blank && !ch.isWhitespace()) blank = false
                if (cut < 0 && ch == ',' && i + 1 < n && c[i + 1] == ' ') cut = i
            }
            if (blank || cut <= 0 || cut + 2 >= n) return false
            val tail = entries.tail(c, cut + 2, n, normalizeTail)
            if (entries.tailNorm(tail).isEmpty()) return false
            if (cut * 2 > normChars.size) normChars = CharArray(maxOf(cut * 2, normChars.size * 2))
            val normLen = TextNormalizer.normalizeAscii(c, cut, normChars)
            val e = entries.addAscii(c, cut, normChars, normLen, tail, kind, lon, lat, rank, region)
            started(e, true)
            addGrouped(e, tail, normChars, normLen, null, null, kind, rank, null)
            ownStart[e + 1] = ownWords.size
            return true
        }

        /** Entry [e] is added: its script ([latin]); its words start here. */
        private fun started(e: Int, latin: Boolean) {
            if ((e ushr 6) >= latinBits.size) latinBits = latinBits.copyOf(latinBits.size * 2)
            if (latin) latinBits[e ushr 6] = latinBits[e ushr 6] or (1L shl e)
            ownStart[e] = ownWords.size
        }

        private fun addName(name: String, kind: String, lon: Double, lat: Double, rank: Int, latin: String?, region: String?): Builder {
            if (name.isBlank()) return this
            val full = if (name.length > EntryTable.MAX_NAME) name.substring(0, EntryTable.MAX_NAME) else name
            val ascii = TextNormalizer.isAscii(full)
            // "2, Linnaeusstraat, Amsterdam": the part after the first ", " is stored (and its words indexed) once for all entries
            var head = full
            var tail = -1
            val cut = full.indexOf(", ")
            if (cut > 0 && cut + 2 < full.length) {
                head = full.substring(0, cut)
                tail = entries.tail(full, cut + 2, normalizeTail)
            }
            // the whole normalized name; null for a grouped name that needs no more than its parts
            val norm: String?
            var normHead: String
            var grouped = false
            if (tail >= 0 && ascii) {
                // ASCII text normalizes piece by piece: ", " is a word break, so the name's form is the
                // head's and the tail's joined by a space (either may be empty), and the tail's is known.
                // With a tail of any words that is the grouped case below, its head part being the head's form.
                val nh = TextNormalizer.normalize(head, translit)
                val tn = entries.tailNorm(tail)
                normHead = nh
                grouped = tn.isNotEmpty()
                // the whole form is compared with the bracket-free form and the Latin form, when there are such
                val whole = !grouped || '(' in full || '[' in full || latin?.isNotBlank() == true
                norm = if (!whole) null else if (tn.isEmpty()) nh else if (nh.isEmpty()) tn else "$nh $tn"
            } else {
                norm = TextNormalizer.normalize(full, translit)
                normHead = norm
                if (tail >= 0) {
                    val tn = entries.tailNorm(tail)
                    if (tn.isNotEmpty() && norm.endsWith(tn)) {
                        val rest = norm.length - tn.length
                        if (rest == 0) {
                            normHead = ""; grouped = true
                        } else if (rest >= 2 && norm[rest - 1] == ' ') {
                            normHead = norm.substring(0, rest - 1); grouped = true
                        }
                    }
                }
            }
            // the name a query may equal (bracketed parts and a ", " qualifier left out), and the one whose words
            // a query should cover (bracketed parts left out: "dlf mall" is not all of "Fabindia, DLF Mall of India")
            val core = coreName(full, norm, kind)
            val counted = norm?.let { withoutBrackets(full, it) }
            val e = entries.add(head, tail, normHead, grouped, kind, lon, lat, rank, region, core.takeIf { it != norm })
            // Words are handled by vocabulary id from here on: what a word adds (its extras, whether it is
            // a stopword, which kinds it names) is worked out once per distinct word, not once per entry.
            started(e, ascii || isLatin(full))
            // "Humayun's Tomb", "Haldiram's": the words without the possessive as well ("humayun tomb")
            val other = withoutPossessive(full)?.let { if (latin.isNullOrBlank()) it else "$latin $it" } ?: latin
            if (grouped) {
                val len = toChars(normHead)
                addGrouped(e, tail, normChars, len, norm, counted, kind, rank, other)
            } else {
                addWords(e, norm!!, counted!!, kind, rank, other)
            }
            if (kind != ADDRESS_KIND && " / " in full) coreOfAlternatives(e, full, kind)
            ownStart[e + 1] = ownWords.size
            return this
        }

        /**
         * "Fortis Memorial Research Institute / Fortis Vivekanand Hospital": names joined by " / " are
         * alternatives (two names of one place, or one name in two languages), so a query covers the
         * name when it covers one of them; the shortest one decides how many words that takes.
         */
        private fun coreOfAlternatives(e: Int, full: String, kind: String) {
            var bestOwn = Int.MAX_VALUE
            var bestNaming = 0
            for (part in full.split(" / ")) {
                val words = TextNormalizer.tokens(TextNormalizer.normalize(part.replace(BRACKETS, " "), translit))
                    .toSet().filter { it !in Lexicon.NAME_STOPWORDS }
                if (words.isEmpty()) continue
                val naming = words.count { namesKind(it, kind) }
                if (words.size - naming < bestOwn - bestNaming) {
                    bestOwn = words.size
                    bestNaming = naming
                }
            }
            if (bestOwn < coreWords[e]) setCore(e, kind, bestOwn, bestNaming)
        }

        /** The words of an entry without a shared tail (or not grouped under it). */
        private fun addWords(e: Int, norm: String, core: String, kind: String, rank: Int, latin: String?) {
            val nw = wordIdsOf(normChars, toChars(norm))
            if (core == norm) {
                // the core words are the name's words: distinct ones, stopwords left out
                var own = 0
                var naming = 0
                for (i in 0 until nw) {
                    val id = wordIds[i]
                    if (indexOf(wordIds, i, id) >= 0) continue
                    val info = info(id)
                    if (info.stop) continue
                    own++
                    if (info.kinds?.contains(kind) == true) naming++
                }
                setCore(e, kind, own, naming)
            } else {
                coreFromText(e, core, kind)
            }
            // the entry's words in order, each once: its own words first, then the extras
            tmpSize = 0
            for (i in 0 until nw) tmpAdd(wordIds[i])
            val primary = tmpSize
            for (i in 0 until nw) for (x in info(wordIds[i]).extras) tmpAdd(x)
            addDerived(nw, NO_WORDS, norm, rank, latin)
            for (j in 0 until tmpSize) {
                val id = tmp[j]
                wordCount[id]++
                ownWords.add(id or (if (j >= primary) EXTRA_FLAG else 0) or acronymFlag(id))
            }
        }

        /**
         * The words of an entry grouped under shared tail [tail] ("2, Linnaeusstraat, Amsterdam"): its
         * head's words then the tail's. The tail's words and their extras are posted for the tail
         * ([tailWordsOf]) and counted per entry in [build] (from [TailInfo.uses]), so only the head's
         * words are worked through here. The result is the same as treating the whole name's words.
         * [norm] and [core] are null when the name has neither brackets nor a Latin form. The head's
         * normalized form is [normHead] until [normLen].
         */
        private fun addGrouped(e: Int, tail: Int, normHead: CharArray, normLen: Int, norm: String?, core: String?, kind: String, rank: Int, latin: String?) {
            val t = tailInfo(tail)
            val covered = tailWordsOf(tail)
            t.uses++
            val nh = wordIdsOf(normHead, normLen)
            if (core == norm) {
                // distinct core words without stopwords: the tail's, and the head's that the tail lacks
                var own = t.own.size
                var naming = tailNaming(t, kind)
                for (i in 0 until nh) {
                    val id = wordIds[i]
                    if (indexOf(wordIds, i, id) >= 0 || indexOf(t.ids, t.ids.size, id) >= 0) continue
                    val info = info(id)
                    if (info.stop) continue
                    own++
                    if (info.kinds?.contains(kind) == true) naming++
                }
                setCore(e, kind, own, naming)
            } else {
                coreFromText(e, core!!, kind)
            }
            tmpSize = 0
            for (i in 0 until nh) tmpAdd(wordIds[i])
            val primary = tmpSize
            for (i in 0 until nh) for (x in info(wordIds[i]).extras) tmpAdd(x)
            addDerived(nh, t.ids, norm.orEmpty(), rank, latin)
            for (j in 0 until tmpSize) {
                val id = tmp[j]
                val c = coveredAt(covered, id)
                if (c >= 0) {
                    // counted with the tail; posted for the tail unless it is a name word here and only an extra there
                    if (j < primary && covered[c] and EXTRA_FLAG != 0) ownWords.add(id)
                    continue
                }
                wordCount[id]++
                ownWords.add(id or (if (j >= primary) EXTRA_FLAG else 0) or acronymFlag(id))
            }
        }

        private fun setCore(e: Int, kind: String, own: Int, naming: Int) {
            coreWords[e] = maxOf(1, own).coerceAtMost(Byte.MAX_VALUE.toInt()).toByte()
            if (kind != "road") descriptive[e] = minOf(own - 1, naming).coerceIn(0, Byte.MAX_VALUE.toInt()).toByte()
        }

        /** [setCore] from the name without its bracketed parts. */
        private fun coreFromText(e: Int, core: String, kind: String) {
            val own = TextNormalizer.tokens(core).toSet().filter { it !in Lexicon.NAME_STOPWORDS }
            setCore(e, kind, own.size, own.count { namesKind(it, kind) })
        }

        /**
         * Initials of an important name, runs of single letters, and the Latin form's words, after the
         * name's own. The name's words are the [headCount] first of [wordIds] then [tail] (a grouped
         * name's tail word ids, else none).
         */
        private fun addDerived(headCount: Int, tail: IntArray, norm: String, rank: Int, latin: String?) {
            acronymCount = 0
            if (headCount + tail.size >= 2 && rank >= ACRONYM_MIN_RANK_LONG) {
                // "Jaypee Institute of Information Technology" → jiit (and jioit); "Bank of Baroda" → bb, bob
                addAcronym(headCount, tail, withTail = true, withStopwords = false, rank)
                addAcronym(headCount, tail, withTail = true, withStopwords = true, rank)
                // "Amity University, Noida": the name before the ", " as well
                if (tail.isNotEmpty() && headCount >= 2) addAcronym(headCount, tail, withTail = false, withStopwords = false, rank)
            }
            addLetterRuns(headCount, tail)
            latin?.takeIf { it.isNotBlank() }?.let { lat ->
                val ln = TextNormalizer.normalize(lat, translit)
                if (ln != norm) {
                    for (w in TextNormalizer.tokens(ln)) {
                        val id = vocabId(w)
                        tmpAdd(id)
                        for (x in info(id).extras) tmpAdd(x)
                    }
                }
            }
        }

        /** Ids of the acronyms [addDerived] gave the entry being added ([ACRONYM_FLAG] on their postings). */
        private var acronymIds = IntArray(4)
        private var acronymCount = 0

        private fun acronymFlag(id: Int): Int = if (indexOf(acronymIds, acronymCount, id) >= 0) ACRONYM_FLAG else 0

        /** Scratch: the initials [addAcronym] puts together. */
        private var initials = CharArray(32)

        /**
         * The initials of the name's words (the [headCount] first of [wordIds], then [tail] when [withTail];
         * numbers left out, and stopwords unless [withStopwords]) as an extra word of the entry, when there
         * are two such words or more and the initials are not one of its words already: two letters from
         * [ACRONYM_MIN_RANK], three or more from [ACRONYM_MIN_RANK_LONG].
         */
        private fun addAcronym(headCount: Int, tail: IntArray, withTail: Boolean, withStopwords: Boolean, rank: Int) {
            val total = headCount + if (withTail) tail.size else 0
            if (total > initials.size) initials = CharArray(maxOf(total, initials.size * 2))
            var words = 0
            var len = 0
            for (i in 0 until total) {
                val w = vocabList[if (i < headCount) wordIds[i] else tail[i - headCount]]
                if (TextNormalizer.isNumeric(w) || (!withStopwords && w in Lexicon.NAME_STOPWORDS)) continue
                words++
                if (w.isNotEmpty()) initials[len++] = w[0]
            }
            if (words < 2) return
            if (len < (if (rank >= ACRONYM_MIN_RANK) 2 else 3)) return
            val id = vocabId(initials, 0, len)
            if (indexOf(tmp, tmpSize, id) >= 0) return
            tmpAdd(id)
            // two letters stand for too many names to be one's whole name ("cp", "gk": lexicon.tsv aliases)
            if (len < 3) return
            if (acronymCount == acronymIds.size) acronymIds = acronymIds.copyOf(acronymCount * 2)
            acronymIds[acronymCount++] = id
        }

        /** The position of word [id] in a tail's words, or -1. */
        private fun coveredAt(tailWords: IntArray, id: Int): Int {
            for (i in tailWords.indices) if (tailWords[i] and ID_MASK == id) return i
            return -1
        }

        /** What a vocabulary word brings to every entry that has it. */
        private class WordInfo(val extras: IntArray, val stop: Boolean, val kinds: Set<String>?)

        /** By vocabulary id, filled when a word is first met in an entry's name. */
        private val infos = ArrayList<WordInfo?>()

        /** What a shared tail brings to every entry grouped under it, filled when the first one is. */
        private class TailInfo(
            val words: List<String>,
            val ids: IntArray,
            /** Distinct word ids without stopwords. */
            val own: IntArray,
        ) {
            /** Entries grouped under the tail: each counts the tail's words once ([build]). */
            var uses = 0

            /** How many of [own] name the kind [namingKind] (entries of a tail mostly share their kind). */
            var namingKind: String? = null
            var namingCount = 0
        }

        private val tailInfos = ArrayList<TailInfo?>()

        private fun tailInfo(t: Int): TailInfo {
            while (tailInfos.size <= t) tailInfos.add(null)
            tailInfos[t]?.let { return it }
            val words = TextNormalizer.tokens(entries.tailNorm(t))
            val ids = IntArray(words.size) { vocabId(words[it]) }
            val own = ids.filterIndexed { i, id -> indexOf(ids, i, id) < 0 && !info(id).stop }.toIntArray()
            val info = TailInfo(words, ids, own)
            tailInfos[t] = info
            return info
        }

        private fun tailNaming(t: TailInfo, kind: String): Int {
            if (kind != t.namingKind) {
                t.namingKind = kind
                t.namingCount = t.own.count { info(it).kinds?.contains(kind) == true }
            }
            return t.namingCount
        }

        /** Scratch while an entry is added: its words' ids, and the ids it is indexed under (each once, in order). */
        private var wordIds = IntArray(16)
        private var tmp = IntArray(32)
        private var tmpSize = 0

        private fun tmpAdd(id: Int) {
            if (indexOf(tmp, tmpSize, id) >= 0) return
            if (tmpSize == tmp.size) tmp = tmp.copyOf(tmpSize * 2)
            tmp[tmpSize++] = id
        }

        private fun info(id: Int): WordInfo {
            while (infos.size <= id) infos.add(null)
            infos[id]?.let { return it }
            val w = vocabList[id]
            val extras = LinkedHashSet<String>()
            addExtras(w, extras)
            val kinds = HashSet<String>()
            Lexicon.KIND_WORDS[w]?.let(kinds::addAll)
            Lexicon.SYNONYMS[w]?.forEach { s -> Lexicon.KIND_WORDS[s]?.let(kinds::addAll) }
            val info = WordInfo(
                IntArray(extras.size).also { a -> extras.forEachIndexed { i, x -> a[i] = vocabId(x) } },
                w in Lexicon.NAME_STOPWORDS,
                kinds.ifEmpty { null },
            )
            while (infos.size <= id) infos.add(null)
            infos[id] = info
            return info
        }

        private fun vocabId(w: String): Int = vocabId(w.hashCode(), w.length, { w[it] }, { w })

        /** The id of the word [c] from [from] until [to]; a String is made only for a new word. */
        private fun vocabId(c: CharArray, from: Int, to: Int): Int {
            var h = 0
            for (i in from until to) h = 31 * h + c[i].code
            return vocabId(h, to - from, { c[from + it] }, { String(c, from, to - from) })
        }

        /** [hash] is String.hashCode of the word, [len] its length, [at] its characters. */
        private inline fun vocabId(hash: Int, len: Int, at: (Int) -> Char, word: () -> String): Int {
            var mask = vocabSlots.size - 1
            var s = spread(hash) and mask
            while (true) {
                val id = vocabSlots[s]
                if (id < 0) break
                if (vocabHashes[id] == hash) {
                    val v = vocabList[id]
                    if (v.length == len && sameChars(v, at)) return id
                }
                s = (s + 1) and mask
            }
            val id = vocabList.size
            vocabList.add(word())
            if (vocabList.size > wordCount.size) wordCount = wordCount.copyOf(wordCount.size * 2)
            if (id == vocabHashes.size) vocabHashes = vocabHashes.copyOf(id * 2)
            vocabHashes[id] = hash
            vocabSlots[s] = id
            if (vocabList.size * 2 > vocabSlots.size) {
                // keep the table at most half full
                vocabSlots = IntArray(vocabSlots.size * 2).also { it.fill(-1) }
                mask = vocabSlots.size - 1
                for (v in 0 until vocabList.size) {
                    var p = spread(vocabHashes[v]) and mask
                    while (vocabSlots[p] >= 0) p = (p + 1) and mask
                    vocabSlots[p] = v
                }
            }
            return id
        }

        private fun spread(h: Int): Int = (h * -0x61c88647) xor (h ushr 16)

        private inline fun sameChars(v: String, at: (Int) -> Char): Boolean {
            for (i in v.indices) if (v[i] != at(i)) return false
            return true
        }

        /** [s] copied to [normChars]; returns its length. */
        private fun toChars(s: String): Int {
            if (s.length > normChars.size) normChars = CharArray(maxOf(s.length, normChars.size * 2))
            s.toCharArray(normChars, 0, 0, s.length)
            return s.length
        }

        /**
         * The ids of the words of the normalized text [c] until [len] (split at each space, as
         * [TextNormalizer.tokens] does) put in [wordIds]; returns how many.
         */
        private fun wordIdsOf(c: CharArray, len: Int): Int {
            if (len == 0) return 0
            var n = 0
            var from = 0
            for (i in 0..len) {
                if (i < len && c[i] != ' ') continue
                if (n == wordIds.size) wordIds = wordIds.copyOf(n * 2)
                wordIds[n++] = vocabId(c, from, i)
                from = i + 1
            }
            return n
        }

        private fun tailWordsOf(t: Int): IntArray {
            while (tailWords.size <= t) tailWords.add(null)
            tailWords[t]?.let { return it }
            val words = TextNormalizer.tokens(entries.tailNorm(t))
            val set = LinkedHashSet(words)
            val primary = set.size
            for (w in words) addExtras(w, set)
            var j = 0
            val out = IntArray(set.size)
            for (w in set) {
                out[j] = vocabId(w) or (if (j >= primary) EXTRA_FLAG else 0)
                j++
            }
            tailWords[t] = out
            return out
        }

        /**
         * Reads a pack search index: {"v":1-3,"region":..,"items":[[name,kind,lon,lat,rank(,latin)(,details)],...]};
         * v3 details are read by the app, not here.
         * [region] overrides the file's own "region" value.
         */
        fun addJson(reader: Reader, region: String? = null): Builder {
            val json = JsonReader(reader)
            var fileRegion: String? = null
            val start = size
            json.beginObject()
            while (json.hasNext()) {
                when (json.nextName()) {
                    "region" -> fileRegion = if (json.peekKind() == JsonReader.Kind.STRING) json.nextString() else { json.skipValue(); null }
                    "items" -> {
                        json.beginArray()
                        while (json.hasNext()) readItem(json)
                        json.endArray()
                    }
                    else -> json.skipValue()
                }
            }
            json.endObject()
            val r = region ?: fileRegion?.takeIf { it.isNotEmpty() }
            if (r != null) entries.setMissingRegion(start, r)
            return this
        }

        fun addJson(text: String, region: String? = null): Builder = addJson(StringReader(text), region)

        /** The name of the row being read, and the kind of the previous row. */
        private val rowName = TextBuffer()
        private var rowKind = ""

        /** One item, streamed: no list, boxed number or name String per item. */
        private fun readItem(json: JsonReader) {
            if (json.peekKind() != JsonReader.Kind.ARRAY) { json.skipValue(); return }
            json.beginArray()
            var hasName = false
            var kind = ""
            var lon = 0.0
            var lat = 0.0
            var hasLon = false
            var hasLat = false
            var rank = 0
            var latin: String? = null
            var i = 0
            while (json.hasNext()) {
                val k = json.peekKind()
                when {
                    i == 0 && k == JsonReader.Kind.STRING -> { json.nextString(rowName); hasName = true }
                    i == 1 && k == JsonReader.Kind.STRING -> { kind = json.nextString(rowKind); rowKind = kind }
                    i == 2 && k == JsonReader.Kind.NUMBER -> { lon = json.nextDouble(); hasLon = true }
                    i == 3 && k == JsonReader.Kind.NUMBER -> { lat = json.nextDouble(); hasLat = true }
                    i == 4 && k == JsonReader.Kind.NUMBER -> rank = json.nextDouble().toInt()
                    i == 5 && k == JsonReader.Kind.STRING -> latin = json.nextString()
                    else -> json.skipValue()
                }
                i++
            }
            json.endArray()
            if (i < 5 || !hasName || !hasLon || !hasLat) return
            add(rowName, kind, lon, lat, rank, latin)
        }

        fun build(): SearchIndex {
            val n = size
            require(n < TAIL_FLAG) { "too many entries: $n" }
            val coreWords = coreWords.toArray(n)
            val descriptive = descriptive.toArray(n)
            val table = entries.build()
            val placeOf = placesOf(table)
            val crossScript = LongArray((n + 63) ushr 6)
            for (e in 0 until n) {
                val p = placeOf[e]
                if (p != e && latin(e) != latin(p)) crossScript[e ushr 6] = crossScript[e ushr 6] or (1L shl e)
            }
            // renumber the vocabulary in sorted order so prefix ranges are id ranges
            // (the words are distinct, so sorting them gives the order; ids are found again by word, unboxed)
            val vocab = vocabList.toTypedArray().also { it.sort() }
            val sortedIds = IntArray(vocab.size) { vocabId(vocab[it]) }
            val remap = IntArray(vocab.size)
            for (newId in sortedIds.indices) remap[sortedIds[newId]] = newId
            // grouped entries count their tail's words once each (see addGrouped)
            for (t in tailInfos.indices) {
                val uses = tailInfos[t]?.uses ?: 0
                if (uses > 0) for (x in tailWords[t]!!) wordCount[x and ID_MASK] += uses
            }
            val count = IntArray(vocab.size) { wordCount[sortedIds[it]] }
            // shared tails with at least one entry indexed under them
            val tailCount = table.tailCount
            val tailStart = IntArray(tailCount + 1)
            for (e in 0 until n) table.groupedTail(e).let { if (it >= 0) tailStart[it + 1]++ }
            for (t in 0 until tailCount) tailStart[t + 1] += tailStart[t]
            val tailEntries = IntArray(tailStart[tailCount])
            val tailFill = tailStart.copyOf(tailCount)
            // postings: count, then fill in entry order
            val postStart = IntArray(vocab.size + 1)
            for (k in 0 until ownWords.size) postStart[remap[ownWords[k] and ID_MASK] + 1]++
            for (t in 0 until tailCount) if (tailStart[t + 1] > tailStart[t]) for (x in tailWords[t]!!) postStart[remap[x and ID_MASK] + 1]++
            for (w in 0 until vocab.size) postStart[w + 1] += postStart[w]
            val post = IntArray(postStart[vocab.size])
            val fill = postStart.copyOf(vocab.size)
            for (e in 0 until n) {
                for (k in ownStart[e] until ownStart[e + 1]) {
                    val x = ownWords[k]
                    post[fill[remap[x and ID_MASK]]++] = e or (x and (EXTRA_FLAG or ACRONYM_FLAG))
                }
                val t = table.groupedTail(e)
                if (t < 0) continue
                if (tailFill[t] == tailStart[t]) {
                    for (x in tailWords[t]!!) post[fill[remap[x and ID_MASK]]++] = t or TAIL_FLAG or (x and EXTRA_FLAG)
                }
                tailEntries[tailFill[t]++] = e
            }
            ownWords.clear()
            ownStart.clear()
            infos.clear()
            tailInfos.clear()
            val vocabMask = IntArray(vocab.size) { Fuzzy.letterMask(vocab[it]) }
            // phonetic skeletons
            val skelMap = HashMap<String, MutableList<Int>>()
            for (i in vocab.indices) TextNormalizer.skeleton(vocab[i])?.let { skelMap.getOrPut(it) { ArrayList(2) }.add(i) }
            val skels = skelMap.keys.sorted().toTypedArray()
            val skelWords = Array(skels.size) { skelMap[skels[it]]!!.toIntArray() }
            val skelMask = IntArray(skels.size) { Fuzzy.letterMask(skels[it]) }
            return SearchIndex(
                table, coreWords, descriptive, placeOf, crossScript,
                vocab, vocabMask, count, postStart, post, tailStart, tailEntries,
                skels, skelMask, skelWords, translit,
            )
        }

        private fun latin(e: Int): Boolean = latinBits[e ushr 6] and (1L shl e) != 0L

        /** The place of each entry: the first entry with the same region, kind and coordinates (to 5 decimals). */
        private fun placesOf(t: EntryTable): IntArray {
            val n = t.size
            val placeOf = IntArray(n)
            var cap = 16
            while (cap < n * 2) cap = cap shl 1
            val slots = IntArray(cap)
            slots.fill(-1)
            for (e in 0 until n) {
                val kind = t.kindCode(e)
                val lon = Math.round(t.lon(e) * 1e5)
                val lat = Math.round(t.lat(e) * 1e5)
                val region = t.region(e)
                var h = mix(kind, lon, lat, region.hashCode()) and (cap - 1)
                var place = e
                while (true) {
                    val s = slots[h]
                    if (s < 0) { slots[h] = e; break }
                    if (t.kindCode(s) == kind && Math.round(t.lon(s) * 1e5) == lon && Math.round(t.lat(s) * 1e5) == lat && t.region(s) == region) {
                        place = s
                        break
                    }
                    h = (h + 1) and (cap - 1)
                }
                placeOf[e] = place
            }
            return placeOf
        }

        private fun mix(kind: Int, lon: Long, lat: Long, region: Int): Int {
            var x = lon * 0x9E3779B97F4A7C15uL.toLong() + lat
            x = (x xor (x ushr 31)) * 0xBF58476D1CE4E5B9uL.toLong() + kind * 31 + region
            x = (x xor (x ushr 27)) * 0x94D049BB133111EBuL.toLong()
            return (x xor (x ushr 31)).toInt()
        }

        /**
         * The normalized name without the parts of [name] that only qualify it: bracketed parts ("Hauz Khas
         * (Yellow Line)" → hauz khas) and, but for an address, what follows the first ", " ("Yatharth
         * Hospital, Gautam Buddha Nagar" → yatharth hospital; "Apollo Pharmacy, Sector 62"). [norm] is the
         * whole name's form, or null for a grouped name (one with a ", " tail, see [add]); the result is
         * [norm] (null included) when nothing is left out. A query equal to it names the place; the words a
         * query must cover to be complete are still all those outside brackets ([withoutBrackets]).
         */
        private fun coreName(name: String, norm: String?, kind: String): String? {
            val cut = if (kind == ADDRESS_KIND) -1 else name.indexOf(", ")
            val head = if (cut > 0) name.substring(0, cut) else name
            if ('(' !in head && '[' !in head && cut <= 0) return norm
            val stripped = head.replace(BRACKETS, " ")
            return TextNormalizer.normalize(stripped, translit).ifEmpty { norm ?: TextNormalizer.normalize(name, translit) }
        }

        /** [name] without its possessive endings ("Humayun's Tomb" → "Humayun Tomb"), or null when it has none. */
        private fun withoutPossessive(name: String): String? {
            if ('\'' !in name && '\u2019' !in name) return null
            return POSSESSIVE.replace(name, "").takeIf { it != name }
        }

        /** [norm] without the parts of [name] in brackets ("Hauz Khas (Yellow Line)" → hauz khas). */
        private fun withoutBrackets(name: String, norm: String): String {
            if ('(' !in name && '[' !in name) return norm
            val stripped = name.replace(BRACKETS, " ")
            return TextNormalizer.normalize(stripped, translit).ifEmpty { norm }
        }

        /** [word] (or a spelling of it) names [kind]: "gurdwara" a place of worship, "hospital" a hospital. */
        private fun namesKind(word: String, kind: String): Boolean =
            Lexicon.KIND_WORDS[word]?.contains(kind) == true ||
                Lexicon.SYNONYMS[word]?.any { Lexicon.KIND_WORDS[it]?.contains(kind) == true } == true

        private fun isLatin(s: String): Boolean {
            for (c in s) {
                // ASCII letters are Latin, other ASCII characters are not letters
                if (c.code < 0x80) continue
                if (c.isLetter() && Character.UnicodeScript.of(c.code) != Character.UnicodeScript.LATIN) return false
            }
            return true
        }

        /**
         * Single letters in a row become one word too: "R. K. Puram" → rk, "A.I.I.M.S." → aiims. The words are
         * the [headCount] first of [wordIds] then [tail].
         */
        private fun addLetterRuns(headCount: Int, tail: IntArray) {
            val n = headCount + tail.size
            fun word(i: Int): String = vocabList[if (i < headCount) wordIds[i] else tail[i - headCount]]
            fun letter(i: Int): Boolean {
                val w = word(i)
                return w.length == 1 && w[0].isLetter()
            }
            var i = 0
            while (i < n) {
                if (!letter(i)) { i++; continue }
                var j = i
                while (j < n && letter(j)) j++
                if (j - i >= 2) {
                    val run = CharArray(j - i) { k -> word(i + k)[0] }
                    tmpAdd(vocabId(String(run)))
                }
                i = j
            }
        }

        /** The position of [v] in the first [n] elements of [a], or -1. */
        private fun indexOf(a: IntArray, n: Int, v: Int): Int {
            for (i in 0 until n) if (a[i] == v) return i
            return -1
        }

        private fun addExtras(w: String, out: MutableSet<String>) {
            Lexicon.EXPANSIONS[w]?.let { if (w.length >= 2) out.addAll(it) }
            Lexicon.SYNONYMS[w]?.let(out::addAll)
            if (w.length > 5 && w.endsWith("str")) out.add(w.dropLast(3) + "strasse") // "Hauptstr." → hauptstrasse
            for (suffix in Lexicon.COMPOUND_SUFFIXES) {
                if (w.length >= suffix.length + Lexicon.MIN_STEM && w.endsWith(suffix)) {
                    out.add(w.substring(0, w.length - suffix.length))
                    out.add(suffix)
                    break
                }
            }
        }
    }

    companion object {
        private const val MAX_TOKENS = 8
        private const val MAX_FORMS = 4
        private const val MAX_ANCHOR_TOKENS = 3
        /** Posting bits: the word is an extra of the entry (an expansion, compound part, acronym…); the id is a shared tail's. */
        private const val EXTRA_FLAG = 1 shl 30

        /** Posting bit: the word is the entry's acronym ("gbu" of Gautam Buddha University), which stands for its whole name. */
        private const val ACRONYM_FLAG = 1 shl 31
        private const val TAIL_FLAG = 1 shl 29
        private const val ID_MASK = TAIL_FLAG - 1

        /** Scratch mask: query word bits (at most [MAX_TOKENS]), and above them the same bits for words matched by kind. */
        private const val TOKEN_BITS = 0xFF
        private const val KIND_SHIFT = 8

        /** Scratch mask bit above those: a query word matched the entry's acronym. */
        private const val ACRONYM_BIT = 1 shl 16
        private const val EXTRA = 0.9f
        private const val CROSS_SCRIPT_PENALTY = 0.03
        private const val KIND_MATCH = 0.95f
        private const val SAME_PLACE_M = 2_000.0

        /** One site under two names (a ", Town" qualifier, initials): an outline and a point of it lie this close. */
        private const val SAME_SITE_M = 300.0

        /** Kinds of a station or stop, which is often named after the place next to it. */
        private val TRANSIT_KINDS = setOf("metro", "station", "stop")

        /** Kinds of the places a station is named after ([afterNamesakes]), within [NAMESAKE_M], named this well. */
        private val NAMESAKE_KINDS = setOf("hospital", "education", "landmark", "mall", "park", "worship", "airport")
        private const val NAMESAKE_M = 1_000.0
        private const val NAMESAKE_QUALITY = 0.85

        /** [preferLocalBrand]: a word of at least this many letters, beginning this many places within this distance. */
        private const val LOCAL_BRAND_MIN_LEN = 4
        private const val LOCAL_BRAND_MIN = 3
        private const val LOCAL_BRAND_M = 3_000.0
        private const val ACRONYM_MIN_RANK = 60
        private const val ACRONYM_MIN_RANK_LONG = 50
        private const val EXPANSION = 0.95f
        private const val PREFIX_LAST = 0.75f
        private const val PREFIX_INNER = 0.6f
        private const val PREFIX_SPAN = 0.2f
        private const val TYPO1 = 0.7f
        private const val TYPO2 = 0.55f
        private const val TYPO_LONG = 0.15f
        private const val TYPO_PREFIX1 = 0.6f
        private const val TYPO_PREFIX2 = 0.45f
        private const val PHONETIC = 0.8f
        private const val PHONETIC_PREFIX = 0.65f
        private const val PHONETIC_TYPO = 0.55f

        /** The query is the whole name. */
        private const val EQUAL_BONUS = 0.25

        /** Every query word matched and every word of the name matched (in any order, with typos or short forms). */
        private const val COMPLETE_BONUS = 0.2

        /** The name starts with the query. */
        private const val PREFIX_BONUS = 0.1
        private const val STOP_PENALTY = 0.04

        /** What a query form other than the typed one costs: it is a guess. */
        private const val ALIAS_PENALTY = 0.02
        private const val SPLIT_PENALTY = 0.03
        private const val JOIN_PENALTY = 0.02

        /** Distance cost per doubling of (1 + km): text search, and category or "around a place" search where nearness matters most. */
        private const val DISTANCE_WEIGHT = 60.0
        private const val CATEGORY_WEIGHT = 110.0

        /** Distance cost around a place a query names ("hanuman mandir cp"): there, nearness to the place decides. */
        private const val AROUND_WEIGHT = 200.0

        /** Match of a category's place in a category-only query. */
        private const val CATEGORY_MATCH = 1.0

        /** Bonus of a hit found around the place named by the query's last words, which it covers that way. */
        private const val AROUND = 0.05

        /** Kinds of place that can say where to look ("… sector 18", "… gurgaon", "… khan market", "… galaxy vega"). */
        /** A place named by the query's last words is where to look only when those words match it this well (no typos, no half words). */
        private const val ANCHOR_QUALITY = 0.9
        private const val AROUND_CITY_M = 20_000.0
        private const val AROUND_AREA_M = 5_000.0
        private const val AROUND_M = 3_000.0
        private const val LOCALITY_PREFERENCE = 150.0

        /** A number of this many digits or more after a town's name is a postal code ("noida 201301"). */
        private const val PIN_MIN_DIGITS = 5
        private val ANCHOR_KINDS = setOf("city", "area", "metro", "station", "landmark", "mall", "airport", "park", "office", "residential")
        private val BRACKETS = Regex("""\([^)]*\)|\[[^]]*]""")
        private const val ADDRESS_KIND = "address"
        private val NO_WORDS = IntArray(0)
        private val POSSESSIVE = Regex("(?<=\\p{L})['\u2019]s\\b")
        private const val T_BYTE = 't'.code.toByte()
        private const val SPLIT_MAX_POSTINGS = 5

        /** Parses one pack index (JSON text). */
        fun parse(json: String, region: String? = null): SearchIndex = Builder().addJson(json, region).build()

        /** Reads one pack index from a stream. */
        fun read(reader: Reader, region: String? = null): SearchIndex = Builder().addJson(reader, region).build()

        private fun find(a: Array<String>, key: String): Int {
            val i = lowerBound(a, key)
            return if (i < a.size && a[i] == key) i else -1
        }

        private fun lowerBound(a: Array<String>, key: String): Int {
            var lo = 0
            var hi = a.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (a[mid] < key) lo = mid + 1 else hi = mid
            }
            return lo
        }

        private fun approxMetres(a: LngLat, lon: Double, lat: Double, cosLat: Double): Double {
            val dx = (lon - a.lon) * cosLat
            val dy = lat - a.lat
            return sqrt(dx * dx + dy * dy) * 111_195.0
        }

        fun haversine(lon1: Double, lat1: Double, lon2: Double, lat2: Double): Double {
            val r = 6_371_008.8
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val dp = p2 - p1
            val dl = Math.toRadians(lon2 - lon1)
            val h = Math.sin(dp / 2).let { it * it } + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2).let { it * it }
            return 2 * r * Math.asin(minOf(1.0, sqrt(h)))
        }
    }
}
