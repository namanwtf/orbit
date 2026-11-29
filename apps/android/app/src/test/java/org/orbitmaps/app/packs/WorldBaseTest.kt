package org.orbitmaps.app.packs

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** Bundled files from memory: path -> bytes. Counts opens. */
class MemoryFiles(private val files: Map<String, ByteArray>) : BundledFiles {
    var opens = 0
        private set

    override fun open(path: String): InputStream? {
        opens++
        return files[path]?.let(::ByteArrayInputStream)
    }

    override fun list(dir: String): List<String> =
        files.keys.filter { it.startsWith("$dir/") && '/' !in it.removePrefix("$dir/") }.map { it.removePrefix("$dir/") }
}

fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

/** world-base.json as the Android build writes it into assets/world/. */
fun worldManifest(version: String, files: Map<String, Pair<String, ByteArray>>): String =
    """{"v":1,"version":"$version","built_at":"2026-12-01T04:41:00Z","maxzoom":7,"files":[""" +
        files.entries.joinToString(",") { (name, f) ->
            """{"kind":"${f.first}","name":"$name","bytes":${f.second.size},"sha256":"${sha256(f.second)}"}"""
        } + "]}"

class WorldBaseTest {
    private val tiles = ByteArray(5000) { (it % 251).toByte() }.also { "PMTiles".toByteArray().copyInto(it); it[7] = 3 }
    private val search = """{"v":2,"region":"world","items":[]}""".toByteArray()
    private val borders = """{"v":1,"source":"natural-earth","regions":[]}""".toByteArray()
    private lateinit var tmp: File

    private fun bundle(version: String = "20261201", extra: Map<String, ByteArray> = emptyMap()): MemoryFiles {
        val listed = mapOf(
            "world.pmtiles" to ("map" to tiles),
            "world-search.json" to ("search" to search),
            "world-borders.json" to ("borders" to borders),
        )
        return MemoryFiles(
            mapOf(
                "world/world-base.json" to worldManifest(version, listed).toByteArray(),
                "world/world.pmtiles" to tiles,
                "world/world-search.json" to search,
                "world/world-borders.json" to borders,
            ) + extra,
        )
    }

    @Before
    fun setUp() {
        tmp = File.createTempFile("world-base", "").apply { delete(); mkdirs() }
    }

    @After
    fun tearDown() {
        tmp.deleteRecursively()
    }

    @Test
    fun `no world base bundled`() {
        val w = WorldBase.detect(MemoryFiles(mapOf("styles/orbit-day.json" to "{}".toByteArray())))
        assertSame(WorldBase.NONE, w)
        assertFalse(w.available)
        assertNull(w.mapUrl)
        assertNull(w.search)
        assertNull(w.copyMapTo(MemoryFiles(emptyMap()), tmp))
    }

    @Test
    fun `bundled world base is detected`() {
        val w = WorldBase.detect(bundle())
        assertTrue(w.available)
        assertEquals("20261201", w.version)
        assertEquals("2026-12-01T04:41:00Z", w.builtAt)
        assertEquals(7, w.maxZoom)
        assertEquals("world/world.pmtiles", w.mapAsset)
        assertEquals("pmtiles://asset://world/world.pmtiles", w.mapUrl)
        assertEquals(tiles.size.toLong(), w.map!!.bytes)
        assertEquals("world/world-search.json", w.search!!.path)
        assertEquals("world/world-borders.json", w.borders!!.path)
        assertNotEquals(WorldBase.detect(bundle("20270101")).key, w.key)
    }

    @Test
    fun `files listed but not bundled are left out`() {
        val files = MemoryFiles(
            mapOf(
                "world/world-base.json" to worldManifest(
                    "1",
                    mapOf("world.pmtiles" to ("map" to tiles), "world-search.json" to ("search" to search)),
                ).toByteArray(),
                "world/world-search.json" to search,
            ),
        )
        val w = WorldBase.detect(files)
        assertFalse(w.available) // the map is missing: no world map
        assertNull(w.mapUrl)
        assertNotNull(w.search) // the index still works
    }

    @Test
    fun `an unreadable manifest means no world base`() {
        val files = MemoryFiles(mapOf("world/world-base.json" to "{not json".toByteArray(), "world/world.pmtiles" to tiles))
        assertSame(WorldBase.NONE, WorldBase.detect(files))
    }

