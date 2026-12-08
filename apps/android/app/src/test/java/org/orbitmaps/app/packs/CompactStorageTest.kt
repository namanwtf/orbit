package org.orbitmaps.app.packs

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

class CompactStorageTest {
    private val sha = "53a3f2a6b676e8a4187309f1a25446038ce924652b2ef4e97b3ab163eb1d2b67"
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("compact").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun file(name: String, bytes: Long, gzBytes: Long? = null) =
        PackFile(name, bytes, sha, gzBytes?.let { PackFile("$name.gz", it, sha) })

    // The published Amsterdam pack (packs-latest, 2026-12-08).
    private val map = file("amsterdam.pmtiles", 18_428_045)
    private val search = file("amsterdam-search.json", 52_633_547, 5_853_996)
    private val features = file("amsterdam-features.json", 940_206, 210_071)
    private val routing = file("amsterdam-valhalla.tar", 45_178_880, 15_334_187)

    @Test
    fun filesWithACopyAreKeptCompact() {
        assertEquals(PackStorage.PLAIN, CompactStorage.choose(PackKind.MAP, map))
        assertEquals(PackStorage.GZIP, CompactStorage.choose(PackKind.SEARCH, search))
        assertEquals(PackStorage.GZIP, CompactStorage.choose(PackKind.FEATURES, features))
        assertEquals(PackStorage.TILES, CompactStorage.choose(PackKind.ROUTING, routing))
        // Without a copy: as published.
        assertEquals(PackStorage.PLAIN, CompactStorage.choose(PackKind.SEARCH, search.copy(gzip = null)))
        assertEquals(PackStorage.PLAIN, CompactStorage.choose(PackKind.ROUTING, routing.copy(gzip = null)))
        // The map is read in place: never compressed, even if a copy were listed.
        assertEquals(PackStorage.PLAIN, CompactStorage.choose(PackKind.MAP, map.copy(gzip = PackFile("amsterdam.pmtiles.gz", 1, sha))))
    }

    @Test
    fun namesPerForm() {
        assertEquals("amsterdam-search.json.gz", CompactStorage.storedName(PackKind.SEARCH, search, PackStorage.GZIP))
        assertEquals("amsterdam-valhalla.53a3f2a6b676e8a4.tiles", CompactStorage.storedName(PackKind.ROUTING, routing, PackStorage.TILES))
        assertEquals("amsterdam-valhalla.tar", CompactStorage.storedName(PackKind.ROUTING, routing, PackStorage.PLAIN))
        assertEquals(PackStore.storedName(PackKind.MAP, map), CompactStorage.storedName(PackKind.MAP, map, PackStorage.PLAIN))
        for (s in PackStorage.entries) assertEquals(s, PackStorage.fromKey(s.key))
        assertEquals(PackStorage.PLAIN, PackStorage.fromKey(null))
        assertEquals(PackStorage.PLAIN, PackStorage.fromKey("zstd"))
    }

    @Test
    fun amsterdamFitsInFiftyMegabytesOnThePhone() {
        val region = RegionPack(
            "amsterdam", "Amsterdam", listOf(4.7, 52.27, 5.1, 52.46), listOf(4.9, 52.365), "20261204",
            mapOf(PackKind.MAP to map, PackKind.SEARCH to search, PackKind.FEATURES to features, PackKind.ROUTING to routing),
        )
        // As published, uncompressed: 117 MB. Kept compact: the copies' sizes, the tiles about 5 % over theirs.
        assertEquals(117_180_678L, PackKind.DEFAULT.sumOf { region.files.getValue(it).bytes })
        val tiles = CompactStorage.installedBytes(PackKind.ROUTING, routing)
        assertTrue(tiles in 15_334_187L..17_000_000L)
        assertEquals(18_428_045L + 5_853_996 + 210_071 + tiles, region.bytesFor(PackKind.DEFAULT))
        assertTrue(region.bytesFor(PackKind.DEFAULT) < 50_000_000)
        // Never more than the plain file.
        assertEquals(1_000L, CompactStorage.installedBytes(PackKind.ROUTING, file("x-valhalla.tar", 1_000, 990)))
    }

    @Test
    fun packFilesReadPlainAndGzipAlike() {
        val text = "{\"v\":3,\"items\":[]}"
        val plain = File(dir, "a.json").apply { writeText(text) }
        val gz = File(dir, "a.json.gz").apply {
            writeBytes(ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(text.toByteArray()) } }.toByteArray())
        }
        assertEquals(text, PackFiles.readText(plain))
        assertEquals(text, PackFiles.readText(gz))
        assertEquals(text.length.toLong(), PackFiles.contentLength(plain))
        assertEquals(text.length.toLong(), PackFiles.contentLength(gz))
        val empty = File(dir, "empty").apply { writeBytes(ByteArray(0)) }
        assertEquals("", PackFiles.readText(empty))
        assertEquals(0L, PackFiles.contentLength(empty))
    }

    @Test
    fun sizesAndRemovalOfFolders() {
        val folder = File(dir, "x.tiles/2/000").apply { mkdirs() }
        File(folder, "1.gph.gz").writeBytes(ByteArray(300))
        File(folder, "2.gph.gz").writeBytes(ByteArray(200))
        assertEquals(500L, PackFiles.sizeOf(File(dir, "x.tiles")))
        assertTrue(PackFiles.remove(File(dir, "x.tiles")))
        assertFalse(File(dir, "x.tiles").exists())
        assertTrue(PackFiles.remove(File(dir, "missing")))
    }

    @Test
    fun regionJsonRoundTripsTheForm() {
        val stored = routing.copy(name = "amsterdam-valhalla.53a3f2a6b676e8a4.tiles", stored = PackStorage.TILES)
        assertEquals(stored, PackFile.fromJson(stored.toJson()))
        assertEquals("tiles", stored.toJson().getString("stored"))
        // Kept as its copy: stored under the copy's own name, the copy still listed.
        val gz = search.copy(name = "amsterdam-search.json.gz", stored = PackStorage.GZIP)
        assertEquals(gz, PackFile.fromJson(gz.toJson()))
        // Plain files write no "stored" (region.json as older versions wrote it).
        assertFalse(map.toJson().has("stored"))
        assertEquals(PackStorage.PLAIN, PackFile.fromJson(map.toJson()).stored)
    }
}
