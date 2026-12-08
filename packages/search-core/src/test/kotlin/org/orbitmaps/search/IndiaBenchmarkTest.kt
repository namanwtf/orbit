package org.orbitmaps.search

import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * India benchmark (benchmark/india.json): everyday Delhi NCR searches by kind of query (sector,
 * block and house addresses, metro, malls and landmarks, business parks, hospitals and colleges,
 * Hindi in Devanagari and Latin letters, abbreviations, PIN codes, typos and missing spaces),
 * scored like the Delhi NCR benchmark ([NcrBenchmarkTest]: same expectations, same list the app
 * shows, hit@1/3/10 per group).
 *
 * Runs on the Delhi NCR pack index (`-Porbit.ncrIndex=/path/to/delhi-ncr-search.json[.gz]`, or
 * infra/data/search/delhi-ncr.json when it has been built) and is skipped otherwise.
 */
class IndiaBenchmarkTest {

    @Test
    fun realIndex() {
        val file = NcrBenchmarkTest.indexFile() ?: run {
            println("[$TAG] no Delhi NCR index (-Porbit.ncrIndex) — real-data benchmark skipped")
            return
        }
        val index = NcrBenchmarkTest.open(file).use { SearchIndex.read(it) }
        println(String.format(Locale.ROOT, "[$TAG] %s: %d entries, %d places", file.name, index.size, index.places))
        val outcomes = NcrBenchmarkTest.score(index, "full index", NcrBenchmarkTest.cases(benchmarkFile()), TAG)
        val min = System.getProperty("orbit.indiaMinHit3")?.toDouble() ?: 0.0
        val hit3 = outcomes.count { it.position in 1..3 }.toDouble() / outcomes.size
        assertTrue(hit3 >= min, "India hit@3 $hit3 < $min")
    }

    /** The set itself: enough queries of every kind, each with an expectation, from a known origin. */
    @Test
    fun setCoversEveryKindOfQuery() {
        val cases = NcrBenchmarkTest.cases(benchmarkFile())
        assertTrue(cases.size >= 80, "only ${cases.size} queries")
        val groups = cases.groupingBy { it.group }.eachCount()
        for (g in GROUPS) assertTrue((groups[g] ?: 0) >= 4, "group $g has ${groups[g] ?: 0} queries")
        assertTrue(groups.keys.all { it in GROUPS }, "unknown group in ${groups.keys}")
        assertTrue(cases.all { it.expect.isNotEmpty() })
        assertTrue(cases.map { it.query.lowercase(Locale.ROOT) }.toSet().size == cases.size, "a query is listed twice")
    }

    companion object {
        const val TAG = "india-benchmark"
        val GROUPS = setOf(
            "sector", "block", "metro", "landmark", "business", "health-edu", "hindi", "abbrev", "pin", "typo",
        )

        fun benchmarkFile(): File = File(System.getProperty("orbit.indiaBenchmark") ?: "benchmark/india.json")
    }
}
