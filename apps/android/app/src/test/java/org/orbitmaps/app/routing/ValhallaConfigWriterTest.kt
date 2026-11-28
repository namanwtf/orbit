package org.orbitmaps.app.routing

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ValhallaConfigWriterTest {
    private lateinit var dir: File
    private lateinit var tar: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("orbit-routing").toFile()
        tar = File(dir, "amsterdam-valhalla.tar").apply { writeBytes(ByteArray(512)) }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun bundledDefaultsComeFromValhallaMobile() {
        val d = JSONObject(ValhallaConfigWriter.bundledDefaults())
        for (section in listOf("mjolnir", "loki", "thor", "odin", "meili", "service_limits")) assertTrue(section, d.has(section))
        assertTrue(d.getJSONObject("loki").getJSONArray("actions").toList().contains("route"))
    }

    @Test
    fun pointsTheBundledDefaultsAtThePackTar() {
        val defaults = JSONObject(ValhallaConfigWriter.bundledDefaults())
        val c = ValhallaConfigWriter.build(defaults, tar, File(dir, "valhalla-tiles"))
        val mjolnir = c.getJSONObject("mjolnir")
        assertEquals(tar.absolutePath, ValhallaConfigWriter.tileExtract(c))
        assertEquals(File(dir, "valhalla-tiles").absolutePath, mjolnir.getString("tile_dir"))
        assertEquals(ValhallaConfigWriter.MAX_CACHE_BYTES, mjolnir.getLong("max_cache_size"))
        assertFalse("no traffic tar in packs", mjolnir.has("traffic_extract"))
        assertFalse("no elevation in packs", c.getJSONObject("additional_data").has("elevation"))
        // The defaults themselves are not modified.
        assertEquals("/data/valhalla/tiles.tar", defaults.getJSONObject("mjolnir").getString("tile_extract"))
        // Everything else stays as Valhalla generated it (e.g. the alternates limit).
        assertEquals(
            defaults.getJSONObject("service_limits").getInt("max_alternates"),
            c.getJSONObject("service_limits").getInt("max_alternates"),
        )
    }

    @Test
    fun neverKeepsATileUrl() {
        val defaults = JSONObject(ValhallaConfigWriter.bundledDefaults())
        defaults.getJSONObject("mjolnir")
            .put("tile_url", "https://tiles.example.org/{tilePath}")
            .put("tile_url_gz", true)
            .put("tile_url_user_pw", "user:pw")
        val m = ValhallaConfigWriter.build(defaults, tar, dir).getJSONObject("mjolnir")
        assertFalse(m.has("tile_url"))
        assertFalse(m.has("tile_url_gz"))
        assertFalse(m.has("tile_url_user_pw"))
        // Nothing in the written config names a remote host.
        val text = File(ValhallaConfigWriter.write(tar, defaults.toString()).path).readText()
        assertFalse(text.contains("http://") || text.contains("https://"))
    }

    @Test
    fun writesNextToTheTarAndSkipsIdenticalRewrites() {
        val file = ValhallaConfigWriter.write(tar)
        assertEquals(File(dir, ValhallaConfigWriter.FILE_NAME), file)
        val text = file.readText()
        assertTrue("paths are not escaped", text.contains("\"${tar.absolutePath}\""))
        assertEquals(tar.absolutePath, ValhallaConfigWriter.tileExtract(JSONObject(text)))
        file.setLastModified(1_000_000L)
        ValhallaConfigWriter.write(tar)
        assertEquals("unchanged config is not rewritten", 1_000_000L, file.lastModified())
        assertFalse(File(dir, "${ValhallaConfigWriter.FILE_NAME}.tmp").exists())
    }

    @Test
    fun rewritesWhenTheTarMoves() {
        val first = ValhallaConfigWriter.write(tar).readText()
        val other = File(dir, "amsterdam-valhalla-v2.tar").apply { writeBytes(ByteArray(512)) }
        val second = ValhallaConfigWriter.write(other).readText()
        assertNotEquals(first, second)
        assertEquals(other.absolutePath, ValhallaConfigWriter.tileExtract(JSONObject(second)))
    }

    /**
     * With ORBIT_ROUTING_TAR set (e.g. infra/data/packs/amsterdam-valhalla.tar copied to a
     * scratch folder), writes the real config next to it so it can be checked with Valhalla's
     * own valhalla_service (see apps/android/README.md, "On-device routing").
     */
    @Test
    fun writesTheConfigForARealTar() {
        val path = System.getenv("ORBIT_ROUTING_TAR")
        org.junit.Assume.assumeTrue("ORBIT_ROUTING_TAR not set", path != null)
        val real = File(path!!)
        val config = ValhallaConfigWriter.write(real)
        println("wrote ${config.absolutePath} for ${real.length()} B of tiles")
        assertEquals(real.absolutePath, ValhallaConfigWriter.tileExtract(JSONObject(config.readText())))
    }

    private fun org.json.JSONArray.toList(): List<Any> = (0 until length()).map { get(it) }
}
