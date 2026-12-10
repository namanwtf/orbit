package org.orbitmaps.search

import java.io.File
import java.lang.management.ManagementFactory
import java.lang.management.MemoryType
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * Time to the first result from a cold start, per pack index: CPU and wall time to make the index
 * searchable, peak heap meanwhile, then the first query and the following keystrokes. Run each
 * measurement in a fresh JVM (the first search also pays for class loading and the interpreter,
 * as on a phone that has just started the app):
 *
 *   java -cp build/classes/kotlin/main:build/classes/kotlin/test:build/resources/main:<kotlin-stdlib.jar> \
 *       org.orbitmaps.search.LoadProbe json amsterdam-search.json.gz benchmark/queries.json amsterdam
 *
 * The query set is a benchmark file (benchmark/queries.json, with the region to take, or
 * benchmark/delhi-ncr.json, benchmark/india.json); every query is typed key by key.
 */
object LoadProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        val mode = args[0]
        val file = File(args[1])
        if (mode == "write") {
            PackIndex.main(arrayOf(args[1], args[2]))
            return
        }
        if (mode == "hot") {
            // hot <file> <query>...: one query repeated, for a profiler
            val idx = if (file.name.endsWith(".bin")) PackIndex.open(file).index else reader(file).use { appIndex(it) }
            val near = LngLat(4.9, 52.37)
            for (q in args.drop(2)) {
                repeat(30) { idx.search(q, near, 10) }
                val t = System.nanoTime()
                repeat(100) { idx.search(q, near, 10) }
                println(String.format(Locale.ROOT, "[hot] %s: %.2f ms", q, (System.nanoTime() - t) / 100e6))
            }
            return
        }
        if (mode == "side") {
            // side <search json> <bin>: every row, its details, tags and loc as the JSON has them
            val text = reader(file).use { it.readText() }
            BinaryIndexTest.assertSameSide(text, PackIndex.open(File(args[2])))
            println("[side] ${file.name}: same rows, details, tags and loc")
            return
        }
        if (mode == "equiv") {
            equivalence(File(args[1]), File(args[2]), queries(File(args[3]), args.getOrNull(4)))
            return
        }
        val queries = queries(File(args[2]), args.getOrNull(3))
        val pools = ManagementFactory.getMemoryPoolMXBeans().filter { it.type == MemoryType.HEAP }
        val threads = ManagementFactory.getThreadMXBean()
        val os = ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
        val rt = Runtime.getRuntime()
        System.gc()
        val before = rt.totalMemory() - rt.freeMemory()
        pools.forEach { it.resetPeakUsage() }
        val cpu0 = threads.currentThreadCpuTime
        val proc0 = os.processCpuTime
        val t0 = System.nanoTime()
        val index = when (mode) {
            "json" -> reader(file).use { SearchIndex.read(it) }
            "bin" -> PackIndex.open(file).index
            else -> error("mode json|bin|write|equiv")
        }
        val openMs = (System.nanoTime() - t0) / 1e6
        val openCpuMs = (threads.currentThreadCpuTime - cpu0) / 1e6
        val openProcMs = (os.processCpuTime - proc0) / 1e6
        val openPeak = pools.sumOf { it.peakUsage.used } - before
        // the first query, key by key, as typed into a search box that just got focus
        val first = queries.first()
        val firstTimes = ArrayList<Double>()
        val cpu1 = threads.currentThreadCpuTime
        for (i in 1..first.query.length) {
            val t = System.nanoTime()
            index.search(first.query.substring(0, i), first.near, 10)
            firstTimes += (System.nanoTime() - t) / 1e6
        }
        val firstCpuMs = (threads.currentThreadCpuTime - cpu1) / 1e6
        // every other query, key by key, still cold (no warm-up pass)
        val cold = ArrayList<Double>()
        for (q in queries.drop(1)) for (i in 1..q.query.length) {
            val t = System.nanoTime()
            index.search(q.query.substring(0, i), q.near, 10)
            cold += (System.nanoTime() - t) / 1e6
        }
        val peak = pools.sumOf { it.peakUsage.used } - before
        System.gc()
        val kept = rt.totalMemory() - rt.freeMemory() - before
        // and once more, warm
        val warm = ArrayList<Double>()
        val slow = ArrayList<Pair<Double, String>>()
        for (q in queries) for (i in 1..q.query.length) {
            val t = System.nanoTime()
            index.search(q.query.substring(0, i), q.near, 10)
            warm += (System.nanoTime() - t) / 1e6
            slow += warm.last() to q.query.substring(0, i)
        }
        if (System.getProperty("probe.slow") != null) println(slow.sortedByDescending { it.first }.take(15).joinToString("\n") { String.format(Locale.ROOT, "  %.1f ms %s", it.first, it.second) })
        println(
            String.format(
                Locale.ROOT,
                "[load-probe] %s %s: %d entries, %d words | open: wall %.0f ms, cpu %.0f ms (process %.0f ms), heap peak %.1f MB | " +
                    "first query \"%s\" (%d keys): first key %.1f ms, all keys %.1f ms (cpu %.1f ms) | then %d keys cold p50 %.2f ms p95 %.2f ms max %.1f ms, " +
                    "warm p50 %.2f ms p95 %.2f ms | heap peak %.1f MB, kept %.1f MB (max heap %.0f MB)",
                mode, file.name, index.size, index.vocabularySize, openMs, openCpuMs, openProcMs, openPeak / 1e6,
                first.query, first.query.length, firstTimes.first(), firstTimes.sum(), firstCpuMs,
                cold.size, pct(cold, 0.5), pct(cold, 0.95), cold.maxOrNull() ?: 0.0,
                pct(warm, 0.5), pct(warm, 0.95), peak / 1e6, kept / 1e6, rt.maxMemory() / 1e6,
            ),
        )
    }

    /**
     * The JSON index built in memory against the binary one: every query key by key, and typed forms of
     * random names (whole, half, with a typo), near the benchmark origins and nowhere.
     */
    private fun equivalence(json: File, bin: File, queries: List<Query>) {
        val a = reader(json).use { appIndex(it) }
        val b = PackIndex.open(bin).index
        require(a.size == b.size && a.places == b.places && a.vocabularySize == b.vocabularySize) { "sizes differ" }
        val cases = ArrayList<Query>()
        for (q in queries) for (i in 1..q.query.length) cases += Query(q.query.substring(0, i), q.near)
        val rnd = java.util.Random(42)
        val nears = queries.mapNotNull { it.near }.distinct().ifEmpty { listOf(LngLat(a.data.lon(0), a.data.lat(0))) }
        repeat(1500) {
            val e = rnd.nextInt(a.size)
            val name = a.data.name(e)
            val near = if (rnd.nextBoolean()) null else nears[rnd.nextInt(nears.size)]
            cases += Query(name, near)
            cases += Query(name.take(maxOf(2, name.length / 2)), near)
            if (name.length > 5) {
                val i = 1 + rnd.nextInt(name.length - 3)
                cases += Query(name.substring(0, i) + name[i + 1] + name[i] + name.substring(i + 2), near)
                cases += Query(name.removeRange(i, i + 1), near)
            }
        }
        var diff = 0
        var hits = 0
        val t0 = System.nanoTime()
        for (q in cases) {
            val x = a.search(q.query, q.near, 10)
            val y = b.search(q.query, q.near, 10)
            hits += x.size
            if (x != y) {
                if (diff < 10) println("[equiv] differs: \"${q.query}\" near ${q.near}\n  json ${x.take(3)}\n  bin  ${y.take(3)}")
                diff++
            }
        }
        println("[equiv] ${json.name}: ${cases.size} searches, $hits hits, $diff differ (${(System.nanoTime() - t0) / 1_000_000} ms)")
        if (diff > 0) kotlin.system.exitProcess(1)
    }

    /** The index as the app builds it from a pack's search file (search/PlaceIndex): rows through [PackJson], no region. */
    fun appIndex(r: java.io.Reader): SearchIndex {
        val builder = SearchIndex.Builder()
        PackJson.read(r, object : PackJson.Sink {
            override fun row(index: Int, name: TextBuffer, kind: String, lon: Double, lat: Double, rank: Int, latin: String?, details: Map<*, *>?) {
                builder.add(name, kind, lon, lat, rank, latin)
            }
        })
        return builder.build()
    }

    private fun pct(s: List<Double>, p: Double): Double = if (s.isEmpty()) 0.0 else s.sorted()[minOf(s.size - 1, (p * s.size).toInt())]

    private fun reader(f: File) =
        if (f.name.endsWith(".gz")) GZIPInputStream(f.inputStream().buffered(1 shl 16), 1 shl 16).reader(Charsets.UTF_8)
        else f.reader(Charsets.UTF_8)

    class Query(val query: String, val near: LngLat?)

    /** The queries of a benchmark file: queries.json (of [region]) or a Delhi NCR / India set. */
    @Suppress("UNCHECKED_CAST")
    fun queries(file: File, region: String?): List<Query> {
        val root = file.reader(Charsets.UTF_8).use { JsonReader(it).nextValue() } as Map<String, Any?>
        if (root["origins"] != null) return NcrBenchmarkTest.cases(file).map { Query(it.query, it.near) }
        System.setProperty("orbit.benchmark", file.path)
        return Fixtures.benchmark().filter { region == null || it.region == region }.map { Query(it.query, it.near) }
    }
}
