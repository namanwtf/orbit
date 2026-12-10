package org.orbitmaps.search

/**
 * What [SearchIndex] reads while it searches: the entries, the sorted vocabulary with its posting
 * lists, and the phonetic skeletons. Two stores give the same answers to the same calls:
 *
 *  - [HeapData], built in memory from a pack's JSON ([SearchIndex.Builder]);
 *  - [BinaryData], over the binary index a pack ships ([SearchIndex.open], FORMAT.md), usually a
 *    memory-mapped file: nothing is parsed or built, and only the pages a query touches are read.
 *
 * The search itself (matching, scoring, ranking) is the same code for both, so a binary index
 * answers exactly as the JSON it was written from (`BinaryIndexTest`).
 */
internal abstract class IndexData {
    // ---- entries
    abstract val size: Int

    /** Number of distinct places (entries that are their own place). */
    abstract val places: Int
    abstract val kindCount: Int
    abstract fun kindName(code: Int): String

    /** The code of [kind], or -1 when no entry has it. */
    abstract fun codeOf(kind: String): Int
    abstract fun kindCode(e: Int): Int
    fun kind(e: Int): String = kindName(kindCode(e))
    abstract fun lon(e: Int): Double
    abstract fun lat(e: Int): Double
    abstract fun rank(e: Int): Int
    abstract fun region(e: Int): String?
    abstract fun name(e: Int): String
    abstract fun normMatches(e: Int, q: ByteArray, mode: Int): Boolean
    abstract fun coreMatches(e: Int, q: ByteArray, mode: Int): Boolean
    abstract fun hasCore(e: Int): Boolean
    abstract fun normFirstByte(e: Int): Byte
    abstract fun sameNorm(a: Int, b: Int): Boolean
    abstract fun normString(e: Int): String
    abstract fun coreString(e: Int): String

    /** Distinct words of the name, parenthesised parts and words like "the" left out. */
    abstract fun coreWords(e: Int): Int

    /** How many of those words say what the place is, by its kind ("Gurdwara" of a place of worship). */
    abstract fun descriptive(e: Int): Int
    abstract fun placeOf(e: Int): Int

    /** The entry is a name variant in another script than its place's main name. */
    abstract fun isCrossScript(e: Int): Boolean

    /** Adds the places (entries that are their own place) of kind [code] to [out], ascending. */
    abstract fun placesOfKind(code: Int, out: IntList)

    // ---- vocabulary, sorted (String order); ids are positions
    abstract val vocabSize: Int
    abstract fun findWord(key: String): Int
    abstract fun lowerBoundWord(key: String): Int
    abstract fun wordStartsWith(w: Int, prefix: String): Boolean

    /** Length of word [w] in chars. */
    abstract fun wordLength(w: Int): Int

    /** Word [w]; a binary store gives a view that is valid until its next call. */
    abstract fun word(w: Int): CharSequence

    /** Number of entries that have word [w]. */
    abstract fun wordCount(w: Int): Int

    /** Opens the postings of word [w] on [c]: entries, or shared tails with [SearchIndex.TAIL_FLAG], with their flags. */
    abstract fun postings(w: Int, c: Cursor)

    /** Opens the entries indexed under shared tail [t] on [c], ascending. */
    abstract fun tailEntries(t: Int, c: Cursor)
    abstract fun newCursor(): Cursor

    /**
     * Calls [sink] with, in ascending order, at least every word whose distance to [token] (or of one of
     * its prefixes) can be within [k] edits: the candidates of the typo scan, which checks each one.
     */
    abstract fun typoCandidates(token: String, k: Int, sink: IntSink)

    // ---- phonetic skeletons, sorted; each lists the words that have it
    abstract val skelSize: Int
    abstract fun findSkel(key: String): Int
    abstract fun lowerBoundSkel(key: String): Int
    abstract fun skelStartsWith(s: Int, prefix: String): Boolean
    abstract fun skelLength(s: Int): Int
    abstract fun skel(s: Int): CharSequence
    abstract fun skelWords(s: Int, sink: IntSink)

    /** [typoCandidates] over the skeletons, for one edit. */
    abstract fun skelTypoCandidates(sk: String, sink: IntSink)

    /** Iterates a list of ints ([postings], [tailEntries]) without allocating. */
    abstract class Cursor {
        @JvmField var value = 0
        abstract fun next(): Boolean
    }

    fun interface IntSink {
        fun accept(v: Int)
    }
}

