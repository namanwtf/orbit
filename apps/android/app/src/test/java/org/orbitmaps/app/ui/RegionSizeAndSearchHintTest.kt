package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.orbitmaps.app.packs.PackFile
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.packs.StorageCheck
import org.orbitmaps.app.places.MapLinks

/**
 * One download size for a region everywhere (report F14: the welcome card said 30.3 MB, Offline
 * regions 61.9 MB), and the empty search list no longer points at chips that are hidden (F2).
 */
class RegionSizeAndSearchHintTest {
    private val sha = "c".repeat(64)

    private val amsterdam = RegionPack(
        id = "amsterdam", name = "Amsterdam", bbox = listOf(4.85, 52.345, 4.94, 52.395), center = listOf(4.89, 52.37), version = "1",
        files = mapOf(
            PackKind.MAP to PackFile("amsterdam.pmtiles", 30_000_000, sha),
            PackKind.SEARCH to PackFile("amsterdam-search.json", 6_900_000, sha, PackFile("amsterdam-search.json.gz", 1_300_000, sha)),
            PackKind.ROUTING to PackFile("amsterdam-valhalla.tar", 25_000_000, sha, PackFile("amsterdam-valhalla.tar.gz", 1_000_000, sha)),
        ),
    )

    @Test
    fun theListShowsTheDownloadSizeTheWelcomeCardShows() {
        val download = amsterdam.downloadBytesFor(PackKind.DEFAULT)
        val welcome = formatBytes(download) // ui/Onboarding: the offer's download size
        // Before the storage check has sized the region:
        val line = sizeLine("Netherlands", null, amsterdam)
        assertEquals("Netherlands · $welcome download · ${formatBytes(amsterdam.bytesFor(PackKind.DEFAULT))} on your phone", line)
        // On the phone: the map, the search index as its copy, the routing tiles about as large as their copy.
        assertEquals("Netherlands · 32.3 MB download · 32.6 MB on your phone", line)
        // And once it has: the same numbers.
        val need = StorageCheck.need(amsterdam, PackKind.DEFAULT, installed = null)
        assertEquals(line, sizeLine("Netherlands", need, amsterdam))
    }

    @Test
    fun withoutGzipCopiesThereIsOneSize() {
        val plain = amsterdam.copy(files = mapOf(PackKind.MAP to PackFile("a.pmtiles", 30_000_000, sha)))
        assertEquals("30.0 MB", sizeLine(null, null, plain))
    }

    @Test
    fun theEmptyListHintFitsTheScreen() {
        val hint = noResultsHint("Vondelpak", hasRegion = true)
        assertEquals(NO_RESULTS_HINT, hint)
        assertFalse(hint!!.contains("category below"))
        assertNull(noResultsHint("Vondelpak", hasRegion = false))
        // A typed link that cannot be read says why.
        assertEquals(MapLinks.OUT_OF_RANGE, noResultsHint("geo:95,200", hasRegion = true))
        assertEquals(MapLinks.SHORT_LINK, noResultsHint("https://maps.app.goo.gl/abc123", hasRegion = false))
    }
}
