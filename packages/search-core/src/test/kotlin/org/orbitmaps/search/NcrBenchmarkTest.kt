package org.orbitmaps.search

import java.io.File
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Delhi NCR benchmark (benchmark/delhi-ncr.json): what people in Delhi, Noida
 * and Gurgaon type, each from an origin, scored hit@1, hit@3 and hit@10 per
 * query group, with the time per keystroke.
 *
 * Runs on the real pack index when one is given (`-Porbit.ncrIndex=/path/to/
 * delhi-ncr-search.json[.gz]`, or infra/data/search/delhi-ncr.json when it has
 * been built) and is skipped otherwise; the committed extract
 * (src/test/resources/ncr-extract.json.gz, see [extract]) always runs.
 */
class NcrBenchmarkTest {

    class Expect(
        val name: String?,
        val exact: Boolean,
        val contains: String?,
        val kinds: Set<String>?,
        val at: LngLat?,
        val km: Double?,
    )

    class Case(val group: String, val query: String, val near: LngLat, val expect: List<Expect>, val holdout: Boolean = false)

    class Outcome(val case: Case, val position: Int, val top: List<SearchHit>)

    @Test
    fun realIndex() {
        val file = indexFile() ?: run {
            println("[ncr-benchmark] no Delhi NCR index (-Porbit.ncrIndex) — real-data benchmark skipped")
            return
        }
        val rt = Runtime.getRuntime()
        System.gc()
        val before = rt.totalMemory() - rt.freeMemory()
        val t0 = System.nanoTime()
        val index = open(file).use { SearchIndex.read(it) }
        val buildMs = (System.nanoTime() - t0) / 1e6
        System.gc()
        val heapMb = (rt.totalMemory() - rt.freeMemory() - before) / 1e6
        println(
            String.format(
                Locale.ROOT, "[ncr-benchmark] %s: %d entries, %d places, %d words, built in %.0f ms, ~%.0f MB heap",
                file.name, index.size, index.places, index.vocabularySize, buildMs, heapMb,
            ),
        )
        val outcomes = score(index, "full index", cases(), TAG)
        val min = System.getProperty("orbit.ncrMinHit3")?.toDouble() ?: MIN_HIT3_FULL
        val hit3 = outcomes.count { it.position in 1..3 }.toDouble() / outcomes.size
        assertTrue(hit3 >= min, "Delhi NCR hit@3 $hit3 < $min")
    }

    @Test
    fun committedExtract() {
        val stream = javaClass.getResourceAsStream("/ncr-extract.json.gz") ?: run {
            println("[ncr-benchmark] no committed extract — skipped")
            return
        }
        val index = GZIPInputStream(stream).reader(Charsets.UTF_8).use { SearchIndex.read(it) }
        val outcomes = score(index, "extract", cases(), TAG)
        val hit3 = outcomes.count { it.position in 1..3 }.toDouble() / outcomes.size
        assertTrue(hit3 >= MIN_HIT3_EXTRACT, "Delhi NCR extract hit@3 $hit3 < $MIN_HIT3_EXTRACT")
    }

