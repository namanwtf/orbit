package org.orbitmaps.search

import java.io.Reader
import java.io.StringReader
import kotlin.math.cos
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
 *  1. The query is normalized ([TextNormalizer]) and split into tokens.
 *  2. Each token is matched against the sorted vocabulary: exact, prefix
 *     (binary search), abbreviation/synonym expansions, bounded typo
 *     tolerance (Damerau-Levenshtein, 1 edit from 4 letters, 2 from 8, also
 *     against word prefixes so a half-typed word with a typo still matches)
 *     and a phonetic skeleton. Token results are cached across keystrokes.
 *  3. Posting lists give the entries; each entry sums the best quality per
 *     token. All tokens must match, except generic words ("street", "sq",
 *     "station"), which only cost score, and one token in queries of three
 *     or more tokens ("sec 18 noida" still finds "Sector 18").
 *  4. Score = match tier (whole-name equality > whole-name prefix > all words
 *     > typo/phonetic) × 1000 + importance rank × 2 − distance (10 per 5 km,
 *     at most 200), then entries collapse to places (name variants share the
 *     kind and coordinates of the main entry) and same-name pieces of one road.
 *
 * `search` is synchronized: it reuses scratch buffers instead of allocating
 * per keystroke (no GC churn on phones).
 */
class SearchIndex private constructor(
    private val names: Array<String>,
    private val kinds: Array<String>,
    private val lons: DoubleArray,
    private val lats: DoubleArray,
    private val ranks: IntArray,
    private val regions: Array<String?>,
    private val norms: Array<String>,
    private val placeOf: IntArray,
    private val primaryWords: IntArray,
    private val crossScript: BooleanArray,
    private val vocab: Array<String>,
    private val vocabMask: IntArray,
    private val postings: Array<IntArray>,
    private val skels: Array<String>,
    private val skelMask: IntArray,
    private val skelWords: Array<IntArray>,
    private val translit: Transliterator,
) {
    /** Number of entries (names, including variants). */
    val size: Int get() = names.size

    /** Number of distinct places. */
    val places: Int = placeOf.indices.count { placeOf[it] == it }

    /** Number of distinct index words. */
    val vocabularySize: Int get() = vocab.size

    // ---- per-search scratch (guarded by `this`) ----
    private val fuzzy = Fuzzy()
    private val stamp = IntArray(names.size)
    private val mask = IntArray(names.size)
    private val sum = FloatArray(names.size)
    private val touched = IntArray(names.size)
    private var generation = 0
    private val tokenStamp = IntArray(names.size)
    private val tokenBest = FloatArray(names.size)
    private var tokenGeneration = 0
    private val wordStamp = IntArray(vocab.size)
    private val wordQLast = FloatArray(vocab.size)
    private val wordQInner = FloatArray(vocab.size)
    private var wordGeneration = 0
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

    @Synchronized
    fun search(query: String, near: LngLat? = null, limit: Int = 8): List<SearchHit> {
        val qNorm = TextNormalizer.normalize(query, translit)
        if (qNorm.isEmpty() || limit <= 0) return emptyList()
        if (qNorm.length < 2 && qNorm[0].code < 0x2E80) return emptyList() // one Latin letter: wait (CJK may be 1 char)
        val tokens = TextNormalizer.tokens(qNorm).take(MAX_TOKENS)
        val n = tokens.size
        val lastComplete = query.isNotEmpty() && !query.last().isLetterOrDigit()

        if (++generation == Int.MAX_VALUE) { stamp.fill(0); generation = 1 }
        val gen = generation
        var touchedCount = 0
        var optionalMask = 0
        for ((i, t) in tokens.withIndex()) {
            val m = matches(t)
            if (m.generic) optionalMask = optionalMask or (1 shl i)
            val isLast = i == n - 1 && !lastComplete
            val q = if (isLast) m.qLast else m.qInner
            val order = if (isLast) m.orderLast else m.orderInner
            val bit = 1 shl i
            if (++tokenGeneration == Int.MAX_VALUE) { tokenStamp.fill(0); tokenGeneration = 1 }
            val tg = tokenGeneration
            for (o in order) {
                val qWord = q[o]
                if (qWord <= 0f) break
                for (p in postings[m.words[o]]) {
                    val e = p and ENTRY_MASK
                    // words an entry only has as extras (expansions, compound parts, acronyms) count a bit less
                    val qv = if (p and EXTRA_FLAG != 0) qWord * EXTRA else qWord
                    if (stamp[e] != gen) {
                        stamp[e] = gen; mask[e] = 0; sum[e] = 0f
                        touched[touchedCount++] = e
                    }
                    if (tokenStamp[e] != tg) {
                        tokenStamp[e] = tg
                        tokenBest[e] = qv
                        mask[e] = mask[e] or bit
                        sum[e] += qv
                    } else if (qv > tokenBest[e]) {
                        sum[e] += qv - tokenBest[e]
                        tokenBest[e] = qv
                    }
                }
            }
        }
        if (touchedCount == 0) return emptyList()
        // a word naming a kind of place ("station", "metro", "airport") matches entries of that kind
        for ((i, t) in tokens.withIndex()) {
            val kindsOfToken = matches(t).kinds ?: continue
            val bit = 1 shl i
            for (k in 0 until touchedCount) {
                val e = touched[k]
                if (mask[e] and bit == 0 && kinds[e] in kindsOfToken) {
                    mask[e] = mask[e] or bit
                    sum[e] += KIND_MATCH
                }
            }
        }
        if (optionalMask == (1 shl n) - 1) optionalMask = 0 // a query of only generic words: all required
        val requiredMask = ((1 shl n) - 1) and optionalMask.inv()
        val minMatched = if (n <= 2) 1 else n - 1
        val qCompact = qNorm.replace(" ", "")
        val cosLat = near?.let { cos(Math.toRadians(it.lat)) } ?: 1.0

        // top-K by score in a small min-heap
        val cap = minOf(touchedCount, limit * 8 + 8)
        val heapE = IntArray(cap)
        val heapS = DoubleArray(cap)
        var heapN = 0
        for (k in 0 until touchedCount) {
            val e = touched[k]
            val m = mask[e]
            val matched = Integer.bitCount(m)
            if (matched < minMatched) continue
            if (requiredMask != 0 && m and requiredMask == 0) continue
            var match = (sum[e] + 0.5f * Integer.bitCount(optionalMask and m.inv())) / n.toDouble()
            val norm = norms[e]
            match += when {
                norm == qNorm -> 0.25
                equalsWithoutSpaces(norm, qCompact) -> 0.2
                norm.startsWith(qNorm) -> 0.1
                else -> 0.0
            }
            if (crossScript[e]) match -= CROSS_SCRIPT_PENALTY // matched through another script's name: less certain
            val unmatchedWords = primaryWords[e] - matched
            if (unmatchedWords > 0) match -= minOf(0.1, 0.02 * unmatchedWords)
            var s = match * 1000.0 + ranks[e] * 2.0
            if (near != null) s -= minOf(200.0, approxMetres(near, lons[e], lats[e], cosLat) / 500.0)
            if (heapN < cap) {
                heapE[heapN] = e; heapS[heapN] = s; siftUp(heapE, heapS, heapN); heapN++
            } else if (s > heapS[0]) {
                heapE[0] = e; heapS[0] = s; siftDown(heapE, heapS, heapN, 0)
            }
        }
        val order = (0 until heapN).sortedByDescending { heapS[it] }
        val out = ArrayList<SearchHit>(limit)
        val accepted = ArrayList<Int>(limit)
        for (h in order) {
            val e = heapE[h]
            val p = placeOf[e]
            // one place per hit; pieces of one road (or a place mapped twice) close together: keep the best
            if (accepted.any { a ->
                    a == p || (kinds[a] == kinds[p] && norms[a] == norms[p] &&
                        approxMetres(LngLat(lons[a], lats[a]), lons[p], lats[p], cos(Math.toRadians(lats[a]))) < SAME_PLACE_M)
                }
            ) continue
            accepted.add(p)
            val d = if (near != null) haversine(near.lon, near.lat, lons[p], lats[p]) else Double.NaN
            out.add(
                SearchHit(
                    name = names[p], kind = kinds[p], lon = lons[p], lat = lats[p], rank = ranks[p],
                    distanceM = d,
                    // show the variant only when the main name itself did not match the same words
                    matchedName = if (e != p && !(stamp[p] == gen && mask[p] or mask[e] == mask[p])) names[e] else null,
                    region = regions[p], score = heapS[h],
                ),
            )
            if (out.size >= limit) break
        }
        return out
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
        for (w in vocab.indices) {
            val word = vocab[w]
            val lw = word.length
            if (lw < la - k) continue
            if (Integer.bitCount(tMask and vocabMask[w].inv()) > k) continue
            if (wordStamp[w] == wg && wordQInner[w] >= TYPO1) continue // already an exact/prefix match
            if (word[0].isDigit()) continue
            if (!fuzzy.compare(token, word, k)) continue
            if (fuzzy.full <= k && lw <= la + k) {
                val q = if (fuzzy.full <= 1) TYPO1 else TYPO2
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

    // ------------------------------------------------------------------ helpers

    private fun siftUp(e: IntArray, s: DoubleArray, i0: Int) {
        var i = i0
        while (i > 0) {
            val p = (i - 1) / 2
            if (s[p] <= s[i]) break
            swap(e, s, p, i); i = p
        }
    }

    private fun siftDown(e: IntArray, s: DoubleArray, n: Int, i0: Int) {
        var i = i0
        while (true) {
            val l = 2 * i + 1
            if (l >= n) break
            var c = l
            if (l + 1 < n && s[l + 1] < s[l]) c = l + 1
            if (s[i] <= s[c]) break
            swap(e, s, i, c); i = c
        }
    }

    private fun swap(e: IntArray, s: DoubleArray, a: Int, b: Int) {
        val te = e[a]; e[a] = e[b]; e[b] = te
        val ts = s[a]; s[a] = s[b]; s[b] = ts
    }

    /**
     * Collects entries and builds the index. Entries sharing region, kind and
     * coordinates form one place; the first one added is its main name (the
     * pack builder writes the main name before its variants).
     */
    class Builder(private val translit: Transliterator = Transliterator.default) {
        private val names = ArrayList<String>()
        private val kinds = ArrayList<String>()
        private var lons = DoubleArray(1024)
        private var lats = DoubleArray(1024)
        private var ranks = IntArray(1024)
        private val latins = ArrayList<String?>()
        private val regions = ArrayList<String?>()
        private val kindPool = HashMap<String, String>()

        val size: Int get() = names.size

        fun add(name: String, kind: String, lon: Double, lat: Double, rank: Int, latin: String? = null, region: String? = null): Builder {
            if (name.isBlank()) return this
            names.add(name)
            kinds.add(kindPool.getOrPut(kind) { kind })
            val i = names.size - 1
            if (i >= lons.size) {
                lons = lons.copyOf(lons.size * 2); lats = lats.copyOf(lats.size * 2); ranks = ranks.copyOf(ranks.size * 2)
            }
            lons[i] = lon; lats[i] = lat; ranks[i] = rank
            latins.add(latin?.takeIf { it.isNotBlank() })
            regions.add(region?.let { r -> kindPool.getOrPut("region:$r") { r } })
            return this
        }

        /**
         * Reads a pack search index: {"v":1-3,"region":..,"items":[[name,kind,lon,lat,rank(,latin)(,details)],...]};
         * v3 details are read by the app, not here.
         * [region] overrides the file's own "region" value.
         */
        fun addJson(reader: Reader, region: String? = null): Builder {
            val json = JsonReader(reader)
            var fileRegion: String? = null
            val start = names.size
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
            if (r != null) for (i in start until names.size) if (regions[i] == null) regions[i] = r
            return this
        }

        fun addJson(text: String, region: String? = null): Builder = addJson(StringReader(text), region)

        private fun readItem(json: JsonReader) {
            if (json.peekKind() != JsonReader.Kind.ARRAY) { json.skipValue(); return }
            json.beginArray()
            val values = ArrayList<Any?>(6)
            while (json.hasNext()) values.add(json.nextValue())
            json.endArray()
            if (values.size < 5) return
            val name = values[0] as? String ?: return
            val kind = values[1] as? String ?: ""
            val lon = (values[2] as? Double) ?: return
            val lat = (values[3] as? Double) ?: return
            val rank = (values[4] as? Double)?.toInt() ?: 0
            val latin = values.getOrNull(5) as? String
            add(name, kind, lon, lat, rank, latin)
        }

        fun build(): SearchIndex {
            val n = names.size
            require(n < EXTRA_FLAG) { "too many entries: $n" }
            val norms = Array(n) { "" }
            val placeOf = IntArray(n)
            val primaryCount = IntArray(n)
            val crossScript = BooleanArray(n)
            val placeKey = HashMap<String, Int>()
            val vocabIds = HashMap<String, Int>()
            val vocabList = ArrayList<String>()
            val entryWords = arrayOfNulls<IntArray>(n)
            val tmp = LinkedHashSet<String>()
            for (e in 0 until n) {
                val key = "${regions[e]}|${kinds[e]}|${Math.round(lons[e] * 1e5)}|${Math.round(lats[e] * 1e5)}"
                placeOf[e] = placeKey.getOrPut(key) { e }
                crossScript[e] = placeOf[e] != e && isLatin(names[e]) != isLatin(names[placeOf[e]])
                val norm = TextNormalizer.normalize(names[e], translit)
                norms[e] = norm
                val words = TextNormalizer.tokens(norm)
                tmp.clear()
                tmp.addAll(words)
                primaryCount[e] = tmp.size
                for (w in words) addExtras(w, tmp)
                if (words.size >= 2 && ranks[e] >= ACRONYM_MIN_RANK) {
                    val initials = words.filter { !TextNormalizer.isNumeric(it) }.joinToString("") { it.take(1) }
                    if (initials.length >= 2) tmp.add(initials)
                }
                latins[e]?.let { lat ->
                    val ln = TextNormalizer.normalize(lat, translit)
                    if (ln != norm) for (w in TextNormalizer.tokens(ln)) { tmp.add(w); addExtras(w, tmp) }
                }
                entryWords[e] = IntArray(tmp.size).also { arr ->
                    var i = 0
                    for (w in tmp) arr[i++] = vocabIds.getOrPut(w) { vocabList.add(w); vocabList.size - 1 }
                }
            }
            // renumber the vocabulary in sorted order so prefix ranges are id ranges
            val sortedIds = vocabList.indices.sortedWith { a, b -> vocabList[a].compareTo(vocabList[b]) }
            val remap = IntArray(vocabList.size)
            sortedIds.forEachIndexed { newId, old -> remap[old] = newId }
            val vocab = Array(vocabList.size) { vocabList[sortedIds[it]] }
            val counts = IntArray(vocab.size)
            for (e in 0 until n) for (w in entryWords[e]!!) counts[remap[w]]++
            val postings = Array(vocab.size) { IntArray(counts[it]) }
            val fillPos = IntArray(vocab.size)
            for (e in 0 until n) {
                val ws = entryWords[e]!!
                for ((j, w) in ws.withIndex()) {
                    val id = remap[w]
                    postings[id][fillPos[id]++] = if (j < primaryCount[e]) e else e or EXTRA_FLAG
                }
            }
            val vocabMask = IntArray(vocab.size) { Fuzzy.letterMask(vocab[it]) }
            // phonetic skeletons
            val skelMap = HashMap<String, MutableList<Int>>()
            for (i in vocab.indices) TextNormalizer.skeleton(vocab[i])?.let { skelMap.getOrPut(it) { ArrayList(2) }.add(i) }
            val skels = skelMap.keys.sorted().toTypedArray()
            val skelWords = Array(skels.size) { skelMap[skels[it]]!!.toIntArray() }
            val skelMask = IntArray(skels.size) { Fuzzy.letterMask(skels[it]) }
            return SearchIndex(
                names.toTypedArray(), kinds.toTypedArray(), lons.copyOf(n), lats.copyOf(n),
                ranks.copyOf(n), regions.toTypedArray(), norms, placeOf, primaryCount, crossScript,
                vocab, vocabMask, postings, skels, skelMask, skelWords, translit,
            )
        }

        private fun isLatin(s: String): Boolean {
            for (c in s) if (c.isLetter() && Character.UnicodeScript.of(c.code) != Character.UnicodeScript.LATIN) return false
            return true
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
        private const val EXTRA_FLAG = 1 shl 30
        private const val ENTRY_MASK = EXTRA_FLAG - 1
        private const val EXTRA = 0.9f
        private const val CROSS_SCRIPT_PENALTY = 0.03
        private const val KIND_MATCH = 0.85f
        private const val SAME_PLACE_M = 2_000.0
        private const val ACRONYM_MIN_RANK = 60
        private const val EXPANSION = 0.95f
        private const val PREFIX_LAST = 0.75f
        private const val PREFIX_INNER = 0.6f
        private const val PREFIX_SPAN = 0.2f
        private const val TYPO1 = 0.7f
        private const val TYPO2 = 0.55f
        private const val TYPO_PREFIX1 = 0.6f
        private const val TYPO_PREFIX2 = 0.45f
        private const val PHONETIC = 0.8f
        private const val PHONETIC_PREFIX = 0.65f
        private const val PHONETIC_TYPO = 0.55f

        /** Parses one pack index (JSON text). */
        fun parse(json: String, region: String? = null): SearchIndex = Builder().addJson(json, region).build()

        /** Reads one pack index from a stream. */
        fun read(reader: Reader, region: String? = null): SearchIndex = Builder().addJson(reader, region).build()

        /** [a] with its spaces removed equals [compact] (no allocation). */
        private fun equalsWithoutSpaces(a: String, compact: String): Boolean {
            if (a.length < compact.length) return false
            var j = 0
            for (c in a) {
                if (c == ' ') continue
                if (j >= compact.length || compact[j] != c) return false
                j++
            }
            return j == compact.length
        }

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
