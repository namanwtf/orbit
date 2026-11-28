package org.orbitmaps.search

import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The public query benchmark (benchmark/queries.json): top-3 hit rate and
 * per-keystroke latency. Runs on the committed fixture always, and on real
 * pack indexes in infra/data/search when they have been built (skipped
 * otherwise). Targets from docs/strategy.md: ≥ 90 % top-3, ≤ 50 ms p95 per
 * keystroke on ~100k entries.
 */
class BenchmarkTest {
    private val cases = Fixtures.benchmark()
    private val minHitRate = System.getProperty("orbit.minHitRate")?.toDouble() ?: 0.9

    private class Result(val hits: Int, val total: Int, val misses: List<String>, val latenciesMs: DoubleArray) {
        val rate get() = if (total == 0) 1.0 else hits.toDouble() / total
    }

    private fun run(index: SearchIndex, cases: List<Fixtures.Case>): Result {
        // warm up the JIT, then measure every keystroke of every query
        repeat(2) { for (c in cases) typeOut(index, c, null) }
        val lat = ArrayList<Double>()
        var hits = 0
        val misses = ArrayList<String>()
        for (c in cases) {
            val top = typeOut(index, c, lat)
            if (top.any { h -> c.expect.any { Fixtures.satisfies(h, it) } }) hits++
            else misses += "  ✗ [${c.region}] \"${c.query}\" → ${top.joinToString { it.name + (it.matchedName?.let { m -> " ($m)" } ?: "") }}" +
                "   (want ${c.expect.joinToString(" | ")})"
        }
        return Result(hits, cases.size, misses, lat.toDoubleArray())
    }

    /** Types the query one character at a time; returns the top 3 for the full query. */
    private fun typeOut(index: SearchIndex, c: Fixtures.Case, lat: MutableList<Double>?): List<SearchHit> {
        var last = emptyList<SearchHit>()
        for (i in 1..c.query.length) {
            val t0 = System.nanoTime()
            last = index.search(c.query.substring(0, i), c.near, 3)
            lat?.add((System.nanoTime() - t0) / 1e6)
        }
        return last
    }

    private fun report(title: String, index: SearchIndex, r: Result, loadMs: Double?) {
        val s = r.latenciesMs.sortedArray()
        fun pct(p: Double) = if (s.isEmpty()) 0.0 else s[minOf(s.size - 1, (p * s.size).toInt())]
        println(
            String.format(
                Locale.ROOT,
                "[search-benchmark] %s: top-3 %d/%d = %.1f %%  |  %d entries, %d places, %d words%s  |  keystroke p50 %.2f ms, p95 %.2f ms, max %.2f ms (%d keystrokes)",
                title, r.hits, r.total, r.rate * 100, index.size, index.places, index.vocabularySize,
                loadMs?.let { String.format(Locale.ROOT, ", built in %.0f ms", it) } ?: "",
                pct(0.5), pct(0.95), s.lastOrNull() ?: 0.0, s.size,
            ),
        )
        r.misses.forEach(::println)
    }

    @Test
    fun fixtureBenchmark() {
        val fixtureCases = cases.filter { it.region == "fixture" }
        assertTrue(fixtureCases.size >= 40, "fixture benchmark has ${fixtureCases.size} queries")
        val r = run(Fixtures.fixture, fixtureCases)
        report("fixture", Fixtures.fixture, r, null)
        assertTrue(r.rate >= 0.95, "fixture top-3 hit rate ${r.rate}")
    }

    @Test
    fun realPackIndexes() {
        val dir = Fixtures.dataDir
        if (dir == null) {
            println("[search-benchmark] no pack indexes in infra/data/search — real-data benchmark skipped")
            return
        }
        val files = Fixtures.regionFiles(dir).associateBy { it.name.removeSuffix(".json") }
        val merged = SearchIndex.Builder()
        var total = 0
        var hits = 0
        for ((region, file) in files) {
            val regionCases = cases.filter { it.region == region }
            val t0 = System.nanoTime()
            val index = SearchIndex.Builder().addJson(file.reader(Charsets.UTF_8)).build()
            val loadMs = (System.nanoTime() - t0) / 1e6
            merged.addJson(file.reader(Charsets.UTF_8))
            if (regionCases.isEmpty()) {
                println("[search-benchmark] $region: ${index.size} entries, no benchmark queries")
                continue
            }
            val r = run(index, regionCases)
            report(region, index, r, loadMs)
            total += r.total
            hits += r.hits
        }
        if (total == 0) return
        val rate = hits.toDouble() / total
        println(String.format(Locale.ROOT, "[search-benchmark] real data overall: top-3 %d/%d = %.1f %%", hits, total, rate * 100))
        // all packs loaded at once (a phone with several regions)
        val all = merged.build()
        val r = run(all, cases.filter { it.region in files.keys })
        report("all packs merged", all, r, null)
        assertTrue(rate >= minHitRate, "real-data top-3 hit rate $rate < $minHitRate (set -Porbit.minHitRate to change)")
    }