    companion object {
        const val TAG = "ncr-benchmark"
        const val LIMIT = 10
        const val MIN_HIT3_FULL = 0.0
        const val MIN_HIT3_EXTRACT = 0.0

        /**
         * Types each case out key by key (the time per keystroke), then scores the full query by
         * the position of the first hit that meets one of its expectations; prints a report
         * prefixed [tag].
         */
        fun score(index: SearchIndex, title: String, cases: List<Case>, tag: String): List<Outcome> {
            repeat(3) { for (c in cases) typeOut(index, c, null) } // JIT warm-up
            val keystrokes = ArrayList<Double>()
            val full = ArrayList<Double>()
            val outcomes = cases.map { c ->
                typeOut(index, c, keystrokes)
                val t0 = System.nanoTime()
                val top = top(index, c.query, c.near)
                full += (System.nanoTime() - t0) / 1e6
                val pos = top.indexOfFirst { h -> c.expect.any { satisfies(h, it, c.near) } } + 1
                Outcome(c, pos, top)
            }
            report(title, outcomes, keystrokes, full, tag)
            return outcomes
        }

        /** What the app lists: up to 10 hits; address entries limited unless the query reads as an address (apps/android search/AddressQuery). */
        private fun top(index: SearchIndex, query: String, near: LngLat): List<SearchHit> {
            val hits = index.search(query, near, LIMIT * 3)
            if (looksLikeAddress(query)) return hits.take(LIMIT)
            var addresses = 0
            return hits.filter { it.kind != "address" || ++addresses <= 2 }.take(LIMIT)
        }

        private fun looksLikeAddress(query: String): Boolean {
            val words = query.trim().split(Regex("""[\s,]+""")).filter { it.isNotEmpty() }
            if (words.size < 2) return false
            if (words[0].length <= 2 && words[0].all { it.isLetter() } && words[1].all { it.isDigit() } && words.size >= 3) return true
            if (Regex("""^[A-Za-z]{0,2}[-/.]?\d+[A-Za-z]?(?:[-/]\d+[A-Za-z]?)?$""").matches(words[0])) return true
            return Regex("""\d+""").findAll(query).count() >= 2
        }

        private fun typeOut(index: SearchIndex, c: Case, lat: MutableList<Double>?) {
            for (i in 1..c.query.length) {
                val t0 = System.nanoTime()
                index.search(c.query.substring(0, i), c.near, LIMIT * 3)
                lat?.add((System.nanoTime() - t0) / 1e6)
            }
        }

        private fun report(title: String, outcomes: List<Outcome>, keystrokes: List<Double>, full: List<Double>, tag: String) {
            fun pct(s: List<Double>, p: Double) = s.sorted().let { it[minOf(it.size - 1, (p * it.size).toInt())] }
            fun line(name: String, os: List<Outcome>) = String.format(
                Locale.ROOT, "[$tag] %-10s %3d   hit@1 %5.1f %%   hit@3 %5.1f %%   hit@10 %5.1f %%",
                name, os.size,
                100.0 * os.count { it.position == 1 } / os.size,
                100.0 * os.count { it.position in 1..3 } / os.size,
                100.0 * os.count { it.position in 1..10 } / os.size,
            )
            println("[$tag] ---- $title ----")
            for ((g, os) in outcomes.groupBy { it.case.group }) println(line(g, os))
            println(line("all", outcomes))
            // queries written before looking at the data (benchmark "holdout": true)
            outcomes.filter { it.case.holdout }.takeIf { it.isNotEmpty() }?.let { println(line("holdout", it)) }
            println(
                String.format(
                    Locale.ROOT, "[$tag] latency: full query p50 %.2f ms, p95 %.2f ms, max %.2f ms; keystroke p50 %.2f ms, p95 %.2f ms, max %.2f ms (%d keystrokes)",
                    pct(full, 0.5), pct(full, 0.95), full.max(), pct(keystrokes, 0.5), pct(keystrokes, 0.95), keystrokes.max(), keystrokes.size,
                ),
            )
            for (o in outcomes) {
                if (o.position == 1) continue
                val mark = if (o.position == 0) "✗" else "#${o.position}"
                println(
                    "[$tag]   $mark [${o.case.group}] \"${o.case.query}\" → " +
                        o.top.take(3).joinToString(" · ") { h ->
                            h.name + (h.matchedName?.let { " ($it)" } ?: "") + " [${h.kind}, " +
                                String.format(Locale.ROOT, "%.1f km]", h.distanceM / 1000)
                        },
                )
            }
        }

        fun indexFile(): File? {
            System.getProperty("orbit.ncrIndex")?.let { p -> return File(p).takeIf { it.isFile } }
            val root = File(System.getProperty("orbit.repoRoot") ?: "../..")
            return listOf("infra/data/search/delhi-ncr.json", "infra/data/search/delhi-ncr.json.gz")
                .map { File(root, it) }.firstOrNull { it.isFile }
        }

        fun open(f: File) =
            if (f.name.endsWith(".gz")) GZIPInputStream(f.inputStream().buffered()).reader(Charsets.UTF_8)
            else f.reader(Charsets.UTF_8)

        fun benchmarkFile(): File = File(System.getProperty("orbit.ncrBenchmark") ?: "benchmark/delhi-ncr.json")

        @Suppress("UNCHECKED_CAST")
        fun cases(file: File = benchmarkFile()): List<Case> {
            val root = file.reader(Charsets.UTF_8).use { JsonReader(it).nextValue() } as Map<String, Any?>
            val origins = (root["origins"] as Map<String, List<Double>>).mapValues { LngLat(it.value[0], it.value[1]) }
            return (root["queries"] as List<Map<String, Any?>>).map { q ->
                val near = origins.getValue(q["from"] as String)
                Case(q["group"] as String, q["q"] as String, near, (q["expect"] as List<Any?>).map(::expectOf), q["holdout"] == true)
            }
        }

        @Suppress("UNCHECKED_CAST")
        private fun expectOf(v: Any?): Expect = when (v) {
            is String -> Expect(v, false, null, null, null, null)
            is Map<*, *> -> {
                val m = v as Map<String, Any?>
                val kinds = when (val k = m["kind"]) {
                    is String -> setOf(k)
                    is List<*> -> k.map { it as String }.toSet()
                    else -> null
                }
                Expect(
                    m["name"] as String?, m["exact"] == true, m["contains"] as String?, kinds,
                    (m["at"] as List<Double>?)?.let { LngLat(it[0], it[1]) }, m["km"] as Double?,
                )
            }
            else -> error("bad expectation $v")
        }

        fun satisfies(h: SearchHit, e: Expect, near: LngLat): Boolean {
            if (e.kinds != null && h.kind !in e.kinds) return false
            if (e.km != null) {
                val at = e.at ?: near
                if (SearchIndex.haversine(at.lon, at.lat, h.lon, h.lat) > e.km * 1000) return false
            }
            val names = listOfNotNull(h.name, h.matchedName).map { TextNormalizer.normalize(it) }
            if (e.name != null) {
                val want = TextNormalizer.normalize(e.name)
                if (names.none { it == want || (!e.exact && it.startsWith("$want ")) }) return false
            }
            if (e.contains != null) {
                val want = " ${TextNormalizer.normalize(e.contains)} "
                if (names.none { " $it ".contains(want) }) return false
            }
            return true
        }
    }
}
