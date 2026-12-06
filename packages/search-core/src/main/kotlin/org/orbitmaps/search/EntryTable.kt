package org.orbitmaps.search

/**
 * The entries of a [SearchIndex], stored column by column in primitive arrays.
 *
 * A city pack holds most of its entries as addresses ("2, Linnaeusstraat,
 * Amsterdam": 755k of Amsterdam's 793k), so a String per name, a boxed list
 * per entry or a double per coordinate does not fit a phone's heap. Here:
 *
 *  - a name is split at its first ", " into a head ("2") and a tail
 *    ("Linnaeusstraat, Amsterdam"). Heads are UTF-8 bytes in one shared
 *    buffer; tails are stored once each and shared by every entry that has
 *    them. The normalized name is stored the same way (its head after the
 *    name's head in the buffer, then the tail's normalized form), so it is
 *    compared with a query without building a String.
 *  - kinds are byte codes into a small table, ranks are bytes, coordinates
 *    are ints in millionths of a degree (packs carry 5 decimals), regions are
 *    runs of consecutive entries.
 *  - the names without their bracketed parts ("Hauz Khas (Yellow Line)")
 *    are kept only for the few entries that have them.
 *
 * Names are decoded only for the results shown.
 */
internal class EntryTable private constructor(
    val size: Int,
    private val text: ByteArray,
    /** Start of entry e's name head in [text]; its normalized head follows it, up to the next entry's start. */
    private val textStart: IntArray,
    private val nameLen: ShortArray,
    /** The tail of the name, or -1; [OWN_NORM] set when the normalized head holds the whole normalized name. */
    private val tails: IntArray,
    private val tailNames: Array<String>,
    private val tailNorms: Array<ByteArray>,
    private val kindCodes: ByteArray,
    private val kindNames: Array<String>,
    private val lonE6: IntArray,
    private val latE6: IntArray,
    private val ranks: ByteArray,
    private val regionStart: IntArray,
    private val regionNames: Array<String?>,
    /** Entries (ascending) whose name without bracketed parts normalizes differently, and that normalized form. */
    private val coreIds: IntArray,
    private val coreNorms: Array<ByteArray>,
) {
    val tailCount: Int get() = tailNames.size

    /** Bits: the entry has a name without bracketed parts ([coreIds]). */
    private val coreBits = LongArray((size + 63) ushr 6).also { b -> for (e in coreIds) b[e ushr 6] = b[e ushr 6] or (1L shl e) }

    fun name(e: Int): String {
        val head = String(text, textStart[e], nameLen[e].toInt(), Charsets.UTF_8)
        val t = tails[e]
        return if (t < 0) head else head + ", " + tailNames[t and OWN_NORM.inv()]
    }

    fun kindCode(e: Int): Int = kindCodes[e].toInt() and 0xFF

    fun kind(e: Int): String = kindNames[kindCode(e)]

    /** Number of kinds; codes are 0 until this. */
    val kindCount: Int get() = kindNames.size

    fun kindName(code: Int): String = kindNames[code]

    /** The code of [kind], or -1 when no entry has it. */
    fun codeOf(kind: String): Int = kindNames.indexOf(kind)

    fun lon(e: Int): Double = lonE6[e] / 1e6

    fun lat(e: Int): Double = latE6[e] / 1e6

    fun rank(e: Int): Int = ranks[e].toInt() and 0xFF

    fun region(e: Int): String? {
        var lo = 0
        var hi = regionStart.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (regionStart[mid] <= e) lo = mid else hi = mid - 1
        }
        return regionNames[lo]
    }

    /** The shared tail whose words entry [e] is indexed under, or -1. */
    fun groupedTail(e: Int): Int {
        val t = tails[e]
        return if (t < 0 || t and OWN_NORM != 0) -1 else t
    }

    /** The normalized name of [e] compared with [q] (UTF-8): [EQUAL], [PREFIX] (starts with q) or [COMPACT] (equal without spaces). */
    fun normMatches(e: Int, q: ByteArray, mode: Int): Boolean {
        val t = tails[e]
        val tail = if (t < 0 || t and OWN_NORM != 0) null else tailNorms[t]
        return matches(text, textStart[e] + nameLen[e], textStart[e + 1], tail, q, mode)
    }

    /** Like [normMatches] for the name without its bracketed parts; false when it has none. */
    fun coreMatches(e: Int, q: ByteArray, mode: Int): Boolean {
        if (!hasCore(e)) return false
        val i = coreIds.binarySearch(e)
        if (i < 0) return false
        val c = coreNorms[i]
        return matches(c, 0, c.size, null, q, mode)
    }

    fun hasCore(e: Int): Boolean = coreBits[e ushr 6] and (1L shl e) != 0L

    /** The first byte of the normalized name (0 when it is empty). */
    fun normFirstByte(e: Int): Byte {
        val s = textStart[e] + nameLen[e]
        if (s < textStart[e + 1]) return text[s]
        val t = tails[e]
        if (t < 0 || t and OWN_NORM != 0) return 0
        val tail = tailNorms[t]
        return if (tail.isEmpty()) 0 else tail[0]
    }

    /** [a] and [b] have the same normalized name. */
    fun sameNorm(a: Int, b: Int): Boolean {
        val ta = tails[a]
        val tb = tails[b]
        val sa = textStart[a] + nameLen[a]
        val sb = textStart[b] + nameLen[b]
        val la = textStart[a + 1] - sa
        val lb = textStart[b + 1] - sb
        if (ta == tb && ta >= 0 && ta and OWN_NORM == 0) {
            // same shared tail: the heads decide
            return la == lb && regionEquals(text, sa, text, sb, la)
        }
        return normString(a) == normString(b)
    }

    /** The normalized name (allocates; for the few places compared when collapsing results). */
    fun normString(e: Int): String {
        val s = textStart[e] + nameLen[e]
        val head = String(text, s, textStart[e + 1] - s, Charsets.UTF_8)
        val t = tails[e]
        if (t < 0 || t and OWN_NORM != 0) return head
        val tail = String(tailNorms[t], Charsets.UTF_8)
        return if (head.isEmpty()) tail else "$head $tail"
    }

    /** The normalized name without bracketed parts and ", " qualifier when it has those, else [normString] (allocates). */
    fun coreString(e: Int): String {
        if (!hasCore(e)) return normString(e)
        val i = coreIds.binarySearch(e)
        return if (i < 0) normString(e) else String(coreNorms[i], Charsets.UTF_8)
    }

    /** Builds the table one entry at a time; [build] trims the arrays. */
    class Builder {
        private var text = ByteArray(1 shl 16)
        private var textEnd = 0
        private var textStart = IntArray(1024)
        private var nameLen = ShortArray(1024)
        private var tails = IntArray(1024)
        private var kindCodes = ByteArray(1024)
        private var lonE6 = IntArray(1024)
        private var latE6 = IntArray(1024)
        private var ranks = ByteArray(1024)
        private val kindIds = HashMap<String, Int>()
        private val kindNames = ArrayList<String>()
        /** Open addressing: tail ids by the hash of their name ([tailHashes]), -1 for an empty slot. */
        private var tailSlots = IntArray(1024).also { it.fill(-1) }
        private var tailHashes = IntArray(256)
        private val tailNames = ArrayList<String>()
        private val tailNorms = ArrayList<String>()
        private val tailNormBytes = ArrayList<ByteArray>()
        private var regionStart = IntArray(4)
        private val regionNames = ArrayList<String?>()
        private var coreIds = IntArray(16)
        private val coreNorms = ArrayList<ByteArray>()
        var size = 0
            private set

        /** Tail ids of [add] are 0 until this. */
        val tailCount: Int get() = tailNames.size

        fun tailNorm(t: Int): String = tailNorms[t]

        /**
         * The id of the shared tail named by [name] from index [from] on, its normalized form computed
         * by [normalize] when new. Looked up in place: most names are addresses whose tail is known, and
         * no String is made for those.
         */
        fun tail(name: String, from: Int, normalize: (String) -> String): Int {
            val len = name.length - from
            var h = 0
            for (i in from until name.length) h = 31 * h + name[i].code
            var mask = tailSlots.size - 1
            var s = spread(h) and mask
            while (true) {
                val id = tailSlots[s]
                if (id < 0) break
                if (tailHashes[id] == h) {
                    val t = tailNames[id]
                    if (t.length == len && name.regionMatches(from, t, 0, len)) return id
                }
                s = (s + 1) and mask
            }
            val id = tailNames.size
            val tail = name.substring(from)
            tailNames.add(tail)
            val n = normalize(tail)
            tailNorms.add(n)
            tailNormBytes.add(n.toByteArray(Charsets.UTF_8))
            if (id == tailHashes.size) tailHashes = tailHashes.copyOf(id * 2)
            tailHashes[id] = h
            tailSlots[s] = id
            if (tailNames.size * 2 > tailSlots.size) {
                // keep the table at most half full
                tailSlots = IntArray(tailSlots.size * 2).also { it.fill(-1) }
                mask = tailSlots.size - 1
                for (t in 0 until tailNames.size) {
                    var p = spread(tailHashes[t]) and mask
                    while (tailSlots[p] >= 0) p = (p + 1) and mask
                    tailSlots[p] = t
                }
            }
            return id
        }

        private fun spread(h: Int): Int = (h * -0x61c88647) xor (h ushr 16)

        /**
         * Adds an entry named [head] (+ ", " + the name of [tail] when it is not -1). [normHead] is its
         * normalized name without the tail's normalized form when [grouped], else the whole normalized
         * name. [coreNorm]: the normalized name without bracketed parts, when it differs.
         */
        fun add(
            head: String, tail: Int, normHead: String, grouped: Boolean, kind: String,
            lon: Double, lat: Double, rank: Int, region: String?, coreNorm: String?,
        ): Int {
            val e = size
            if (e + 1 >= textStart.size) grow(e + 2)
            val hb = head.toByteArray(Charsets.UTF_8)
            val nb = normHead.toByteArray(Charsets.UTF_8)
            if (textEnd + hb.size + nb.size > text.size) text = text.copyOf(maxOf(textEnd + hb.size + nb.size, text.size + (text.size shr 1)))
            textStart[e] = textEnd
            System.arraycopy(hb, 0, text, textEnd, hb.size)
            System.arraycopy(nb, 0, text, textEnd + hb.size, nb.size)
            textEnd += hb.size + nb.size
            textStart[e + 1] = textEnd
            nameLen[e] = hb.size.toShort()
            tails[e] = if (tail < 0) -1 else if (grouped) tail else tail or OWN_NORM
            val code = kindIds.getOrPut(kind) {
                require(kindNames.size < 256) { "more than 256 kinds of place" }
                kindNames.add(kind)
                kindNames.size - 1
            }
            kindCodes[e] = code.toByte()
            lonE6[e] = Math.round(lon * 1e6).toInt()
            latE6[e] = Math.round(lat * 1e6).toInt()
            ranks[e] = rank.coerceIn(0, 255).toByte()
            if (regionNames.isEmpty() || regionNames.last() != region) startRegion(e, region)
            if (coreNorm != null) {
                if (coreNorms.size == coreIds.size) coreIds = coreIds.copyOf(coreIds.size * 2)
                coreIds[coreNorms.size] = e
                coreNorms.add(coreNorm.toByteArray(Charsets.UTF_8))
            }
            size = e + 1
            return e
        }

        fun lon(e: Int): Double = lonE6[e] / 1e6

        fun lat(e: Int): Double = latE6[e] / 1e6

        fun kindCode(e: Int): Int = kindCodes[e].toInt() and 0xFF

        fun rank(e: Int): Int = ranks[e].toInt() and 0xFF

        /** Gives the entries from [from] on that have no region the region [region]. */
        fun setMissingRegion(from: Int, region: String) {
            if (from >= size) return
            // a run boundary at [from]
            val r = runOf(from)
            if (regionStart[r] != from) {
                startRegionAt(r + 1, from, regionNames[r])
            }
            for (i in regionNames.indices) if (regionStart[i] >= from && regionNames[i] == null) regionNames[i] = region
        }

        /** Index of the region run holding entry [e]. */
        fun runOf(e: Int): Int {
            var lo = 0
            var hi = regionNames.size - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) ushr 1
                if (regionStart[mid] <= e) lo = mid else hi = mid - 1
            }
            return lo
        }

        fun regionOfRun(r: Int): String? = regionNames[r]

        fun build(): EntryTable {
            val n = size
            // trim to size, replacing the growable arrays so they are not held twice
            text = text.copyOf(textEnd)
            textStart = textStart.copyOf(n + 1)
            nameLen = nameLen.copyOf(n)
            tails = tails.copyOf(n)
            kindCodes = kindCodes.copyOf(n)
            lonE6 = lonE6.copyOf(n)
            latE6 = latE6.copyOf(n)
            ranks = ranks.copyOf(n)
            if (regionNames.isEmpty()) startRegion(0, null)
            regionStart = regionStart.copyOf(regionNames.size)
            coreIds = coreIds.copyOf(coreNorms.size)
            return EntryTable(
                n, text, textStart, nameLen, tails, tailNames.toTypedArray(), tailNormBytes.toTypedArray(),
                kindCodes, kindNames.toTypedArray(), lonE6, latE6, ranks, regionStart, regionNames.toTypedArray(),
                coreIds, coreNorms.toTypedArray(),
            )
        }

        private fun startRegion(e: Int, region: String?) = startRegionAt(regionNames.size, e, region)

        private fun startRegionAt(index: Int, e: Int, region: String?) {
            if (regionNames.size == regionStart.size) regionStart = regionStart.copyOf(regionStart.size * 2)
            System.arraycopy(regionStart, index, regionStart, index + 1, regionNames.size - index)
            regionStart[index] = e
            regionNames.add(index, region)
        }

        private fun grow(min: Int) {
            val cap = maxOf(min, textStart.size + (textStart.size shr 1))
            textStart = textStart.copyOf(cap)
            nameLen = nameLen.copyOf(cap)
            tails = tails.copyOf(cap)
            kindCodes = kindCodes.copyOf(cap)
            lonE6 = lonE6.copyOf(cap)
            latE6 = latE6.copyOf(cap)
            ranks = ranks.copyOf(cap)
        }
    }

    companion object {
        const val EQUAL = 0
        const val PREFIX = 1
        const val COMPACT = 2

        /** Longest name kept, in chars (longer ones are cut): heads must fit a short. */
        const val MAX_NAME = 8000
        private const val OWN_NORM = 1 shl 30
        private const val SPACE = ' '.code.toByte()

        private fun regionEquals(a: ByteArray, from: Int, b: ByteArray, bFrom: Int, len: Int): Boolean {
            for (i in 0 until len) if (a[from + i] != b[bFrom + i]) return false
            return true
        }

        /**
         * The string a[from, to) (+ " " + [tail] when both are non-empty, or [tail] alone) compared with [q]:
         * equal, [q] a prefix of it, or equal once spaces are left out of both.
         */
        private fun matches(a: ByteArray, from: Int, to: Int, tail: ByteArray?, q: ByteArray, mode: Int): Boolean {
            val compact = mode == COMPACT
            var j = 0
            for (i in from until to) {
                val b = a[i]
                if (compact && b == SPACE) continue
                if (j == q.size) return mode == PREFIX
                if (q[j] != b) return false
                j++
            }
            if (tail != null && tail.isNotEmpty()) {
                if (to > from && !compact) {
                    if (j == q.size) return mode == PREFIX
                    if (q[j] != SPACE) return false
                    j++
                }
                for (b in tail) {
                    if (compact && b == SPACE) continue
                    if (j == q.size) return mode == PREFIX
                    if (q[j] != b) return false
                    j++
                }
            }
            return j == q.size
        }
    }
}

/** A growable list of ints without boxing. */
internal class IntList(capacity: Int = 16) {
    private var a = IntArray(capacity)
    var size = 0
        private set

    fun add(v: Int) {
        if (size == a.size) a = a.copyOf(maxOf(16, a.size + (a.size shr 1)))
        a[size++] = v
    }

    operator fun get(i: Int): Int = a[i]

    fun toArray(): IntArray = a.copyOf(size)

    fun clear() {
        a = IntArray(16)
        size = 0
    }
}
