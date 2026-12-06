package org.orbitmaps.app.search

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Heap the app keeps for real pack search indexes, when given (skipped otherwise):
 *
 *     ORBIT_SEARCH_INDEXES=/path/a.json,/path/b.json ./gradlew testDebugUnitTest --tests '*PlaceIndexMemoryRealDataTest*'
 *
 * Loads each file the way the app does ([PlaceIndex.read]: the text index, the
 * details table and the category candidates) and prints the entries, the load
 * time and the heap kept after a GC (rough: one JVM, measured between loads).
 * Used to choose infra/scripts/build_search_index.py's Overture row limit.
 */
class PlaceIndexMemoryRealDataTest {
    @Test
    fun heapPerIndex() {
        val files = System.getenv("ORBIT_SEARCH_INDEXES")?.split(',')?.map { File(it.trim()) }?.filter { it.isFile }.orEmpty()
        assumeTrue("ORBIT_SEARCH_INDEXES not set", files.isNotEmpty())
        val rt = Runtime.getRuntime()
        for (f in files) {
            System.gc()
            val before = rt.totalMemory() - rt.freeMemory()
            val t0 = System.nanoTime()
            val idx = PlaceIndex.read(f)
            val ms = (System.nanoTime() - t0) / 1e6
            System.gc()
            val kept = rt.totalMemory() - rt.freeMemory() - before
            println(
                String.format(
                    Locale.ROOT, "[index-memory] %s: %d entries, %d category candidates, load %.0f ms, heap kept %.1f MB",
                    f.name, idx.size, idx.categories.size, ms, kept / 1e6,
                ),
            )
            check(idx.size > 0)
        }
    }
}
