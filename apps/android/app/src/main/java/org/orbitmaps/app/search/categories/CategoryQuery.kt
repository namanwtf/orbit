package org.orbitmaps.app.search.categories

import java.text.Normalizer
import java.util.Locale

/**
 * Reads a search-box query that asks for a category near the user ("atm",
 * "ATMs", "pharmacy near me", "petrol pump nearby"), so the box can open the
 * list of the nearest ones, the way the chips used to. Only a query that is
 * the category's word and nothing else (after the "near me" words) matches:
 * "Apollo Pharmacy" or "ATM Street" stay ordinary place searches.
 */
object CategoryQuery {
    /** Words around the category that only say "near me": dropped before matching. */
    private val FILLER = listOf(
        "near me", "nearby", "near by", "near here", "around me", "around here", "close to me", "close by", "closeby",
        "nearest", "closest", "find", "show", "open now", "a", "an", "the", "any", "me", "near",
    ).sortedByDescending { it.length }

    private val WORDS: Map<String, SearchCategory> = buildMap {
        fun add(cat: SearchCategory, vararg words: String) {
            for (w in words) put(normalize(w), cat)
        }
        for (cat in SearchCategory.entries) add(cat, cat.label, cat.placeLabel, cat.plural)
        add(SearchCategory.FUEL, "petrol", "petrol pump", "petrol station", "gas station", "filling station", "fuel pump", "diesel")
        add(SearchCategory.EV_CHARGING, "ev charger", "ev charging station", "charger", "charging point", "electric charging", "ev")
        add(SearchCategory.PARKING, "car park", "parking lot", "parking garage", "car parking")
        add(SearchCategory.FOOD, "restaurant", "fast food", "food court", "place to eat", "eat")
        add(SearchCategory.COFFEE, "coffee shop", "cafe", "coffee")
        add(SearchCategory.TOILETS, "toilet", "public toilet", "restroom", "washroom", "bathroom", "wc", "loo")
        add(SearchCategory.ATM, "cash machine", "cashpoint", "cash point", "atm machine")
        add(SearchCategory.PHARMACY, "chemist", "drugstore", "drug store", "medical store", "medical shop")
        add(SearchCategory.HOSPITAL, "emergency room")
        add(SearchCategory.SUPERMARKET, "grocery", "groceries", "grocery store")
        add(SearchCategory.POLICE, "police")
        add(SearchCategory.COWORKING, "co working", "coworking space")
    }

    /** The category [query] asks for, or null for an ordinary search. */
    fun match(query: String): SearchCategory? {
        var q = normalize(query)
        if (q.isEmpty()) return null
        WORDS[q]?.let { return it }
        // Drop the "near me" words wherever they are, then try the rest.
        var changed = true
        while (changed) {
            changed = false
            for (f in FILLER) {
                val next = " $q ".replace(" $f ", " ").trim()
                if (next != q) {
                    q = next
                    changed = true
                }
            }
        }
        if (q.isEmpty()) return null
        return WORDS[q] ?: singular(q)?.let { WORDS[it] }
    }

    /** "pharmacies" → "pharmacy", "atms" → "atm", "petrol pumps" → "petrol pump"; null when there is no plural ending. */
    private fun singular(q: String): String? = when {
        q.endsWith("ies") && q.length > 4 -> q.dropLast(3) + "y"
        q.endsWith("es") && WORDS.containsKey(q.dropLast(2)) -> q.dropLast(2)
        q.endsWith("s") && q.length > 2 -> q.dropLast(1)
        else -> null
    }

    /** Lower case, accents off ("café" → "cafe"), anything but letters and digits as one space. */
    private fun normalize(s: String): String {
        val plain = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return plain.lowercase(Locale.ROOT).replace('-', ' ').replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    }
}
