package org.orbitmaps.app.packs

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/**
 * The store-side map-update delta fast path end to end (over [TinyHttpServer], the repo's test HTTP
 * infra): install a region, "rebuild" it so the new manifest's map carries a `delta` whose base is the
 * installed map's SHA-256, and the store downloads the small delta, rebuilds the new map locally byte
 * for byte, and updates region.json — never fetching the whole map. And it always falls back to the full
 * map: when the delta 404s, when the blob does not check out, and when the base does not match.
 *
 * OLD/NEW/delta come from the repo's own Python tool ([gen_delta_fixture.py]) so the bytes the store
 * rebuilds are a genuine OLD->NEW delta, the same fixtures [PmTilesDeltaTest] proves apply against.
 */
class PackStoreDeltaTest {
    private lateinit var root: File
    private lateinit var server: TinyHttpServer
    private val files = HashMap<String, ByteArray>()
    private val http = OkHttpClient()

    private val mapName = "region.pmtiles"
    private val deltaName = "region.pmtiles.pmd"

    private lateinit var oldMap: ByteArray
    private lateinit var newMap: ByteArray
    private lateinit var deltaBytes: ByteArray

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun hexResource(name: String): ByteArray {
        val hex = javaClass.getResource("/packs-delta/$name")!!.readText().filter { !it.isWhitespace() }
        return ByteArray(hex.length / 2) { ((hex[it * 2].digitToInt(16) shl 4) or hex[it * 2 + 1].digitToInt(16)).toByte() }
    }

    private fun entry(name: String): JSONObject {
        val body = files.getValue(name)
        return JSONObject().put("name", name).put("bytes", body.size).put("sha256", sha(body))
    }

