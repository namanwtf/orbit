package org.orbitmaps.app.packs

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.routing.ValhallaConfigWriter
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random

class PackStoreTest {
    private lateinit var root: File
    private lateinit var server: TinyHttpServer
    private val files = HashMap<String, ByteArray>()
    private val http = OkHttpClient()

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun entry(name: String, body: ByteArray, sha256: String = sha(body)) =
        JSONObject().put("name", name).put("bytes", body.size).put("sha256", sha256)

    private fun publish(version: String = "20261101", tamperSearch: Boolean = false) {
        val map = files.getValue("amsterdam.pmtiles")
        val search = files.getValue("amsterdam-search.json")
        val feats = files.getValue("amsterdam-features.json")
        val region = JSONObject()
            .put("id", "amsterdam").put("name", "Amsterdam")
            .put("bbox", JSONArray(listOf(4.7, 52.27, 5.1, 52.46))).put("center", JSONArray(listOf(4.9, 52.365)))
            .put("version", version)
            .put(
                "files",
                JSONObject()
                    .put("map", entry("amsterdam.pmtiles", map))
                    .put("search", entry("amsterdam-search.json", search, if (tamperSearch) "0".repeat(64) else sha(search)))
                    .put("features", entry("amsterdam-features.json", feats))
                    .put("routing", entry("amsterdam-valhalla.tar", files.getValue("amsterdam-valhalla.tar"))),
            )
        files["packs.json"] = JSONObject().put("v", 2).put("generated", "2026-11-01T00:00:00Z")
            .put("regions", JSONArray().put(region)).toString().toByteArray()
    }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("packs").toFile()
        files["amsterdam.pmtiles"] = "PMTiles".toByteArray() + Random(1).nextBytes(300_000)
        files["amsterdam-search.json"] = """{"v":1,"region":"amsterdam","items":[["Amsterdam","city",4.89,52.37,100]]}""".toByteArray()
        files["amsterdam-features.json"] = """{"v":1,"items":[["camera",4.9,52.36,"","maxspeed=50"]]}""".toByteArray()
        // Not a real tile tar: the store only moves and verifies bytes.
        files["amsterdam-valhalla.tar"] = Random(2).nextBytes(2_048)
        publish()
        server = TinyHttpServer(files)
    }

    @After
    fun tearDown() {
        server.close()
        root.deleteRecursively()
    }

    @Test
    fun downloadsVerifiesAndLists() = runBlocking {
        val store = PackStore(root, http)
        val manifest = store.fetchManifest(server.baseUrl)
        val region = manifest.regions.single()
        assertEquals(PackKind.DEFAULT.sumOf { region.files.getValue(it).bytes }, region.bytesFor(PackKind.DEFAULT))
        var lastDone = 0L
        val installed = store.install(server.baseUrl, region, PackKind.DEFAULT) { done, _ -> lastDone = done }
        assertEquals(region.bytesFor(PackKind.DEFAULT), lastDone)
        assertTrue(installed.file(PackKind.MAP)!!.readBytes().contentEquals(files["amsterdam.pmtiles"]))
        // Routing data is part of the default download, with its Valhalla config next to it.
        val tar = installed.file(PackKind.ROUTING)
        assertNotNull("routing is downloaded by default", tar)
        val config = JSONObject(File(tar!!.parentFile, ValhallaConfigWriter.FILE_NAME).readText())
        assertEquals(tar.absolutePath, ValhallaConfigWriter.tileExtract(config))
        val listed = store.installed().single()
        assertEquals("amsterdam", listed.pack.id)
        assertEquals(PackKind.entries.toSet(), listed.pack.files.keys)
        assertTrue(store.delete("amsterdam"))
        assertTrue(store.installed().isEmpty())
    }

    @Test
    fun anUpdateKeepsTheRoutingConfig() = runBlocking {
        val store = PackStore(root, http)
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        files["amsterdam-search.json"] = """{"v":1,"items":[]}""".toByteArray()
        publish(version = "20261108")
        val updated = store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        assertTrue(File(updated.dir, ValhallaConfigWriter.FILE_NAME).isFile)
    }

    @Test
    fun aRegionWithoutRoutingGetsNoConfig() = runBlocking {
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        val installed = store.install(server.baseUrl, region, setOf(PackKind.MAP))
        assertNull(installed.file(PackKind.ROUTING))
        assertFalse(File(installed.dir, ValhallaConfigWriter.FILE_NAME).exists())
        assertFalse(server.requests.any { it.startsWith("amsterdam-valhalla.tar") })
    }

    @Test
    fun rejectsATamperedFile() = runBlocking {
        publish(tamperSearch = true)
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        try {
            store.install(server.baseUrl, region, PackKind.DEFAULT)
            fail("expected an integrity error")
        } catch (e: PackIntegrityException) {
            assertTrue(e.message!!.contains("amsterdam-search.json"))
        }
        val dir = File(root, "amsterdam")
        assertFalse(File(dir, "amsterdam-search.json").exists())
        assertFalse(File(dir, "amsterdam-search.json.part").exists())
        // Files verified before the failure are kept and recorded.
        assertNotNull(store.installed("amsterdam")?.file(PackKind.MAP))
    }

    @Test
    fun resumesAnInterruptedDownloadWithARangeRequest() = runBlocking {
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        server.truncate = "amsterdam.pmtiles" to 120_000
        try {
            store.install(server.baseUrl, region, PackKind.DEFAULT)
            fail("expected the connection drop to surface")
        } catch (_: java.io.IOException) {
        }
        val part = File(root, "amsterdam/amsterdam.pmtiles.part")
        assertTrue(part.length() in 1 until files.getValue("amsterdam.pmtiles").size)
        server.truncate = null
        store.install(server.baseUrl, region, PackKind.DEFAULT)
        assertTrue(server.requests.any { it.startsWith("amsterdam.pmtiles bytes=${part.length()}-") || it.startsWith("amsterdam.pmtiles bytes=") })
        assertTrue(File(root, "amsterdam/amsterdam.pmtiles").readBytes().contentEquals(files["amsterdam.pmtiles"]))
        assertFalse(part.exists())
    }

    @Test
    fun restartsWhenTheServerIgnoresRange() = runBlocking {
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        server.truncate = "amsterdam.pmtiles" to 50_000
        runCatching { store.install(server.baseUrl, region, PackKind.DEFAULT) }
        server.truncate = null
        server.ignoreRange = true
        store.install(server.baseUrl, region, PackKind.DEFAULT)
        assertTrue(File(root, "amsterdam/amsterdam.pmtiles").readBytes().contentEquals(files["amsterdam.pmtiles"]))
    }

    @Test
    fun anUpdateOnlyFetchesChangedFiles() = runBlocking {
        val store = PackStore(root, http)
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        files["amsterdam-search.json"] = """{"v":1,"items":[["Amsterdam Centraal","station",4.9,52.378,90]]}""".toByteArray()
        publish(version = "20261108")
        server.requests.clear()
        val updated = store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        assertEquals("20261108", updated.pack.version)
        assertEquals(listOf("packs.json", "amsterdam-search.json"), server.requests.toList())
        assertTrue(updated.file(PackKind.SEARCH)!!.readText().contains("Centraal"))
    }

    @Test
    fun deleteNeverLeavesTheRoot() {
        val store = PackStore(root, http)
        assertFalse(store.delete("../${root.name}"))
        assertTrue(root.exists())
    }

    @Test
    fun joinToleratesSlashes() {
        assertEquals("https://x/y/packs.json", PackStore.join("https://x/y", "packs.json"))
        assertEquals("https://x/y/packs.json", PackStore.join("https://x/y/ ", "packs.json"))
    }
}
