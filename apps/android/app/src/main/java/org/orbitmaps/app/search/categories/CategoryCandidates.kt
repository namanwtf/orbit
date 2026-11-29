package org.orbitmaps.app.search.categories

/**
 * The search-index entries that belong to a category (Fuel, Coffee, ATM…),
 * picked out during the one pass that builds the place index
 * (search/PlaceIndex), so category search never reads the file again.
 *
 * With a `"tags"` section (see infra/scripts/build_search_index.py) an entry's
 * categories come from its tags; the section is written before `"items"`, so
 * entries are filtered as they stream past. A file with the section after the
 * items is still read correctly (the entries are kept until the end, then
 * resolved). Without the section (packs built before it), [SearchCategory.legacyKinds]
 * decide, and only the categories in [SearchCategory.LEGACY_MASK] are answered.
 *
 * @property tagged whether the index had a `"tags"` section (all categories answerable).
 */
class CategoryCandidates private constructor(
    val names: Array<String>,
    val kinds: Array<String>,
    val lons: DoubleArray,
    val lats: DoubleArray,
    val masks: IntArray,
    val tagged: Boolean,
) {
    val size: Int get() = names.size

    /**
     * Collects candidates in index order. Call [tags] when the `"tags"` section
     * is read and [item] for every entry of `"items"` (its position in the
     * array as [index]); then [build].
     */
    class Builder {
        private var tagMasks: HashMap<Int, Int>? = null
        private val names = ArrayList<String>()
        private val kinds = ArrayList<String>()
        private var lons = DoubleArray(256)
        private var lats = DoubleArray(256)
        private var masks = IntArray(256)
        private var indexes = IntArray(256)
        private var n = 0

        /** The `"tags"` section: tag → positions in `"items"`. Only tags of a category are kept. */
        fun tags(section: Map<String, IntArray>) {
            val m = tagMasks ?: HashMap<Int, Int>().also { tagMasks = it }
            for ((tag, positions) in section) {
                val bits = SearchCategory.maskOfTag(tag)
                if (bits == 0) continue
                for (i in positions) m[i] = (m[i] ?: 0) or bits
            }
        }

        fun item(index: Int, name: String, kind: String, lon: Double, lat: Double) {
            if (!lon.isFinite() || !lat.isFinite()) return
            val known = tagMasks
            val mask = when {
                // Tags already read: keep only tagged entries.
                known != null -> known[index] ?: return
                // Not (yet) read: keep what the legacy kinds want now; with the section after
                // the items every entry is kept and resolved in build().
                else -> -1
            }
            add(index, name, kind, lon, lat, mask)
        }

        private fun add(index: Int, name: String, kind: String, lon: Double, lat: Double, mask: Int) {
            if (n == lons.size) {
                val cap = n * 2
                lons = lons.copyOf(cap)
                lats = lats.copyOf(cap)
                masks = masks.copyOf(cap)
                indexes = indexes.copyOf(cap)
            }
            names.add(name)
            kinds.add(kind)
            lons[n] = lon
            lats[n] = lat
            masks[n] = mask
            indexes[n] = index
            n++
        }

        fun build(): CategoryCandidates {
            val tm = tagMasks
            val keep = BooleanArray(n)
            val finalMasks = IntArray(n)
            var count = 0
            for (i in 0 until n) {
                val m = when {
                    masks[i] != -1 -> masks[i]
                    tm != null -> tm[indexes[i]] ?: 0
                    else -> SearchCategory.maskOfLegacyKind(kinds[i])
                }
                if (m != 0) {
                    keep[i] = true
                    finalMasks[i] = m
                    count++
                }
            }
            val outNames = arrayOfNulls<String>(count)
            val outKinds = arrayOfNulls<String>(count)
            val outLons = DoubleArray(count)
            val outLats = DoubleArray(count)
            val outMasks = IntArray(count)
            var j = 0
            for (i in 0 until n) {
                if (!keep[i]) continue
                outNames[j] = names[i]
                outKinds[j] = kinds[i]
                outLons[j] = lons[i]
                outLats[j] = lats[i]
                outMasks[j] = finalMasks[i]
                j++
            }
            @Suppress("UNCHECKED_CAST")
            return CategoryCandidates(outNames as Array<String>, outKinds as Array<String>, outLons, outLats, outMasks, tagged = tm != null)
        }
    }

    companion object {
        val EMPTY = CategoryCandidates(emptyArray(), emptyArray(), DoubleArray(0), DoubleArray(0), IntArray(0), tagged = false)
    }
}
