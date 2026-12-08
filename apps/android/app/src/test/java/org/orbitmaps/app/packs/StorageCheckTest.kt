package org.orbitmaps.app.packs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class StorageCheckTest {
    private fun sha(c: Char) = c.toString().repeat(64)

    private val region = RegionPack(
        id = "amsterdam", name = "Amsterdam",
        bbox = listOf(4.7, 52.27, 5.1, 52.46), center = listOf(4.9, 52.365), version = "2",
        files = mapOf(
            PackKind.MAP to PackFile("amsterdam.pmtiles", 30_000_000, sha('a')),
            PackKind.SEARCH to PackFile("amsterdam-search.json", 6_000_000, sha('b'), PackFile("amsterdam-search.json.gz", 1_500_000, sha('c'))),
            PackKind.ROUTING to PackFile("amsterdam-valhalla.tar", 30_000_000, sha('d'), PackFile("amsterdam-valhalla.tar.gz", 9_000_000, sha('e'))),
        ),
    )

    @Test
    fun aNewRegionNeedsEveryFilePlusTheLargestCompressedCopy() {
        val n = StorageCheck.need(region, PackKind.DEFAULT, installed = null)
        assertEquals(3, n.files.size)
        assertEquals(30_000_000L + 1_500_000 + 9_000_000, n.downloadBytes)
        // Kept compact: the search index as its copy, the routing tiles compressed one by one.
        val tiles = CompactStorage.installedBytes(PackKind.ROUTING, region.files.getValue(PackKind.ROUTING))
        assertEquals(30_000_000L + 1_500_000 + tiles, n.installedBytes)
        // The routing copy is held while its tiles are split out; the search copy is what is kept.
        assertEquals(n.installedBytes + 9_000_000, n.peakBytes)
    }

    @Test
    fun onlyRequestedKinds() {
        val n = StorageCheck.need(region, setOf(PackKind.MAP), installed = null)
        assertEquals(setOf(PackKind.MAP), n.files.keys)
        assertEquals(30_000_000L, n.peakBytes)
    }

    @Test
    fun anUpdateOnlyCountsChangedFiles() {
        val dir = Files.createTempDirectory("installed").toFile()
        try {
            // Installed: the same map (present, right size), an older routing tar.
            val map = File(dir, "amsterdam.pmtiles")
            java.io.RandomAccessFile(map, "rw").use { it.setLength(30_000_000) }
            File(dir, "amsterdam-valhalla.tar").writeBytes(ByteArray(10))
            val old = region.copy(
                version = "1",
                files = mapOf(
                    PackKind.MAP to region.files.getValue(PackKind.MAP),
                    PackKind.ROUTING to PackFile("amsterdam-valhalla.tar", 10, sha('f')),
                ),
            )
            val n = StorageCheck.need(region, PackKind.DEFAULT, InstalledRegion(old, dir))
            assertEquals(setOf(PackKind.SEARCH, PackKind.ROUTING), n.files.keys)
            assertEquals(1_500_000L + 9_000_000, n.downloadBytes)
            // A map file that is missing on disk is fetched again even if region.json lists it.
            map.delete()
            assertTrue(PackKind.MAP in StorageCheck.need(region, PackKind.DEFAULT, InstalledRegion(old, dir)).files)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun bytesAlreadyDownloadedAreNotNeededAgain() {
        val n = StorageCheck.need(region, PackKind.DEFAULT, installed = null, partialBytes = 5_000_000)
        assertEquals(StorageCheck.need(region, PackKind.DEFAULT, installed = null).peakBytes - 5_000_000, n.peakBytes)
    }

    @Test
    fun keepsAMargin() {
        val n = StorageCheck.need(region, PackKind.DEFAULT, installed = null)
        val required = n.peakBytes + StorageCheck.MARGIN_BYTES
        assertEquals(StorageVerdict.Enough, StorageCheck.check(n, required))
        val short = StorageCheck.check(n, required - 1)
        assertTrue(short is StorageVerdict.NotEnough)
        short as StorageVerdict.NotEnough
        assertEquals(1L, short.shortBy)
        assertEquals(required, short.requiredBytes)
    }

    @Test
    fun nothingToDownloadAlwaysFits() {
        assertEquals(StorageVerdict.Enough, StorageCheck.check(SpaceNeed(emptyMap(), 0, 0, 0), 0))
    }

    @Test
    fun theMessageSaysHowMuchToFree() {
        val v = StorageVerdict.NotEnough(requiredBytes = 175_000_000, availableBytes = 95_000_000)
        val m = StorageCheck.message("Amsterdam", v, PackDownloads::formatSize)
        assertEquals(
            "Not enough storage for Amsterdam: it needs 175.0 MB free and the phone has 95.0 MB. Free up 80.0 MB and try again.",
            m,
        )
    }
}
