package org.orbitmaps.app.packs

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

class ValhallaTilesTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("tiles").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    /** Write [tar] in chunks of [chunk] bytes (as the inflating download hands them over). */
    private fun split(tar: ByteArray, chunk: Int = 1000, out: File = dir): ValhallaTiles.Result {
        val t = ValhallaTiles(out)
        var i = 0
        while (i < tar.size) {
            val n = minOf(chunk, tar.size - i)
            t.write(tar, i, n)
            i += n
        }
        return t.finish().also { t.close() }
    }

    private fun tilesIn(d: File) = d.walkTopDown().filter { it.isFile }.map { it.relativeTo(d).invariantSeparatorsPath }.sorted().toList()

    @Test
    fun everyTileIsKeptCompressedWithItsExactBytes() {
        val entries = TileTars.valhallaLike()
        for (chunk in listOf(1, 511, 512, 513, 4096, 1 shl 20)) {
            val out = File(dir, "c$chunk")
            val r = split(TileTars.tar(entries), chunk, out)
            assertTrue(r.problem, r.ok)
            assertEquals(4, r.tiles)
            assertEquals(entries.drop(1).sumOf { it.second.size.toLong() }, r.tileBytes)
            assertEquals(15_000L, r.largestTile)
            // index.bin only serves the tar: left out.
            assertEquals(listOf("0/003/196.gph.gz", "1/051/304.gph.gz", "2/000/820/099.gph.gz", "2/000/820/100.gph.gz"), tilesIn(out))
            for ((name, bytes) in entries.drop(1)) {
                assertTrue("$name at chunk $chunk", TileTars.gunzip(File(out, "$name.gz").readBytes()).contentEquals(bytes))
            }
            assertEquals(15_000L, ValhallaTiles.largestTile(out))
        }
    }

    @Test
    fun plainUstarAndNamesWithADotSlashToo() {
        val entries = TileTars.valhallaLike().drop(1).map { (n, b) -> "./$n" to b }
        val r = split(TileTars.tar(entries, pax = false))
        assertTrue(r.problem, r.ok)
        assertEquals(4, r.tiles)
        assertTrue(File(dir, "2/000/820/099.gph.gz").isFile)
    }

    @Test
    fun aPaxPathNamesTheNextEntry() {
        val record = TileTars.paxRecord("path", "2/000/820/101.gph")
        val data = ByteArray(700) { it.toByte() }
        val tar = TileTars.header("PaxHeaders/x", record.size.toLong(), 'x') + record + ByteArray(512 - record.size) +
            TileTars.header("short-name-in-ustar", data.size.toLong(), '0') + data + ByteArray(1024 - data.size) + ByteArray(1024)
        val r = split(tar)
        assertTrue(r.problem, r.ok)
        assertTrue(TileTars.gunzip(File(dir, "2/000/820/101.gph.gz").readBytes()).contentEquals(data))
    }

    @Test
    fun anEndWithoutZeroBlocksIsFine() {
        val r = split(TileTars.tar(TileTars.valhallaLike(), end = false))
        assertTrue(r.problem, r.ok)
    }

    @Test
    fun whatIsNotATileTarIsReportedNeverThrown() {
        // Random bytes (the pack store keeps such a file as it is).
        assertFalse(split(Random(1).nextBytes(10_000)).ok)
        // A cut tar.
        val tar = TileTars.tar(TileTars.valhallaLike())
        assertEquals("the tar ends inside an entry", split(tar.copyOf(2_000), out = File(dir, "cut")).problem)
        // No tiles at all.
        assertEquals("no tiles in the tar", split(TileTars.tar(listOf("index.bin" to ByteArray(96))), out = File(dir, "none")).problem)
        // The same tile twice: which one would Valhalla read?
        val twice = TileTars.valhallaLike().drop(1).let { it + it.take(1) }
        assertFalse(split(TileTars.tar(twice), out = File(dir, "twice")).ok)
        // A bad checksum.
        val bad = tar.copyOf().also { it[150] = '7'.code.toByte() }
        assertFalse(split(bad, out = File(dir, "bad")).ok)
    }

    @Test
    fun namesOutsideTheTileLayoutAreNeverWritten() {
        val sneaky = listOf(
            "../../evil.gph" to ByteArray(10),
            "/etc/2/000/820/099.gph" to ByteArray(10),
            "2/000/820/099.gph/../../x.gph" to ByteArray(10),
            "9/000/820/099.gph" to ByteArray(10),
            "2/0000/820/099.gph" to ByteArray(10),
            "readme.txt" to ByteArray(10),
            "2/000/820/098.gph" to ByteArray(10),
        )
        val r = split(TileTars.tar(sneaky), out = File(dir, "inside"))
        assertTrue(r.problem, r.ok)
        assertEquals(1, r.tiles)
        assertEquals(listOf("2/000/820/098.gph.gz"), tilesIn(File(dir, "inside")))
        assertEquals(listOf("inside"), dir.list()!!.toList())
    }

    @Test
    fun paxRecordsAreParsed() {
        val data = TileTars.paxRecord("path", "a/b") + TileTars.paxRecord("mtime", "1.5")
        assertEquals(mapOf("path" to "a/b", "mtime" to "1.5"), ValhallaTiles.paxRecords(data))
        assertEquals(emptyMap<String, String>(), ValhallaTiles.paxRecords("garbage".toByteArray()))
    }

    /**
     * A real tile extract, when given: -Porbit.routingTar=/path/to/<region>-valhalla.tar. Every tile comes
     * out with the tar's bytes; prints what the folder takes against the tar.
     */
    @Test
    fun aRealTileExtractSplitsByteForByte() {
        val tarFile = System.getProperty("orbit.routingTar")?.let(::File)?.takeIf { it.isFile }
        assumeTrue("no -Porbit.routingTar file", tarFile != null)
        val out = File(dir, "real")
        val t0 = System.nanoTime()
        val splitter = ValhallaTiles(out)
        tarFile!!.inputStream().buffered().use { it.copyTo(splitter, 64 * 1024) }
        val r = splitter.finish()
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue(r.problem, r.ok)
        // Byte for byte: walk the tar again and compare every tile with its compressed copy.
        var checked = 0
        tarFile.inputStream().buffered().use { input ->
            val header = ByteArray(512)
            var paxPath: String? = null
            while (input.readNBytes(header, 0, 512) == 512 && header.any { it != 0.toByte() }) {
                val size = String(header, 124, 11).trim('\u0000', ' ').toLong(8)
                val name = paxPath ?: String(header, 0, 100).trimEnd('\u0000')
                val data = input.readNBytes(size.toInt())
                input.skipNBytes((512 - size % 512) % 512)
                when (header[156].toInt().toChar()) {
                    'x' -> { paxPath = ValhallaTiles.paxRecords(data)["path"]; continue }
                    else -> paxPath = null
                }
                if (!ValhallaTiles.TILE.matches(name.removePrefix("./"))) continue
                assertTrue(name, TileTars.gunzip(File(out, name.removePrefix("./") + ".gz").readBytes()).contentEquals(data))
                checked++
            }
        }
        assertEquals(r.tiles, checked)
        val stored = PackFiles.sizeOf(out)
        println("[tiles] ${tarFile.name}: ${r.tiles} tiles, tar ${tarFile.length()} B, tiles ${r.tileBytes} B, folder $stored B (level ${ValhallaTiles.LEVEL}), largest tile ${r.largestTile} B, $ms ms")
    }
}