    private fun build100k(): Pair<SearchIndex, Int> {
        val b = SearchIndex.Builder()
        val dir = Fixtures.dataDir
        if (dir != null) for (f in Fixtures.regionFiles(dir)) b.addJson(f.reader(Charsets.UTF_8))
        b.addJson(javaClass.getResourceAsStream("/fixture-index.json")!!.reader(Charsets.UTF_8))
        val real = b.size
        Synthetic.fill(b, 100_000 - real)
        return b.build() to real
    }

    /** Latency on a 100k-entry index: real indexes when present, padded with synthetic names. */
    @Test
    fun latencyAt100kEntries() {
        val rt = Runtime.getRuntime()
        System.gc()
        val before = rt.totalMemory() - rt.freeMemory()
        val t0 = System.nanoTime()
        val (index, real) = build100k()
        val buildMs = (System.nanoTime() - t0) / 1e6
        System.gc()
        val heapMb = (rt.totalMemory() - rt.freeMemory() - before) / 1e6
        println(String.format(Locale.ROOT, "[search-benchmark] 100k index: ~%.0f MB heap (rough, after GC)", heapMb))
        // every query of every region is typed, one keystroke at a time; only latency counts here
        val r = run(index, cases)
        val s = r.latenciesMs.sortedArray()
        val p95 = s[minOf(s.size - 1, (0.95 * s.size).toInt())]
        println(
            String.format(
                Locale.ROOT,
                "[search-benchmark] latency at 100k entries (%d real + %d synthetic, %d words, built in %.0f ms): keystroke p50 %.2f ms, p95 %.2f ms, max %.2f ms (%d keystrokes)",
                real, index.size - real, index.vocabularySize, buildMs, s[s.size / 2], p95, s.last(), s.size,
            ),
        )
        assertTrue(p95 <= 50.0, "p95 per keystroke $p95 ms > 50 ms")
    }
}

/** Deterministic place-like names on several continents, for load tests. */
object Synthetic {
    private val syllables = listOf(
        "ka", "ra", "mo", "li", "ten", "dor", "va", "su", "bel", "an", "gro", "ne", "pur", "sha", "ti", "ma",
        "lin", "ost", "berg", "ham", "ville", "dam", "ko", "na", "ji", "ro", "ze", "ul", "vik", "sen",
    )
    private val generic = listOf(
        "Street", "Road", "Avenue", "Straat", "Strasse", "Weg", "Nagar", "Park", "Station", "Market",
        "Plein", "Lane", "Square", "Gracht", "Marg", "Colony", "Bazaar", "Plaza", "Rua", "Calle",
    )
    private val kinds = listOf("road" to 30, "shop" to 25, "food" to 30, "amenity" to 25, "office" to 35, "area" to 70, "park" to 55, "stop" to 35)
    private val centers = listOf(4.9 to 52.37, 77.2 to 28.6, 139.7 to 35.68, 36.82 to -1.29, -46.63 to -23.55, -99.13 to 19.43)

    fun fill(b: SearchIndex.Builder, count: Int) {
        val rnd = Random(42)
        repeat(maxOf(0, count)) {
            val word = buildString {
                repeat(2 + rnd.nextInt(3)) { append(syllables[rnd.nextInt(syllables.size)]) }
            }.replaceFirstChar { it.uppercase() }
            val name = when (rnd.nextInt(4)) {
                0 -> word
                1 -> "$word ${generic[rnd.nextInt(generic.size)]}"
                2 -> "${generic[rnd.nextInt(generic.size)]} $word"
                else -> "$word ${syllables[rnd.nextInt(syllables.size)].replaceFirstChar { it.uppercase() }}${syllables[rnd.nextInt(syllables.size)]} ${rnd.nextInt(1, 200)}"
            }
            val (kind, rank) = kinds[rnd.nextInt(kinds.size)]
            val (cx, cy) = centers[rnd.nextInt(centers.size)]
            b.add(name, kind, cx + rnd.nextDouble(-0.3, 0.3), cy + rnd.nextDouble(-0.3, 0.3), rank)
        }
    }
}
