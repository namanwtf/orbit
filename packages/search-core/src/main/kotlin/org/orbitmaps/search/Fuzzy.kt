package org.orbitmaps.search

/**
 * Bounded Damerau-Levenshtein distance (optimal string alignment: insert,
 * delete, substitute, swap two adjacent letters), computed once for both the
 * whole word and the best prefix of it, with early exit once every cell of a
 * row exceeds the bound. Instances keep their row buffers: not thread-safe.
 */
internal class Fuzzy(capacity: Int = 64) {
    private var rows = Array(3) { IntArray(capacity + 1) }

    /** Distance to all of [word] (in [full]) and to its closest prefix (in [prefix]); values > k mean "too far". */
    var full = 0
        private set
    var prefix = 0
        private set

    /** Returns false when neither distance is within [k]. */
    fun compare(query: String, word: CharSequence, k: Int): Boolean {
        val la = query.length
        val lb = word.length
        // columns needed: all of the word for the full distance, la + k for the prefix distance
        val cols = minOf(lb, la + k)
        if (cols + 1 > rows[0].size) rows = Array(3) { IntArray(cols + 16) }
        var p2 = rows[0]
        var p1 = rows[1]
        var cur = rows[2]
        for (j in 0..cols) p1[j] = j
        for (i in 1..la) {
            cur[0] = i
            var rowMin = i
            val qa = query[i - 1]
            for (j in 1..cols) {
                val cost = if (qa == word[j - 1]) 0 else 1
                var v = minOf(p1[j] + 1, cur[j - 1] + 1, p1[j - 1] + cost)
                if (i > 1 && j > 1 && qa == word[j - 2] && query[i - 2] == word[j - 1]) v = minOf(v, p2[j - 2] + 1)
                cur[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > k) {
                full = k + 1
                prefix = k + 1
                return false
            }
            val t = p2
            p2 = p1
            p1 = cur
            cur = t
        }
        // p1 is the last row
        full = if (cols == lb) p1[lb] else k + 1
        var best = k + 1
        for (j in maxOf(0, la - k)..cols) if (p1[j] < best) best = p1[j]
        prefix = best
        return full <= k || prefix <= k
    }

    companion object {
        /** Edits tolerated for a token of [length] characters: 0 up to 3, 1 up to 7, then 2. */
        fun maxEdits(length: Int): Int = when {
            length <= 3 -> 0
            length <= 7 -> 1
            else -> 2
        }

        /** Bit per letter a–z (other characters share bit 26): a cheap necessary test for "within k edits". */
        fun letterMask(s: String): Int {
            var m = 0
            for (c in s) m = m or (1 shl (if (c in 'a'..'z') c - 'a' else 26))
            return m
        }
    }
}