/** The index as built in memory from JSON: the arrays [SearchIndex.Builder] makes. */
internal class HeapData(
    val entries: EntryTable,
    val coreWords: ByteArray,
    val descriptive: ByteArray,
    val placeOf: IntArray,
    /** Bits: the entry is a name variant in another script than its place's main name. */
    val crossScript: LongArray,
    val vocab: Array<String>,
    val vocabMask: IntArray,
    /** Number of entries that have each word. */
    val wordCounts: IntArray,
    /** Postings of word w: post[postStart[w] until postStart[w + 1]], entries or shared tails ([SearchIndex.TAIL_FLAG]). */
    val postStart: IntArray,
    val post: IntArray,
    /** The entries indexed under shared tail t: tailEntryIds[tailStart[t] until tailStart[t + 1]]. */
    val tailStart: IntArray,
    val tailEntryIds: IntArray,
    val skels: Array<String>,
    val skelMask: IntArray,
    val skelWordIds: Array<IntArray>,
) : IndexData() {
    override val size: Int get() = entries.size
    override val places: Int = placeOf.indices.count { placeOf[it] == it }
    override val kindCount: Int get() = entries.kindCount
    override fun kindName(code: Int): String = entries.kindName(code)
    override fun codeOf(kind: String): Int = entries.codeOf(kind)
    override fun kindCode(e: Int): Int = entries.kindCode(e)
    override fun lon(e: Int): Double = entries.lon(e)
    override fun lat(e: Int): Double = entries.lat(e)
    override fun rank(e: Int): Int = entries.rank(e)
    override fun region(e: Int): String? = entries.region(e)
    override fun name(e: Int): String = entries.name(e)
    override fun normMatches(e: Int, q: ByteArray, mode: Int): Boolean = entries.normMatches(e, q, mode)
    override fun coreMatches(e: Int, q: ByteArray, mode: Int): Boolean = entries.coreMatches(e, q, mode)
    override fun hasCore(e: Int): Boolean = entries.hasCore(e)
    override fun normFirstByte(e: Int): Byte = entries.normFirstByte(e)
    override fun sameNorm(a: Int, b: Int): Boolean = entries.sameNorm(a, b)
    override fun normString(e: Int): String = entries.normString(e)
    override fun coreString(e: Int): String = entries.coreString(e)
    override fun coreWords(e: Int): Int = coreWords[e].toInt()
    override fun descriptive(e: Int): Int = descriptive[e].toInt()
    override fun placeOf(e: Int): Int = placeOf[e]
    override fun isCrossScript(e: Int): Boolean = crossScript[e ushr 6] and (1L shl e) != 0L

    override fun placesOfKind(code: Int, out: IntList) {
        for (e in 0 until size) if (placeOf[e] == e && entries.kindCode(e) == code) out.add(e)
    }

    override val vocabSize: Int get() = vocab.size
    override fun findWord(key: String): Int = find(vocab, key)
    override fun lowerBoundWord(key: String): Int = lowerBound(vocab, key)
    override fun wordStartsWith(w: Int, prefix: String): Boolean = vocab[w].startsWith(prefix)
    override fun wordLength(w: Int): Int = vocab[w].length
    override fun word(w: Int): CharSequence = vocab[w]
    override fun wordCount(w: Int): Int = wordCounts[w]

    override fun postings(w: Int, c: Cursor) = (c as ArrayCursor).open(post, postStart[w], postStart[w + 1])

    override fun tailEntries(t: Int, c: Cursor) = (c as ArrayCursor).open(tailEntryIds, tailStart[t], tailStart[t + 1])

    override fun newCursor(): Cursor = ArrayCursor()

    /** Every word, but those too short or lacking more than [k] of the token's letters (each costs an edit). */
    override fun typoCandidates(token: String, k: Int, sink: IntSink) {
        val la = token.length
        val tMask = Fuzzy.letterMask(token)
        for (w in vocab.indices) {
            if (vocab[w].length < la - k) continue
            if (Integer.bitCount(tMask and vocabMask[w].inv()) > k) continue
            sink.accept(w)
        }
    }

    override val skelSize: Int get() = skels.size
    override fun findSkel(key: String): Int = find(skels, key)
    override fun lowerBoundSkel(key: String): Int = lowerBound(skels, key)
    override fun skelStartsWith(s: Int, prefix: String): Boolean = skels[s].startsWith(prefix)
    override fun skelLength(s: Int): Int = skels[s].length
    override fun skel(s: Int): CharSequence = skels[s]

    override fun skelWords(s: Int, sink: IntSink) {
        for (w in skelWordIds[s]) sink.accept(w)
    }

    override fun skelTypoCandidates(sk: String, sink: IntSink) {
        val la = sk.length
        val m = Fuzzy.letterMask(sk)
        for (s in skels.indices) {
            if (skels[s].length < la - 1 || Integer.bitCount(m and skelMask[s].inv()) > 1) continue
            sink.accept(s)
        }
    }

    private class ArrayCursor : Cursor() {
        private var a = IntArray(0)
        private var i = 0
        private var end = 0

        fun open(array: IntArray, from: Int, to: Int) {
            a = array
            i = from
            end = to
        }

        override fun next(): Boolean {
            if (i >= end) return false
            value = a[i++]
            return true
        }
    }

    companion object {
        fun find(a: Array<String>, key: String): Int {
            val i = lowerBound(a, key)
            return if (i < a.size && a[i] == key) i else -1
        }

        fun lowerBound(a: Array<String>, key: String): Int {
            var lo = 0
            var hi = a.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (a[mid] < key) lo = mid + 1 else hi = mid
            }
            return lo
        }
    }
}
