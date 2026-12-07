package org.orbitmaps.app.search.categories

import org.orbitmaps.app.search.PlaceExtra

/**
 * The search-index entries that belong to a category (Fuel, Coffee, ATM…),
 * picked out during the one pass that builds the place index
 * (search/PlaceIndex), so category search never reads the file again.
 *
 * With a `"tags"` section (see infra/scripts/build_search_index.py, which
 * writes it before `"items"`, with the chips' tags only) an entry's categories
 * come from its tags, and entries are filtered as they stream past: only
 * tagged ones are kept. Without the section (packs built before it),
 * [SearchCategory.legacyKinds] decide, and only the categories in
 * [SearchCategory.LEGACY_MASK] are answered; only entries of those kinds are
 * kept, so loading an older pack costs one map lookup per entry, not a copy of
 * the whole index. A `"tags"` section after the items is not read (it would
 * need every entry kept until the end): such a file is answered like an older
 * pack.
 *
 * @property tagged whether the index had a `"tags"` section before its items (all categories answerable,
 *   those of [SearchCategory.LISTED_ONLY_MASK] only when in [listed]).
 * @property listed the categories with at least one tag in that section, places or not.
 */
class CategoryCandidates private constructor(
    val names: Array<String>,
    val kinds: Array<String>,
    val lons: DoubleArray,
    val lats: DoubleArray,
    val masks: IntArray,
    val tagged: Boolean,
    /** Phone, hours… per entry (index v3), null where the pack has none. */
    val extras: Array<PlaceExtra?> = arrayOfNulls(names.size),
    val listed: Int = 0,
) {
    /** The categories this index answers (the road-features index adds its own, see [CategoryPlaces]). */
    val answers: Int
        get() = if (tagged) (SearchCategory.ALL_MASK and SearchCategory.LISTED_ONLY_MASK.inv()) or listed else SearchCategory.LEGACY_MASK

    val size: Int get() = names.size

    /**
     * Collects candidates in index order. Call [tags] when the `"tags"` section
     * is read (while [wantsTags]) and [item] for every entry of `"items"` (its
     * position in the array as [index]); then [build].
     */
    class Builder {
        private var tagMasks: HashMap<Int, Int>? = null
        private var listed = 0
        private var itemsSeen = false
        private val names = ArrayList<String>()
        private val kinds = ArrayList<String>()
        private val extras = ArrayList<PlaceExtra?>()
        private var lons = DoubleArray(256)
        private var lats = DoubleArray(256)
        private var masks = IntArray(256)
        private var n = 0

        /** Whether a `"tags"` section would still be used: only before the first item. */
        val wantsTags: Boolean get() = !itemsSeen

        /** Entries kept so far (an older pack keeps only its legacy-kind entries). */
        val kept: Int get() = n

        /** The `"tags"` section: tag → positions in `"items"`. Only tags of a category are kept; ignored after the items. */
        fun tags(section: Map<String, IntArray>) {
            if (itemsSeen) return
            val m = tagMasks ?: HashMap<Int, Int>().also { tagMasks = it }
            for ((tag, positions) in section) {
                val bits = SearchCategory.maskOfTag(tag)
                if (bits == 0) continue
                listed = listed or bits
                for (i in positions) m[i] = (m[i] ?: 0) or bits
            }
        }

        /** [tagMasks] as sorted positions and their masks, made at the first item: no boxed lookup per entry. */
        private var tagPositions: IntArray? = null
        private var tagPositionMasks = IntArray(0)

        fun item(index: Int, name: CharSequence, kind: String, lon: Double, lat: Double, extra: PlaceExtra? = null) {
            if (!itemsSeen) {
                itemsSeen = true
                tagMasks?.let { m ->
                    val positions = m.keys.toIntArray().also { it.sort() }
                    tagPositionMasks = IntArray(positions.size) { m.getValue(positions[it]) }
                    tagPositions = positions
                }
            }
            if (!lon.isFinite() || !lat.isFinite()) return
            val known = tagPositions
            val mask = if (known != null) {
                val at = known.binarySearch(index)
                if (at < 0) return
                tagPositionMasks[at]
            } else {
                SearchCategory.maskOfLegacyKind(kind)
            }
            if (mask == 0) return
            if (n == lons.size) {
                val cap = n * 2
                lons = lons.copyOf(cap)
                lats = lats.copyOf(cap)
                masks = masks.copyOf(cap)
            }
            names.add(name.toString())
            kinds.add(kind)
            extras.add(extra)
            lons[n] = lon
            lats[n] = lat
            masks[n] = mask
            n++
        }

        fun build(): CategoryCandidates = CategoryCandidates(
            names.toTypedArray(),
            kinds.toTypedArray(),
            lons.copyOf(n),
            lats.copyOf(n),
            masks.copyOf(n),
            tagged = tagMasks != null,
            extras = extras.toTypedArray(),
            listed = if (tagMasks != null) listed else 0,
        )
    }

    companion object {
        val EMPTY = CategoryCandidates(emptyArray(), emptyArray(), DoubleArray(0), DoubleArray(0), IntArray(0), tagged = false)
    }
}