    @Test
    fun `manifest names cannot leave the world directory`() {
        val json = """{"v":1,"version":"1","files":[{"kind":"map","name":"../secret.pmtiles","bytes":1,"sha256":"x"},
            {"kind":"map","name":".hidden","bytes":1,"sha256":"x"},{"kind":"other","name":"extra.bin","bytes":1}]}"""
        val w = WorldBase.parse(json.reader())
        assertEquals(listOf("extra.bin"), w.files.map { it.name })
        assertFalse(w.available)
    }

    @Test
    fun `unknown fields are skipped`() {
        val json = """{"v":1,"name":"world-base","version":20261201,"future":{"a":[1,2]},"maxzoom":6,
            "files":[{"kind":"map","name":"world.pmtiles","bytes":12,"sha256":"ab","gzip":{"name":"x"}}],"download_bytes":12}"""
        val w = WorldBase.parse(json.reader())
        assertEquals("20261201", w.version)
        assertEquals(6, w.maxZoom)
        assertEquals(12L, w.map!!.bytes)
    }

    @Test
    fun `map copy is made once per version and checked`() {
        val files = bundle()
        val w = WorldBase.detect(files)
        val copy = w.copyMapTo(files, tmp)!!
        assertTrue(copy.readBytes().contentEquals(tiles))
        assertEquals("pmtiles://file://${copy.absolutePath}", w.copiedMapUrl(files, tmp))
        val opens = files.opens
        assertEquals(copy, w.copyMapTo(files, tmp))
        assertEquals("an existing copy is not read again", opens, files.opens)

        // An app update brings a new world base: a new copy, the old one goes.
        val newer = ByteArray(6000) { 7 }.also { "PMTiles".toByteArray().copyInto(it); it[7] = 3 }
        val files2 = MemoryFiles(
            mapOf(
                "world/world-base.json" to worldManifest("20270101", mapOf("world.pmtiles" to ("map" to newer))).toByteArray(),
                "world/world.pmtiles" to newer,
            ),
        )
        val copy2 = WorldBase.detect(files2).copyMapTo(files2, tmp)!!
        assertNotEquals(copy, copy2)
        assertFalse(copy.exists())
        assertEquals(listOf(copy2.name, "${copy2.name}.ok"), tmp.list()!!.sorted())
    }

    @Test
    fun `a copy of the same size is used again only when its record matches world-base json`() {
        val files = bundle()
        val w = WorldBase.detect(files)
        val copy = w.copyMapTo(files, tmp)!!
        val stamp = File(tmp, "${copy.name}.ok")
        assertTrue(stamp.readText().contains("sha256=${sha256(tiles)}"))
        assertTrue(stamp.readText().contains("version=20261201"))

        // Another file of the same size under the same name, with no record (an interrupted copy): copied again.
        copy.writeBytes(ByteArray(tiles.size))
        stamp.delete()
        var opens = files.opens
        assertTrue(w.copyMapTo(files, tmp)!!.readBytes().contentEquals(tiles))
        assertEquals(opens + 1, files.opens)

        // A record of another build (same size, same name: a different SHA-256 or version): copied again.
        copy.writeBytes(ByteArray(tiles.size))
        stamp.writeText("version=20261201\nbytes=${tiles.size}\nsha256=${"0".repeat(64)}\n")
        opens = files.opens
        assertTrue(w.copyMapTo(files, tmp)!!.readBytes().contentEquals(tiles))
        assertEquals(opens + 1, files.opens)
        copy.writeBytes(ByteArray(tiles.size))
        stamp.writeText(stamp.readText().replace("version=20261201", "version=2026-12-01").replace("0".repeat(64), sha256(tiles)))
        assertTrue(w.copyMapTo(files, tmp)!!.readBytes().contentEquals(tiles))

        // The matching record: the copy is used as it is.
        opens = files.opens
        assertEquals(copy, w.copyMapTo(files, tmp))
        assertEquals(opens, files.opens)
    }

    @Test
    fun `a bundled map that does not match its manifest is not copied`() {
        val listed = mapOf("world.pmtiles" to ("map" to tiles))
        val files = MemoryFiles(
            mapOf(
                "world/world-base.json" to worldManifest("1", listed).toByteArray(),
                "world/world.pmtiles" to tiles.copyOf(100),
            ),
        )
        try {
            WorldBase.detect(files).copyMapTo(files, tmp)
            fail("expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("does not match"))
        }
        assertEquals(0, tmp.list()!!.size)
    }
}