    /** Publish the region with [mapBody] as its map, with a `delta` entry whose base is [base] when [delta]. */
    private fun publish(mapBody: ByteArray, delta: Boolean, base: String = sha(oldMap)) {
        files[mapName] = mapBody
        val map = entry(mapName)
        if (delta) {
            files[deltaName] = deltaBytes
            map.put(
                "delta",
                JSONObject().put("name", deltaName).put("bytes", deltaBytes.size).put("sha256", sha(deltaBytes)).put("base", base),
            )
        }
        val region = JSONObject()
            .put("id", "region").put("name", "Region")
            .put("bbox", JSONArray(listOf(0.0, 0.0, 1.0, 1.0))).put("center", JSONArray(listOf(0.5, 0.5)))
            .put("version", "20261211")
            .put("files", JSONObject().put("map", map))
        files["packs.json"] = JSONObject().put("v", 2).put("generated", "2026-12-11T00:00:00Z")
            .put("regions", JSONArray().put(region)).toString().toByteArray()
    }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("packs-delta").toFile()
        oldMap = hexResource("old.hex")
        newMap = hexResource("new.hex")
        deltaBytes = hexResource("delta.hex")
        publish(oldMap, delta = false)
        server = TinyHttpServer(files)
    }

    @After
    fun tearDown() {
        server.close()
        root.deleteRecursively()
    }

    private suspend fun region(store: PackStore) = store.fetchManifest(server.baseUrl).regions.single()
    private fun dirFiles() = File(root, "region").list()!!.sorted()
    private fun paths() = server.requests.map { it.substringBefore(' ') }

    /** Install the OLD map, and check it is the byte-for-byte old fixture. */
    private fun installOld(store: PackStore) = runBlocking {
        val installed = store.install(server.baseUrl, region(store), setOf(PackKind.MAP))
        assertArrayEquals(oldMap, installed.file(PackKind.MAP)!!.readBytes())
    }

    @Test
    fun theDeltaItselfParsesOnlyOnTheMap() = runBlocking {
        publish(newMap, delta = true)
        val region = region(PackStore(root, http))
        val d = region.files.getValue(PackKind.MAP).delta
        assertNotNull(d)
        assertEquals(deltaName, d!!.name)
        assertEquals(deltaBytes.size.toLong(), d.bytes)
        assertEquals(sha(oldMap), d.base)
        // Round-trips through region.json.
        assertEquals(d, PackFile.fromJson(region.files.getValue(PackKind.MAP).toJson(), PackKind.MAP).delta)
    }

    @Test
    fun updatesViaTheDeltaWithoutDownloadingTheWholeMap() {
        val store = PackStore(root, http)
        installOld(store)

        // Rebuild: the new manifest's map carries a delta against the installed map.
        publish(newMap, delta = true)
        server.requests.clear()
        var lastDone = 0L
        var lastTotal = 0L
        val updated = runBlocking {
            store.install(server.baseUrl, region(store), setOf(PackKind.MAP)) { done, total ->
                assertTrue("$done of $total", done <= total)
                lastDone = done
                lastTotal = total
            }
        }
        // The delta was fetched; the full map was not.
        assertTrue("delta fetched", paths().contains(deltaName))
        assertFalse("full map not fetched", paths().contains(mapName))
        // Progress is budgeted against the full map size and reaches it.
        assertEquals(newMap.size.toLong(), lastTotal)
        assertEquals(lastTotal, lastDone)
        // The stored map is byte-identical to the full new map.
        assertArrayEquals(newMap, updated.file(PackKind.MAP)!!.readBytes())
        // region.json now describes the new map; the old version and the delta are gone, nothing half-written.
        val listed = store.installed("region")!!
        assertEquals(sha(newMap), listed.pack.files.getValue(PackKind.MAP).sha256)
        assertArrayEquals(newMap, listed.file(PackKind.MAP)!!.readBytes())
        assertFalse(dirFiles().any { it.endsWith(".part") || it.endsWith(".pmd") })
        assertEquals(1, dirFiles().count { it.endsWith(".pmtiles") })
        // Installing again changes nothing (map already up to date: no file is fetched).
        val again = runBlocking { region(store) }
        server.requests.clear()
        runBlocking { store.install(server.baseUrl, again, setOf(PackKind.MAP)) }
        assertTrue(server.requests.toString(), server.requests.isEmpty())
    }

    @Test
    fun fallsBackToTheFullMapWhenTheDeltaIs404() {
        val store = PackStore(root, http)
        installOld(store)
        publish(newMap, delta = true)
        server.statusFor[deltaName] = 404
        server.requests.clear()
        val updated = runBlocking { store.install(server.baseUrl, region(store), setOf(PackKind.MAP)) }
        // It tried the delta, then downloaded the whole map.
        assertTrue("delta tried", paths().contains(deltaName))
        assertTrue("full map fetched", paths().contains(mapName))
        assertArrayEquals(newMap, updated.file(PackKind.MAP)!!.readBytes())
        assertFalse(dirFiles().any { it.endsWith(".part") || it.endsWith(".pmd") })
    }

    @Test
    fun fallsBackToTheFullMapWhenTheDeltaBlobIsCorrupt() {
        val store = PackStore(root, http)
        installOld(store)
        publish(newMap, delta = true)
        // The manifest still advertises the real delta's sha, but the server sends a tampered blob.
        files[deltaName] = deltaBytes.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0x55).toByte() }
        server.requests.clear()
        val updated = runBlocking { store.install(server.baseUrl, region(store), setOf(PackKind.MAP)) }
        assertTrue("delta tried", paths().contains(deltaName))
        assertTrue("full map fetched", paths().contains(mapName))
        assertArrayEquals(newMap, updated.file(PackKind.MAP)!!.readBytes())
        assertFalse(dirFiles().any { it.endsWith(".part") || it.endsWith(".pmd") })
    }

    @Test
    fun ignoresTheDeltaWhenItsBaseIsNotTheInstalledMap() {
        val store = PackStore(root, http)
        installOld(store)
        // A delta against some other base: the store must not even fetch it.
        publish(newMap, delta = true, base = sha(newMap))
        server.requests.clear()
        val updated = runBlocking { store.install(server.baseUrl, region(store), setOf(PackKind.MAP)) }
        assertFalse("delta not fetched", paths().contains(deltaName))
        assertTrue("full map fetched", paths().contains(mapName))
        assertArrayEquals(newMap, updated.file(PackKind.MAP)!!.readBytes())
    }

    @Test
    fun aFirstDownloadNeverUsesADelta() {
        // No installed region yet; even though the manifest carries a delta, a first install fetches the map.
        publish(newMap, delta = true)
        val store = PackStore(root, http)
        val installed = runBlocking { store.install(server.baseUrl, region(store), setOf(PackKind.MAP)) }
        assertFalse("delta not fetched on a first download", paths().contains(deltaName))
        assertTrue("full map fetched", paths().contains(mapName))
        assertArrayEquals(newMap, installed.file(PackKind.MAP)!!.readBytes())
        assertNull(store.incomplete().firstOrNull())
    }

    @Test
    fun aHalfDownloadedDeltaResumes() {
        val store = PackStore(root, http)
        installOld(store)
        publish(newMap, delta = true)
        // First attempt on a flaky network: the delta connection drops part way through, AND the full-map
        // fallback is unavailable (a retryable 503), so the whole install fails and the half delta is kept.
        server.truncate = deltaName to (deltaBytes.size / 2)
        server.statusFor[mapName] = 503
        runCatching { runBlocking { store.install(server.baseUrl, region(store), setOf(PackKind.MAP)) } }
        val part = File(root, "region/$deltaName.part")
        assertTrue("partial delta kept", part.isFile && part.length() in 1 until deltaBytes.size.toLong())
        // The old map is still in place, untouched.
        assertArrayEquals(oldMap, store.installed("region")!!.file(PackKind.MAP)!!.readBytes())
        val saved = part.length()
        // Second attempt, network back: the delta resumes from where it stopped and rebuilds the new map.
        server.truncate = null
        server.statusFor.remove(mapName)
        server.requests.clear()
        val updated = runBlocking { store.install(server.baseUrl, region(store), setOf(PackKind.MAP)) }
        assertTrue("resumed with a Range request", server.requests.any { it == "$deltaName bytes=$saved-" })
        assertFalse("full map not fetched", paths().contains(mapName))
        assertArrayEquals(newMap, updated.file(PackKind.MAP)!!.readBytes())
        assertFalse(dirFiles().any { it.endsWith(".part") || it.endsWith(".pmd") })
    }
}
