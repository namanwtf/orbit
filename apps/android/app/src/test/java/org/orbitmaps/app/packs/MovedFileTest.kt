package org.orbitmaps.app.packs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MovedFileTest {
    private fun file(name: String, digit: Char, url: String? = null, bytes: Long = 100) =
        PackFile(name, bytes, digit.toString().repeat(64), url = url)

    private val oldMap = file("delhi.pmtiles", 'a', "https://packs.example/delhi-aaaaaaaaaaaa.pmtiles")
    private val oldSearch = file("delhi-search.json", 'b', "https://packs.example/delhi-search-bbbbbbbbbbbb.json")

    private fun region(map: PackFile = oldMap, search: PackFile = oldSearch, superseded: List<String> = emptyList()) = RegionPack(
        id = "delhi", name = "Delhi NCR", bbox = listOf(76.8, 28.4, 77.4, 28.9), center = listOf(77.2, 28.6),
        version = "20261201", files = mapOf(PackKind.MAP to map, PackKind.SEARCH to search), country = "IN",
        supersededBy = superseded,
    )

    private fun manifest(vararg regions: RegionPack) = PackManifest(2, "2026-12-07T00:00:00Z", regions.toList())

    @Test
    fun goneMeansNotFoundOrGone() {
        assertTrue(MovedFile.isGone(404))
        assertTrue(MovedFile.isGone(410))
        assertFalse(MovedFile.isGone(403))
        assertFalse(MovedFile.isGone(503))
    }

    @Test
    fun aFileAtANewAddressRestartsFromTheNewEntry() {
        val newSearch = file("delhi-search.json", 'c', "https://packs.example/delhi-search-cccccccccccc.json")
        val fresh = region(search = newSearch)
        assertEquals(fresh, MovedFile.restartWith(region(), PackKind.SEARCH, manifest(fresh), update = false))
    }

    @Test
    fun aNewAddressWithTheSameChecksumAlsoRestarts() {
        val fresh = region(search = oldSearch.copy(url = "https://packs.example/elsewhere/delhi-search.json"))
        assertEquals(fresh, MovedFile.restartWith(region(), PackKind.SEARCH, manifest(fresh), update = true))
    }

    @Test
    fun theSameFileInTheNewListFails() {
        // Only another file changed: the one that is gone is named exactly as before.
        val fresh = region(map = file("delhi.pmtiles", 'd', "https://packs.example/delhi-dddddddddddd.pmtiles"))
        assertNull(MovedFile.restartWith(region(), PackKind.SEARCH, manifest(fresh), update = false))
        assertNull(MovedFile.restartWith(region(), PackKind.SEARCH, manifest(region()), update = false))
    }

    @Test
    fun noListNoRegionOrNoFileFails() {
        assertNull(MovedFile.restartWith(region(), PackKind.SEARCH, null, update = false))
        assertNull(MovedFile.restartWith(region(), PackKind.SEARCH, manifest(), update = false))
        val withoutSearch = region().copy(files = mapOf(PackKind.MAP to oldMap))
        assertNull(MovedFile.restartWith(region(), PackKind.SEARCH, manifest(withoutSearch), update = false))
        // A kind the download did not have.
        assertNull(MovedFile.restartWith(region(), PackKind.ROUTING, manifest(region(search = file("delhi-search.json", 'c'))), update = false))
    }

    @Test
    fun aSupersededRegionRestartsOnlyAnUpdate() {
        val fresh = region(search = file("delhi-search.json", 'c'), superseded = listOf("delhi-north", "delhi-south"))
        assertNull(MovedFile.restartWith(region(), PackKind.SEARCH, manifest(fresh), update = false))
        assertEquals(fresh, MovedFile.restartWith(region(), PackKind.SEARCH, manifest(fresh), update = true))
    }

    @Test
    fun replacedListsTheOldFilesTheNewEntryNamesDifferently() {
        val newSearch = file("delhi-search.json", 'c')
        val fresh = region(search = newSearch).copy(files = mapOf(PackKind.MAP to oldMap, PackKind.SEARCH to newSearch))
        assertEquals(mapOf(PackKind.SEARCH to oldSearch), MovedFile.replaced(region(), fresh))
        assertEquals(emptyMap<PackKind, PackFile>(), MovedFile.replaced(region(), region()))
        // A file the new entry no longer has counts as replaced.
        assertEquals(mapOf(PackKind.SEARCH to oldSearch), MovedFile.replaced(region(), region().copy(files = mapOf(PackKind.MAP to oldMap))))
    }
}
