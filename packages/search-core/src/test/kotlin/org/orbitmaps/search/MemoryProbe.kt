package org.orbitmaps.search

import java.io.File
import java.lang.management.ManagementFactory
import java.lang.management.MemoryType
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * Loads a pack search index the way the app does (streaming, one file) and
 * reports load time, heap kept by the index, peak heap while loading and
 * query time. Run in its own JVM to check a heap limit:
 *
 *   java -Xmx96m -cp build/classes/kotlin/main:build/classes/kotlin/test:build/resources/main:<kotlin-stdlib.jar> \
 *       org.orbitmaps.search.MemoryProbe amsterdam-search.json.gz "vondelpark|dam sq" 4.8952,52.3702
 */
object MemoryProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        val file = File(args[0])
        val queries = args.getOrNull(1)?.split('|') ?: listOf("centraal")
        val near = args.getOrNull(2)?.split(',')?.map { it.toDouble() }?.let { LngLat(it[0], it[1]) }
        val pools = ManagementFactory.getMemoryPoolMXBeans().filter { it.type == MemoryType.HEAP }
        val rt = Runtime.getRuntime()
        System.gc()
        val before = rt.totalMemory() - rt.freeMemory()
        pools.forEach { it.resetPeakUsage() }
        // bytes this thread allocates while loading: the garbage that keeps a phone collecting (HotSpot only)
        val threads = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        val allocated0 = threads?.currentThreadAllocatedBytes ?: 0L
        val t0 = System.nanoTime()
        val reader = if (file.name.endsWith(".gz")) GZIPInputStream(file.inputStream().buffered(1 shl 16)).reader(Charsets.UTF_8)
        else file.reader(Charsets.UTF_8)
        val index = reader.use { SearchIndex.read(it) }
        val loadMs = (System.nanoTime() - t0) / 1e6
        val allocated = (threads?.currentThreadAllocatedBytes ?: 0L) - allocated0
        val peak = pools.sumOf { it.peakUsage.used }
        System.gc()
        val kept = rt.totalMemory() - rt.freeMemory() - before
        repeat(3) { for (q in queries) for (i in 1..q.length) index.search(q.substring(0, i), near, 10) }
        val times = ArrayList<Double>()
        var last = ""
        for (q in queries) for (i in 1..q.length) {
            val t = System.nanoTime()
            val hits = index.search(q.substring(0, i), near, 10)
            times += (System.nanoTime() - t) / 1e6
            if (i == q.length) last += "\n  \"$q\" → " + hits.take(3).joinToString(" · ") { it.name + " [" + it.kind + "]" }
        }
        times.sort()
        println(
            String.format(
                Locale.ROOT,
                "[memory] %s: %d entries, %d places, %d words | load %.0f ms, allocated %.0f MB | heap kept %.1f MB, peak while loading %.1f MB (max heap %.0f MB) | keystroke p50 %.2f ms, p95 %.2f ms, max %.2f ms%s",
                file.name, index.size, index.places, index.vocabularySize, loadMs, allocated / 1e6, kept / 1e6, peak / 1e6, rt.maxMemory() / 1e6,
                times[times.size / 2], times[minOf(times.size - 1, (times.size * 0.95).toInt())], times.last(), last,
            ),
        )
    }
}
