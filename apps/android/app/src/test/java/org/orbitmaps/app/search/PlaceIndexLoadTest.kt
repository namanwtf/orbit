package org.orbitmaps.app.search

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import java.io.File
import java.util.Locale

/**
 * Times loading a real region's place index the way the app does
 * ([PlaceIndex.read] on the installed, un-gzipped file): the Amsterdam pack's
 * has about 790,000 entries, most of them addresses, and is read when search
 * is first used. Prints each load's time and the heap the index keeps.
 *
 * Skipped unless a file is given (pack data is never part of the repository):
 *
 *   ./gradlew :app:testDebugUnitTest --tests '*PlaceIndexLoadTest' -Porbit.placeIndex=/path/to/amsterdam-search.json
 */
class PlaceIndexLoadTest {
    private val file = System.getProperty("orbit.placeIndex")?.let(::File)?.takeIf { it.isFile }

    @Test
    fun loadsALargeRegion() {
        assumeTrue("no -Porbit.placeIndex file", file != null)
        val rt = Runtime.getRuntime()
        var index: PlaceIndex? = null
        val times = (1..3).map {
            index = null
            System.gc()
            val before = rt.totalMemory() - rt.freeMemory()
            val t0 = System.nanoTime()
            index = PlaceIndex.read(file!!)
            val ms = (System.nanoTime() - t0) / 1e6
            System.gc()
            val kept = (rt.totalMemory() - rt.freeMemory() - before) / 1e6
            println(String.format(Locale.ROOT, "[place index] %s: load %d: %.0f ms, heap kept %.1f MB", file.name, it, ms, kept))
            ms
        }
        val idx = index!!
        println(
            String.format(
                Locale.ROOT, "[place index] %d entries, %d places, %d with categories; first load %.0f ms, best %.0f ms",
                idx.size, idx.places, idx.categories.size, times.first(), times.min(),
            ),
        )
        assertTrue(idx.size > 0)
        val near = idx.search("centre", null, 1).firstOrNull()?.let { LngLat(it.lon, it.lat) }
        println("[place index] \"centre\": " + idx.search("centre", near, 3).joinToString(" · ") { "${it.name} [${it.kind}]" })
    }
}
