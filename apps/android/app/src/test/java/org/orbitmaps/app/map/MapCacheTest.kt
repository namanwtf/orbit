package org.orbitmaps.app.map

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MapCacheTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun sizeCountsOnlyTheCacheDatabaseAndItsSideFiles() {
        val dir = tmp.newFolder("files")
        tmp.newFile("files/mbgl-offline.db").writeBytes(ByteArray(4096))
        tmp.newFile("files/mbgl-offline.db-journal").writeBytes(ByteArray(512))
        // Saved places, tracks and a downloaded region sit next to it and are not part of the cache.
        tmp.newFolder("files", "places")
        tmp.newFile("files/places/places.json").writeBytes(ByteArray(10_000))
        tmp.newFolder("files", "packs", "delhi-ncr")
        tmp.newFile("files/packs/delhi-ncr/map.pmtiles").writeBytes(ByteArray(50_000))
        assertEquals(4096L + 512L, MapCache.size(dir))
        assertEquals(
            listOf("mbgl-offline.db", "mbgl-offline.db-journal", "mbgl-offline.db-wal", "mbgl-offline.db-shm"),
            MapCache.files(dir).map { it.name },
        )
    }

    @Test
    fun noCacheYetIsZero() {
        assertEquals(0L, MapCache.size(tmp.newFolder("empty")))
    }

    @Test
    fun resultSaysHowMuchWasFreedOrJustCleared() {
        assertEquals("Cleared. 12.3 MB freed.", MapCache.result(12_400_000, 100_000))
        assertEquals("Cleared. 41 kB freed.", MapCache.result(45_056, 4_096))
        // Nothing (or next to nothing) to free, or a file that did not shrink.
        assertEquals("Cleared.", MapCache.result(0, 0))
        assertEquals("Cleared.", MapCache.result(4_096, 4_096))
        assertEquals("Cleared.", MapCache.result(4_096, 8_192))
    }
}
