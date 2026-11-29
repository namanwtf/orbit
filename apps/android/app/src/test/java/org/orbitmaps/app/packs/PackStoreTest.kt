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
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import kotlin.random.Random

class PackStoreTest {
    private lateinit var root: File
    private lateinit var server: TinyHttpServer
    private val files = HashMap<String, ByteArray>()
    private val http = OkHttpClient()

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** Gzip copies listed in the manifest: file name → (copy name, copy bytes as served). */
    private val copies = HashMap<String, Pair<String, ByteArray>>()

    private fun entry(name: String, body: ByteArray, sha256: String = sha(body)) =
        JSONObject().put("name", name).put("bytes", body.size).put("sha256", sha256).also { o ->
            copies[name]?.let { (gzName, gz) -> o.put("gzip", JSONObject().put("name", gzName).put("bytes", gz.size).put("sha256", sha(gz))) }
        }

    private fun gzip(b: ByteArray): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(b) } }.toByteArray()

    /** Publish a gzip copy of [name] (or of [content]) and list it in the manifest. */
    private fun publishCopy(name: String, content: ByteArray = files.getValue(name), served: ByteArray = gzip(content)) {
        files["$name.gz"] = served
        copies[name] = "$name.gz" to served
        publish()
    }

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
        // Files verified before the failure are kept and recorded, but the region is not installed.
        assertNotNull(store.stored("amsterdam")?.file(PackKind.MAP))
        assertNull(store.installed("amsterdam"))
    }

    @Test
    fun aFailedFirstDownloadIsIncompleteUntilRetried() = runBlocking {
        publish(tamperSearch = true)
        val store = PackStore(root, http)
        runCatching { store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT) }
        // Not installed: not listed, not used for the map; listed as incomplete with what is missing.
        assertTrue(store.installed().isEmpty())
        val partial = store.incomplete().single()
        assertFalse(partial.complete)
        assertEquals(setOf(PackKind.SEARCH, PackKind.FEATURES, PackKind.ROUTING), partial.pending)
        assertEquals(setOf(PackKind.MAP), partial.pack.files.keys)
        assertTrue(JSONObject(File(root, "amsterdam/region.json").readText()).has("pending"))

        // Retry continues: the verified map is not fetched again.
        publish()
        server.requests.clear()
        val installed = store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        assertTrue(installed.complete)
        assertFalse(server.requests.any { it.startsWith("amsterdam.pmtiles") })
        assertEquals(PackKind.DEFAULT, store.installed("amsterdam")!!.pack.files.keys)
        assertTrue(store.incomplete().isEmpty())
        assertFalse(JSONObject(File(root, "amsterdam/region.json").readText()).has("pending"))
    }

    @Test
    fun aFirstDownloadIsIncompleteFromItsFirstByte() = runBlocking {
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        server.truncate = "amsterdam.pmtiles" to 50_000
        runCatching { store.install(server.baseUrl, region, PackKind.DEFAULT) }
        assertNull(store.installed("amsterdam"))
        assertEquals(PackKind.DEFAULT, store.stored("amsterdam")!!.pending)
        assertTrue(store.partialBytes("amsterdam") > 0)
        // Cancel of a new region removes every byte of it.
        assertTrue(store.discardPartial("amsterdam", wasInstalled = false) > 0)
        assertFalse(File(root, "amsterdam").exists())
        assertTrue(store.stored().isEmpty())
    }

    @Test
    fun anInterruptedUpdateKeepsTheInstalledVersion() = runBlocking {
        val store = PackStore(root, http)
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        files["amsterdam.pmtiles"] = "PMTiles".toByteArray() + Random(7).nextBytes(300_000)
        files["amsterdam-features.json"] = """{"v":1,"items":[]}""".toByteArray()
        publish(version = "20261108")
        val v2 = store.fetchManifest(server.baseUrl).regions.single()
        server.truncate = "amsterdam-features.json" to 5
        runCatching { store.install(server.baseUrl, v2, PackKind.DEFAULT) }
        // Still installed and usable, still at the old version (the update stays offered)…
        val mid = store.installed("amsterdam")!!
        assertEquals("20261101", mid.pack.version)
        assertTrue(store.incomplete().isEmpty())
        // …with the new map already in, and the old features file still there.
        assertEquals(v2.files[PackKind.MAP], mid.pack.files[PackKind.MAP])
        assertTrue(mid.file(PackKind.MAP)!!.readBytes().contentEquals(files["amsterdam.pmtiles"]))
        assertNotNull(mid.file(PackKind.FEATURES))
        assertEquals(PackKind.DEFAULT, mid.pack.files.keys)
        // The update continues with what is left.
        server.truncate = null
        server.requests.clear()
        val done = store.install(server.baseUrl, v2, PackKind.DEFAULT)
        // (It may resume the few bytes it had with a Range request.)
        assertEquals(1, server.requests.size)
        assertTrue(server.requests.single().startsWith("amsterdam-features.json"))
        assertEquals("20261108", store.installed("amsterdam")!!.pack.version)
        assertTrue(done.file(PackKind.FEATURES)!!.readBytes().contentEquals(files["amsterdam-features.json"]))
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

    /** Routing tiles compress well (repetitive records); random bytes would not. */
    private fun compressibleTar(size: Int = 400_000): ByteArray {
        val r = Random(3)
        return ByteArray(size) { i -> if (i % 48 < 40) (i % 48).toByte() else r.nextInt(4).toByte() }
    }

    private fun dirFiles() = File(root, "amsterdam").list()!!.sorted()

    @Test
    fun downloadsTheGzipCopyAndStoresThePlainFile() = runBlocking {
        files["amsterdam-valhalla.tar"] = compressibleTar()
        publishCopy("amsterdam-search.json")
        publishCopy("amsterdam-valhalla.tar")
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        val tar = region.files.getValue(PackKind.ROUTING)
        assertEquals("amsterdam-valhalla.tar.gz", tar.gzip!!.name)
        assertTrue(tar.gzip!!.bytes * 3 < tar.bytes)
        assertTrue(region.downloadBytesFor(PackKind.DEFAULT) < region.bytesFor(PackKind.DEFAULT))
        var lastDone = 0L
        var lastTotal = 0L
        val installed = store.install(server.baseUrl, region, PackKind.DEFAULT) { done, total ->
            assertTrue("progress $done of $total", done in lastDone..total)
            lastDone = done
            lastTotal = total
        }
        assertEquals(region.downloadBytesFor(PackKind.DEFAULT), lastTotal)
        assertEquals(lastTotal, lastDone)
        // The copies came over the network, the plain files were never asked for…
        assertTrue(server.requests.contains("amsterdam-valhalla.tar.gz"))
        assertTrue(server.requests.contains("amsterdam-search.json.gz"))
        assertFalse(server.requests.contains("amsterdam-valhalla.tar"))
        // …and what is stored is the plain file, nothing compressed left behind.
        assertTrue(installed.file(PackKind.ROUTING)!!.readBytes().contentEquals(files["amsterdam-valhalla.tar"]))
        assertTrue(installed.file(PackKind.SEARCH)!!.readBytes().contentEquals(files["amsterdam-search.json"]))
        assertEquals(
            listOf("amsterdam-features.json", "amsterdam-search.json", "amsterdam-valhalla.tar", "amsterdam.pmtiles", "region.json", ValhallaConfigWriter.FILE_NAME).sorted(),
            dirFiles(),
        )
        assertEquals(tar, store.installed("amsterdam")!!.pack.files[PackKind.ROUTING])
        // An update with the same files fetches nothing.
        server.requests.clear()
        store.install(server.baseUrl, region, PackKind.DEFAULT)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun resumesAnInterruptedGzipDownload() = runBlocking {
        files["amsterdam-valhalla.tar"] = Random(4).nextBytes(300_000) // incompressible: a long copy
        publishCopy("amsterdam-valhalla.tar")
        val gz = files.getValue("amsterdam-valhalla.tar.gz")
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        server.truncate = "amsterdam-valhalla.tar.gz" to 100_000
        try {
            store.install(server.baseUrl, region, PackKind.DEFAULT)
            fail("expected the connection drop to surface")
        } catch (_: java.io.IOException) {
        }
        val gzPart = File(root, "amsterdam/amsterdam-valhalla.tar.gz.part")
        assertTrue(gzPart.length() in 1 until gz.size)
        // Only the compressed bytes are kept between attempts.
        assertFalse(File(root, "amsterdam/amsterdam-valhalla.tar.part").exists())
        val saved = gzPart.length()
        server.truncate = null
        server.requests.clear()
        val installed = store.install(server.baseUrl, region, PackKind.DEFAULT)
        assertTrue(server.requests.contains("amsterdam-valhalla.tar.gz bytes=$saved-"))
        assertTrue(installed.file(PackKind.ROUTING)!!.readBytes().contentEquals(files["amsterdam-valhalla.tar"]))
        assertFalse(gzPart.exists())
        assertFalse(dirFiles().any { it.endsWith(".part") })
    }

    @Test
    fun restartsAGzipDownloadWhenTheServerIgnoresRange() = runBlocking {
        files["amsterdam-valhalla.tar"] = Random(5).nextBytes(200_000)
        publishCopy("amsterdam-valhalla.tar")
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        server.truncate = "amsterdam-valhalla.tar.gz" to 60_000
        runCatching { store.install(server.baseUrl, region, PackKind.DEFAULT) }
        server.truncate = null
        server.ignoreRange = true
        val installed = store.install(server.baseUrl, region, PackKind.DEFAULT)
        assertTrue(installed.file(PackKind.ROUTING)!!.readBytes().contentEquals(files["amsterdam-valhalla.tar"]))
        assertFalse(dirFiles().any { it.endsWith(".part") })
    }

    @Test
    fun aCopyOfAnotherFileIsRejected() = runBlocking {
        // The copy is intact (its own checksum matches) but holds older tiles.
        publishCopy("amsterdam-valhalla.tar", content = Random(6).nextBytes(2_048))
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        try {
            store.install(server.baseUrl, region, PackKind.DEFAULT)
            fail("expected an integrity error")
        } catch (e: PackIntegrityException) {
            assertTrue(e.message!!, e.message!!.startsWith("amsterdam-valhalla.tar:"))
        }
        assertNull(store.installed("amsterdam")?.file(PackKind.ROUTING))
        assertFalse(dirFiles().any { it.startsWith("amsterdam-valhalla.tar") })
    }

    @Test
    fun aTamperedCopyIsRejected() = runBlocking {
        val tar = files.getValue("amsterdam-valhalla.tar")
        publishCopy("amsterdam-valhalla.tar")
        // Inflates to the same content (a second, empty gzip member), but these are
        // not the bytes the manifest lists for the copy.
        files["amsterdam-valhalla.tar.gz"] = gzip(tar) + gzip(ByteArray(0))
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        try {
            store.install(server.baseUrl, region, PackKind.DEFAULT)
            fail("expected an integrity error")
        } catch (e: PackIntegrityException) {
            assertTrue(e.message!!, e.message!!.startsWith("amsterdam-valhalla.tar.gz:"))
        }
        assertFalse(dirFiles().any { it.startsWith("amsterdam-valhalla.tar") })
    }

    @Test
    fun aCopyThatInflatesBeyondTheFileIsCutShort() = runBlocking {
        // 64 MB of zeros in a ~64 KB copy, for a 2 KB file.
        val bomb = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { z -> val zeros = ByteArray(1 shl 20); repeat(64) { z.write(zeros) } }
        }.toByteArray()
        publishCopy("amsterdam-valhalla.tar", served = bomb)
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        try {
            store.install(server.baseUrl, region, PackKind.DEFAULT)
            fail("expected an integrity error")
        } catch (e: PackIntegrityException) {
            assertTrue(e.message!!, e.message!!.contains("inflates beyond 2048 B"))
        }
        assertFalse(dirFiles().any { it.startsWith("amsterdam-valhalla.tar") })
    }

    @Test
    fun notGzipIsAnIntegrityError() = runBlocking {
        publishCopy("amsterdam-valhalla.tar", served = "<html>not found</html>".toByteArray())
        val store = PackStore(root, http)
        try {
            store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
            fail("expected an integrity error")
        } catch (e: PackIntegrityException) {
            assertTrue(e.message!!, e.message!!.startsWith("amsterdam-valhalla.tar.gz:"))
        }
        assertFalse(dirFiles().any { it.startsWith("amsterdam-valhalla.tar") })
    }

    @Test
    fun fallsBackToThePlainFileWhenTheCopyIsMissing() = runBlocking {
        publishCopy("amsterdam-valhalla.tar")
        files.remove("amsterdam-valhalla.tar.gz")
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        var lastDone = 0L
        val installed = store.install(server.baseUrl, region, PackKind.DEFAULT) { done, total ->
            assertTrue(done <= total)
            lastDone = done
        }
        assertEquals(region.downloadBytesFor(PackKind.DEFAULT), lastDone)
        assertEquals(listOf("amsterdam-valhalla.tar.gz", "amsterdam-valhalla.tar"), server.requests.filter { it.startsWith("amsterdam-valhalla") })
        assertTrue(installed.file(PackKind.ROUTING)!!.readBytes().contentEquals(files["amsterdam-valhalla.tar"]))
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

    @Test
    fun filesWithAUrlComeFromThereAndTheRestFromTheManifestsBase() = runBlocking {
        // World-catalog regions: packs.json on one host, the files in a per-continent release on another.
        val release = HashMap<String, ByteArray>()
        TinyHttpServer(release).use { mirror ->
            val map = files.getValue("amsterdam.pmtiles")
            val tar = files.getValue("amsterdam-valhalla.tar")
            val tarGz = gzip(tar)
            release["packs-europe/amsterdam.pmtiles"] = map
            release["packs-europe/amsterdam-valhalla.tar.gz"] = tarGz
            // Not on the manifest's host: a download from there would fail.
            files.remove("amsterdam.pmtiles")
            val base = mirror.baseUrl + "packs-europe/"
            val region = JSONObject()
                .put("id", "amsterdam").put("name", "Amsterdam").put("continent", "europe")
                .put("bbox", JSONArray(listOf(4.7, 52.27, 5.1, 52.46))).put("center", JSONArray(listOf(4.9, 52.365)))
                .put("version", "20261201")
                .put(
                    "files",
                    JSONObject()
                        .put("map", entry("amsterdam.pmtiles", map).put("url", base + "amsterdam.pmtiles"))
                        .put("search", entry("amsterdam-search.json", files.getValue("amsterdam-search.json")))
                        .put("features", entry("amsterdam-features.json", files.getValue("amsterdam-features.json")))
                        .put(
                            "routing",
                            entry("amsterdam-valhalla.tar", tar).put(
                                "gzip",
                                JSONObject().put("name", "amsterdam-valhalla.tar.gz").put("bytes", tarGz.size).put("sha256", sha(tarGz))
                                    .put("url", base + "amsterdam-valhalla.tar.gz"),
                            ),
                        ),
                )
            files["packs.json"] = JSONObject().put("v", 2).put("generated", "2026-12-01T00:00:00Z")
                .put("regions", JSONArray().put(region)).toString().toByteArray()

            val store = PackStore(root, http)
            val r = store.fetchManifest(server.baseUrl).regions.single()
            val installed = store.install(server.baseUrl, r, PackKind.DEFAULT)
            assertTrue(installed.file(PackKind.MAP)!!.readBytes().contentEquals(map))
            assertTrue(installed.file(PackKind.ROUTING)!!.readBytes().contentEquals(tar))
            assertEquals(listOf("packs-europe/amsterdam.pmtiles", "packs-europe/amsterdam-valhalla.tar.gz"), mirror.requests.toList())
            assertEquals(listOf("packs.json", "amsterdam-search.json", "amsterdam-features.json"), server.requests.toList())
            // region.json keeps the URLs, so an update of the region knows where its files live.
            assertEquals(base + "amsterdam.pmtiles", store.installed("amsterdam")!!.pack.files.getValue(PackKind.MAP).url)
            assertEquals("europe", store.installed("amsterdam")!!.pack.continent)
        }
    }
}
