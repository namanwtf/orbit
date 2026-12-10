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
import org.orbitmaps.app.map.MapStacking
import org.orbitmaps.app.map.RegionTiles
import org.orbitmaps.app.routing.ValhallaConfigWriter
import org.orbitmaps.search.PackIndex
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

    /** The name the store keeps the published map under: its own for each version of the file. */
    private fun storedMap(b: ByteArray = files.getValue("amsterdam.pmtiles")) = "amsterdam.${sha(b).take(16)}.pmtiles"

    private fun gzip(b: ByteArray): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(b) } }.toByteArray()

    /** Publish a gzip copy of [name] (or of [content]) and list it in the manifest. */
    private fun publishCopy(name: String, content: ByteArray = files.getValue(name), served: ByteArray = gzip(content)) {
        files["$name.gz"] = served
        copies[name] = "$name.gz" to served
        publish()
    }

    /** [index]: the region also has a binary search index ("search-index-v2"), which a new download takes instead of the search file. */
    private fun publish(version: String = "20261101", tamperSearch: Boolean = false, index: Boolean = false) {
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
                    .put("routing", entry("amsterdam-valhalla.tar", files.getValue("amsterdam-valhalla.tar")))
                    .also { if (index) it.put("search-index-v2", entry("amsterdam-search-v2.bin", files.getValue("amsterdam-search-v2.bin"))) },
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
        // The binary search index built from that file (packages/search-core/FORMAT.md), published with [publish] (index = true).
        files["amsterdam-search-v2.bin"] = binaryIndexOf(files.getValue("amsterdam-search.json"))
        // Not a real tile tar: the store only moves and verifies bytes.
        files["amsterdam-valhalla.tar"] = Random(2).nextBytes(2_048)
        publish()
        server = TinyHttpServer(files)
    }

    private fun binaryIndexOf(json: ByteArray): ByteArray =
        ByteArrayOutputStream().also { PackIndex.write(String(json).reader(), it, sourceBytes = { json.size.toLong() }) }.toByteArray()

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
        assertEquals(region.files.values.sumOf { it.bytes }, region.bytesFor(PackKind.DEFAULT))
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
        assertEquals(PackKind.DEFAULT - PackKind.SEARCH_INDEX, listed.pack.files.keys)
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
        assertEquals(PackKind.DEFAULT - PackKind.SEARCH_INDEX, store.installed("amsterdam")!!.pack.files.keys)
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
        assertEquals(PackKind.DEFAULT - PackKind.SEARCH_INDEX, store.stored("amsterdam")!!.pending)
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
        assertEquals(v2.files.getValue(PackKind.MAP).copy(name = storedMap()), mid.pack.files[PackKind.MAP])
        assertTrue(mid.file(PackKind.MAP)!!.readBytes().contentEquals(files["amsterdam.pmtiles"]))
        assertNotNull(mid.file(PackKind.FEATURES))
        assertEquals(PackKind.DEFAULT - PackKind.SEARCH_INDEX, mid.pack.files.keys)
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
        val part = File(root, "amsterdam/${storedMap()}.part")
        assertTrue(part.length() in 1 until files.getValue("amsterdam.pmtiles").size)
        server.truncate = null
        store.install(server.baseUrl, region, PackKind.DEFAULT)
        assertTrue(server.requests.any { it.startsWith("amsterdam.pmtiles bytes=${part.length()}-") || it.startsWith("amsterdam.pmtiles bytes=") })
        assertTrue(File(root, "amsterdam/${storedMap()}").readBytes().contentEquals(files["amsterdam.pmtiles"]))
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
        assertTrue(File(root, "amsterdam/${storedMap()}").readBytes().contentEquals(files["amsterdam.pmtiles"]))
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
    fun aRegionWithABinaryIndexKeepsItAloneForSearch() = runBlocking {
        publishCopy("amsterdam-search.json")
        publishCopy("amsterdam-search-v2.bin")
        publish(index = true)
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        val index = region.files.getValue(PackKind.SEARCH_INDEX)
        val search = region.files.getValue(PackKind.SEARCH)
        // Sizes count the binary index, not the search file it replaces.
        assertEquals(PackKind.DEFAULT - PackKind.SEARCH, region.serving(PackKind.DEFAULT))
        assertEquals(region.files.filterKeys { it != PackKind.SEARCH }.values.sumOf { it.downloadBytes }, region.downloadBytesFor(PackKind.DEFAULT))
        assertEquals(region.files.filterKeys { it != PackKind.SEARCH }.entries.sumOf { (k, f) -> CompactStorage.installedBytes(k, f) }, region.bytesFor(PackKind.DEFAULT))
        // The binary index is mapped in place: stored plain, its size on the phone the file's.
        assertEquals(PackStorage.PLAIN, CompactStorage.choose(PackKind.SEARCH_INDEX, index))
        assertEquals(index.bytes, CompactStorage.installedBytes(PackKind.SEARCH_INDEX, index))
        assertEquals(setOf(PackKind.MAP, PackKind.FEATURES, PackKind.ROUTING, PackKind.SEARCH_INDEX), StorageCheck.need(region, PackKind.DEFAULT, null).files.keys)
        var total = 0L
        val installed = store.install(server.baseUrl, region, PackKind.DEFAULT) { _, t -> total = t }
        assertEquals(region.downloadBytesFor(PackKind.DEFAULT), total)
        // The search file is never asked for; the binary index comes as its gzip copy and is kept plain.
        assertFalse(server.requests.any { it.startsWith("amsterdam-search.json") })
        assertTrue(server.requests.contains("amsterdam-search-v2.bin.gz"))
        assertEquals(setOf(PackKind.MAP, PackKind.FEATURES, PackKind.ROUTING, PackKind.SEARCH_INDEX), installed.pack.files.keys)
        assertNull(installed.file(PackKind.SEARCH))
        val file = installed.searchFile()!!
        assertEquals("amsterdam-search-v2.bin", file.name)
        assertEquals(index.bytes, file.length())
        assertEquals(index.sha256, installed.searchPack?.sha256)
        assertFalse(dirFiles().any { it.startsWith("amsterdam-search.json") })
        // Search opens it on its own: no search file needed.
        val idx = org.orbitmaps.app.search.PlaceIndex.read(file)
        assertTrue(idx.binary)
        assertEquals("Amsterdam", idx.search("amsterdam", null, 3).first().name)
        // Nothing left to fetch: the search file it replaces is not missing.
        val listed = store.installed("amsterdam")!!
        assertTrue(StorageCheck.need(region, PackKind.DEFAULT, listed).isEmpty)
        assertTrue(MapUpdateCheck.updates(listOf(listed), store.fetchManifest(server.baseUrl)).isEmpty())
        assertEquals(search.name, region.files.getValue(PackKind.SEARCH).name) // still listed for older apps
    }

    @Test
    fun anOlderInstallMovesToTheBinaryIndexWithItsUpdate() = runBlocking {
        // Installed before the region had a binary index: the search file, plus the first layout an app of
        // 1.1.49 kept next to it (region.json lists it as "search-index", a kind this app does not know).
        val store = PackStore(root, http)
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        val dir = File(root, "amsterdam")
        File(dir, "amsterdam-search.bin").writeBytes(ByteArray(100))
        val meta = JSONObject(File(dir, "region.json").readText())
        meta.getJSONObject("files").put("search-index", JSONObject().put("name", "amsterdam-search.bin").put("bytes", 100).put("sha256", "a".repeat(64)))
        File(dir, "region.json").writeText(meta.toString())
        val before = store.installed("amsterdam")!!
        // It keeps working on the search file until it is updated.
        assertEquals("amsterdam-search.json", before.searchFile()!!.name)
        assertFalse(org.orbitmaps.app.search.PlaceIndex.read(before.searchFile()!!).binary)
        // The region is rebuilt with a binary index: the update brings it, and only it.
        publish(version = "20261108", index = true)
        val manifest = store.fetchManifest(server.baseUrl)
        val update = MapUpdateCheck.updates(listOf(before), manifest).single()
        assertEquals(setOf(PackKind.SEARCH_INDEX), update.files.keys)
        assertEquals(manifest.regions.single().files.getValue(PackKind.SEARCH_INDEX).downloadBytes, update.downloadBytes)
        server.requests.clear()
        val after = store.install(server.baseUrl, manifest.regions.single(), MapUpdateCheck.kinds(before))
        assertEquals(listOf("amsterdam-search-v2.bin"), server.requests.filter { it.startsWith("amsterdam-search") })
        // Ends with the binary index alone: the search file and the first layout are gone.
        assertEquals(setOf(PackKind.MAP, PackKind.FEATURES, PackKind.ROUTING, PackKind.SEARCH_INDEX), after.pack.files.keys)
        assertFalse(File(dir, "amsterdam-search.json").exists())
        assertFalse(File(dir, "amsterdam-search.bin").exists())
        assertFalse(JSONObject(File(dir, "region.json").readText()).getJSONObject("files").has("search-index"))
        assertTrue(org.orbitmaps.app.search.PlaceIndex.read(store.installed("amsterdam")!!.searchFile()!!).binary)
    }

    @Test
    fun aDamagedBinaryIndexIsOfferedAgainAsAnUpdate() = runBlocking {
        publish(index = true)
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        val installed = store.install(server.baseUrl, region, PackKind.DEFAULT)
        val file = installed.searchFile()!!
        // Another file than the one listed is not taken off.
        assertFalse(store.searchIndexUnusable("amsterdam", File(file.parentFile, "other.bin"), damaged = true))
        assertTrue(store.searchIndexUnusable("amsterdam", file, damaged = true))
        val marked = store.installed("amsterdam")!!
        // Search has nothing to read there; the region stays installed (map, routing) and shows an update.
        assertNull(marked.searchFile())
        assertFalse(file.exists())
        assertNull(marked.unreadableIndex)
        val update = MapUpdateCheck.updates(listOf(marked), store.fetchManifest(server.baseUrl)).single()
        assertEquals(setOf(PackKind.SEARCH_INDEX), update.files.keys)
        assertTrue(UpdateNote.line(marked.pack, region, update.files.keys).startsWith("Updated place search"))
        // Nothing was downloaded for it on its own; the update the user starts brings the same file again.
        server.requests.clear()
        val repaired = store.install(server.baseUrl, region, MapUpdateCheck.kinds(marked))
        assertEquals(listOf("amsterdam-search-v2.bin"), server.requests.toList())
        assertTrue(org.orbitmaps.app.search.PlaceIndex.read(repaired.searchFile()!!).binary)
    }

    @Test
    fun aBinaryIndexThisAppCannotReadIsReplacedByTheSearchFile() = runBlocking {
        publish(index = true)
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        val file = store.install(server.baseUrl, region, PackKind.DEFAULT).searchFile()!!
        assertTrue(store.searchIndexUnusable("amsterdam", file, damaged = false))
        val marked = store.installed("amsterdam")!!
        assertEquals(region.files.getValue(PackKind.SEARCH_INDEX).sha256, marked.unreadableIndex)
        // The update takes the search file, which this app always reads, not the same binary index again.
        val update = MapUpdateCheck.updates(listOf(marked), store.fetchManifest(server.baseUrl)).single()
        assertEquals(setOf(PackKind.SEARCH), update.files.keys)
        val withFile = store.install(server.baseUrl, region, MapUpdateCheck.kinds(marked))
        assertEquals("amsterdam-search.json", withFile.searchFile()!!.name)
        assertEquals(marked.unreadableIndex, store.installed("amsterdam")!!.unreadableIndex)
        assertTrue(MapUpdateCheck.updates(listOf(store.installed("amsterdam")!!), store.fetchManifest(server.baseUrl)).isEmpty())
        // A rebuilt binary index is taken again, and the search file goes.
        files["amsterdam-search.json"] = """{"v":1,"items":[["Amsterdam Centraal","station",4.9,52.378,90]]}""".toByteArray()
        files["amsterdam-search-v2.bin"] = binaryIndexOf(files.getValue("amsterdam-search.json"))
        publish(version = "20261108", index = true)
        val rebuilt = store.fetchManifest(server.baseUrl).regions.single()
        val again = MapUpdateCheck.updates(listOf(store.installed("amsterdam")!!), store.fetchManifest(server.baseUrl)).single()
        assertEquals(setOf(PackKind.MAP, PackKind.FEATURES, PackKind.ROUTING, PackKind.SEARCH_INDEX).intersect(again.files.keys), again.files.keys - PackKind.SEARCH)
        assertFalse(PackKind.SEARCH in again.files.keys)
        val updated = store.install(server.baseUrl, rebuilt, MapUpdateCheck.kinds(store.installed("amsterdam")))
        assertEquals("amsterdam-search-v2.bin", updated.searchFile()!!.name)
        assertNull(updated.file(PackKind.SEARCH))
        assertNull(store.installed("amsterdam")!!.unreadableIndex)
    }

    @Test
    fun downloadsTheGzipCopiesAndKeepsThemCompact() = runBlocking {
        val entries = TileTars.valhallaLike()
        files["amsterdam-valhalla.tar"] = TileTars.tar(entries)
        publishCopy("amsterdam-search.json")
        publishCopy("amsterdam-features.json")
        publishCopy("amsterdam-valhalla.tar")
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        val tar = region.files.getValue(PackKind.ROUTING)
        assertEquals("amsterdam-valhalla.tar.gz", tar.gzip!!.name)
        assertTrue(tar.gzip!!.bytes * 3 < tar.bytes)
        assertTrue(region.downloadBytesFor(PackKind.DEFAULT) < region.files.values.sumOf { it.bytes })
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
        // …the search index and road features are kept as their copies, read through PackFiles…
        val search = installed.file(PackKind.SEARCH)!!
        assertEquals("amsterdam-search.json.gz", search.name)
        assertTrue(search.readBytes().contentEquals(files["amsterdam-search.json.gz"]))
        assertTrue(PackFiles.open(search).use { it.readBytes() }.contentEquals(files["amsterdam-search.json"]))
        assertEquals(files.getValue("amsterdam-features.json").decodeToString(), PackFiles.readText(installed.file(PackKind.FEATURES)!!))
        // …and the routing tar as a folder of compressed tiles with the tar's exact bytes (index.bin is the tar's own).
        val tiles = installed.file(PackKind.ROUTING)!!
        val tilesName = "amsterdam-valhalla.${sha(files.getValue("amsterdam-valhalla.tar")).take(16)}.tiles"
        assertEquals(tilesName, tiles.name)
        assertTrue(tiles.isDirectory)
        for ((name, bytes) in entries.drop(1)) assertTrue(name, TileTars.gunzip(File(tiles, "$name.gz").readBytes()).contentEquals(bytes))
        assertFalse(File(tiles, "index.bin.gz").exists())
        // The router reads the folder: no tile extract.
        val config = JSONObject(File(installed.dir, ValhallaConfigWriter.FILE_NAME).readText())
        assertNull(ValhallaConfigWriter.tileExtract(config))
        assertEquals(tiles.absolutePath, ValhallaConfigWriter.tileDir(config))
        assertTrue(config.getJSONObject("mjolnir").getBoolean("use_lru_mem_cache"))
        assertEquals(
            listOf("amsterdam-features.json.gz", "amsterdam-search.json.gz", tilesName, storedMap(), "region.json", ValhallaConfigWriter.FILE_NAME).sorted(),
            dirFiles(),
        )
        // region.json says how each file is kept; the sizes on disk are the compact ones.
        val listed = store.installed("amsterdam")!!
        // Search reads the compact search file (this pack has no binary index).
        assertEquals(1, org.orbitmaps.app.search.PlaceIndex.read(listed.searchFile()!!).places)
        assertEquals(tar.copy(name = tilesName, stored = PackStorage.TILES), listed.pack.files[PackKind.ROUTING])
        assertEquals(PackStorage.GZIP, listed.pack.files.getValue(PackKind.SEARCH).stored)
        assertEquals(PackStorage.PLAIN, listed.pack.files.getValue(PackKind.MAP).stored)
        assertTrue(listed.bytesOnDisk() < region.files.values.sumOf { it.bytes })
        assertTrue(region.files.all { (kind, f) -> listed.holds(kind, f) })
        assertTrue(StorageCheck.need(region, PackKind.DEFAULT, listed).isEmpty)
        // An update with the same files fetches nothing.
        server.requests.clear()
        store.install(server.baseUrl, region, PackKind.DEFAULT)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun aRoutingCopyThatIsNoTileTarIsKeptAsTheTar() = runBlocking {
        // Not a tar the tile split understands: the tar itself is kept, as before compact storage.
        files["amsterdam-valhalla.tar"] = compressibleTar()
        publishCopy("amsterdam-valhalla.tar")
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        val installed = store.install(server.baseUrl, region, PackKind.DEFAULT)
        assertFalse(server.requests.contains("amsterdam-valhalla.tar"))
        val tar = installed.file(PackKind.ROUTING)!!
        assertEquals("amsterdam-valhalla.tar", tar.name)
        assertTrue(tar.readBytes().contentEquals(files["amsterdam-valhalla.tar"]))
        assertEquals(PackStorage.PLAIN, store.installed("amsterdam")!!.pack.files.getValue(PackKind.ROUTING).stored)
        assertEquals(tar.absolutePath, ValhallaConfigWriter.tileExtract(JSONObject(File(installed.dir, ValhallaConfigWriter.FILE_NAME).readText())))
        assertFalse(dirFiles().any { it.endsWith(".part") || it.endsWith(".tiles") })
    }

    @Test
    fun aRegionStoredPlainKeepsWorkingAndItsNextUpdateIsCompact() = runBlocking {
        // Installed by an older version: no copies yet, everything plain.
        files["amsterdam-valhalla.tar"] = TileTars.tar(TileTars.valhallaLike(seed = 1))
        publish()
        val store = PackStore(root, http)
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        assertTrue(File(root, "amsterdam/amsterdam-valhalla.tar").isFile)
        // Copies published, files unchanged: nothing is fetched, the plain files stay and still count as installed.
        publishCopy("amsterdam-search.json")
        publishCopy("amsterdam-valhalla.tar")
        val same = store.fetchManifest(server.baseUrl).regions.single()
        server.requests.clear()
        val kept = store.install(server.baseUrl, same, PackKind.DEFAULT)
        assertTrue(server.requests.isEmpty())
        assertEquals("amsterdam-valhalla.tar", kept.file(PackKind.ROUTING)!!.name)
        assertEquals(PackStorage.PLAIN, kept.pack.files.getValue(PackKind.ROUTING).stored)
        assertTrue(StorageCheck.need(same, PackKind.DEFAULT, kept).isEmpty)
        assertTrue(MapUpdateCheck.updates(store.installed(), store.fetchManifest(server.baseUrl)).isEmpty())
        // New routing tiles: the update is stored as a tile folder and the old tar goes.
        files["amsterdam-valhalla.tar"] = TileTars.tar(TileTars.valhallaLike(seed = 2))
        publishCopy("amsterdam-valhalla.tar")
        val updated = store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        val tiles = updated.file(PackKind.ROUTING)!!
        assertTrue(tiles.isDirectory)
        assertFalse(File(root, "amsterdam/amsterdam-valhalla.tar").exists())
        // The search index did not change: still the plain file it was.
        assertEquals("amsterdam-search.json", updated.file(PackKind.SEARCH)!!.name)
        assertEquals(tiles.absolutePath, ValhallaConfigWriter.tileDir(JSONObject(File(updated.dir, ValhallaConfigWriter.FILE_NAME).readText())))
        // Another update of the tiles replaces the folder.
        files["amsterdam-valhalla.tar"] = TileTars.tar(TileTars.valhallaLike(seed = 3))
        publishCopy("amsterdam-valhalla.tar")
        val again = store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        assertTrue(again.file(PackKind.ROUTING)!!.isDirectory)
        assertFalse(tiles.exists())
        assertEquals(1, dirFiles().count { it.endsWith(".tiles") })
    }

    @Test
    fun anInterruptedTileDownloadResumesAndLeavesNoHalfFolder() = runBlocking {
        // Incompressible tiles: a long copy to cut.
        val r = Random(9)
        val entries = listOf("2/000/820/099.gph" to r.nextBytes(200_000), "2/000/820/100.gph" to r.nextBytes(100_000))
        files["amsterdam-valhalla.tar"] = TileTars.tar(entries)
        publishCopy("amsterdam-valhalla.tar")
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        server.truncate = "amsterdam-valhalla.tar.gz" to 150_000
        try {
            store.install(server.baseUrl, region, PackKind.DEFAULT)
            fail("expected the connection drop to surface")
        } catch (_: java.io.IOException) {
        }
        // Only the compressed bytes are kept between attempts, no half-split tiles.
        assertTrue(File(root, "amsterdam/amsterdam-valhalla.tar.gz.part").isFile)
        assertFalse(dirFiles().any { it.endsWith(".tiles.part") || it.endsWith(".tiles") })
        assertTrue(store.partialBytes("amsterdam") > 0)
        server.truncate = null
        val installed = store.install(server.baseUrl, region, PackKind.DEFAULT)
        val tiles = installed.file(PackKind.ROUTING)!!
        for ((name, bytes) in entries) assertTrue(TileTars.gunzip(File(tiles, "$name.gz").readBytes()).contentEquals(bytes))
        assertFalse(dirFiles().any { it.endsWith(".part") })
        assertEquals(0L, store.partialBytes("amsterdam"))
    }

    @Test
    fun aCancelledUpdateRemovesAHalfSplitTileFolder() = runBlocking {
        files["amsterdam-valhalla.tar"] = TileTars.tar(TileTars.valhallaLike())
        publishCopy("amsterdam-valhalla.tar")
        val store = PackStore(root, http)
        val installed = store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        val tiles = installed.file(PackKind.ROUTING)!!
        // What a download killed half-way leaves: a part folder and the copy's bytes.
        val half = File(installed.dir, "amsterdam-valhalla.0123456789abcdef.tiles.part/2/000/820").apply { mkdirs() }
        File(half, "099.gph.gz").writeBytes(ByteArray(1_000))
        File(installed.dir, "amsterdam-valhalla.tar.gz.part").writeBytes(ByteArray(500))
        assertEquals(1_500L, store.partialBytes("amsterdam"))
        assertEquals(1_500L, store.discardPartial("amsterdam", wasInstalled = true))
        assertTrue(tiles.isDirectory)
        assertFalse(dirFiles().any { it.endsWith(".part") })
        // Removing routing takes the whole folder.
        val bytes = PackFiles.sizeOf(tiles)
        assertEquals(bytes, store.removeKinds("amsterdam", setOf(PackKind.ROUTING)))
        assertFalse(tiles.exists())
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
    fun aCopyGoneForGoodAlsoFallsBackToThePlainFile() = runBlocking {
        publishCopy("amsterdam-valhalla.tar")
        server.statusFor["amsterdam-valhalla.tar.gz"] = 410
        val store = PackStore(root, http)
        val installed = store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        assertEquals(listOf("amsterdam-valhalla.tar.gz", "amsterdam-valhalla.tar"), server.requests.filter { it.startsWith("amsterdam-valhalla") })
        assertTrue(installed.file(PackKind.ROUTING)!!.readBytes().contentEquals(files["amsterdam-valhalla.tar"]))
    }

    @Test
    fun aFileGoneFromTheServerSaysWhichFileItIs() = runBlocking {
        // Neither the gzip copy nor the plain file is there any more (replaced by a newer build).
        publishCopy("amsterdam-valhalla.tar")
        files.remove("amsterdam-valhalla.tar.gz")
        server.statusFor["amsterdam-valhalla.tar"] = 410
        val store = PackStore(root, http)
        try {
            store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
            fail("expected the file to be gone")
        } catch (e: PackFileGoneException) {
            assertEquals(PackKind.ROUTING, e.kind)
            assertEquals(410, e.code)
        }
        // A new download from the start: the search file, fetched before routing, is the one gone.
        store.delete("amsterdam")
        files.remove("amsterdam-search.json")
        try {
            store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
            fail("expected the file to be gone")
        } catch (e: PackFileGoneException) {
            assertEquals(PackKind.SEARCH, e.kind)
            assertEquals(404, e.code)
        }
    }

    @Test
    fun discardPartsDeletesOnlyTheHalfDownloadedBytesOfTheGivenFiles() = runBlocking {
        publishCopy("amsterdam-valhalla.tar")
        val region = PackStore(root, http).fetchManifest(server.baseUrl).regions.single()
        val dir = File(root, "amsterdam").apply { mkdirs() }
        val map = region.files.getValue(PackKind.MAP)
        File(dir, PackStore.storedName(PackKind.MAP, map) + ".part").writeBytes(ByteArray(10))
        File(dir, "amsterdam-valhalla.tar.gz.part").writeBytes(ByteArray(20))
        File(dir, "amsterdam-search.json.part").writeBytes(ByteArray(30))
        File(dir, "amsterdam-search.json").writeBytes(ByteArray(40))
        val store = PackStore(root, http)
        val freed = store.discardParts("amsterdam", region.files.filterKeys { it == PackKind.MAP || it == PackKind.ROUTING })
        assertEquals(30L, freed)
        assertEquals(setOf("amsterdam-search.json.part", "amsterdam-search.json"), dirFiles().toSet())
        // A region id that points outside the packs folder deletes nothing.
        assertEquals(0L, store.discardParts("../x", region.files))
    }

    private fun mapUrl(store: PackStore) = RegionTiles.of(store.installed("amsterdam")!!)!!.url

    private fun mapSourceId(store: PackStore) = MapStacking.regionSourceId(RegionTiles.of(store.installed("amsterdam")!!)!!)

    @Test
    fun anUpdatedMapIsReadThroughANewUrl() = runBlocking {
        val store = PackStore(root, http)
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        val before = mapUrl(store)
        val oldFile = store.installed("amsterdam")!!.file(PackKind.MAP)!!
        assertEquals("pmtiles://file://${File(root, "amsterdam/${storedMap()}").absolutePath}", before)

        files["amsterdam.pmtiles"] = "PMTiles".toByteArray() + Random(11).nextBytes(300_000)
        publish(version = "20261108")
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        val after = mapUrl(store)
        // The same URL never serves other bytes: the new map has a path (and so a map source) of its own.
        assertFalse(before == after)
        assertEquals("pmtiles://file://${File(root, "amsterdam/${storedMap()}").absolutePath}", after)
        assertTrue(store.installed("amsterdam")!!.file(PackKind.MAP)!!.readBytes().contentEquals(files["amsterdam.pmtiles"]))
        // The old version is removed; the one region.json lists is kept.
        assertFalse(oldFile.exists())
        assertEquals(listOf(storedMap()), dirFiles().filter { it.endsWith(".pmtiles") })
        assertEquals(storedMap(), JSONObject(File(root, "amsterdam/region.json").readText()).getJSONObject("files").getJSONObject("map").getString("name"))
    }

    @Test
    fun theMapUrlStaysWhenTheMapDoesNotChange() = runBlocking {
        val store = PackStore(root, http)
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        val url = mapUrl(store)
        val source = mapSourceId(store)
        files["amsterdam-search.json"] = """{"v":1,"items":[]}""".toByteArray()
        publish(version = "20261108")
        server.requests.clear()
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        assertFalse(server.requests.any { it.startsWith("amsterdam.pmtiles") })
        assertEquals("20261108", store.installed("amsterdam")!!.pack.version)
        assertEquals(url, mapUrl(store))
        assertEquals(source, mapSourceId(store))
        assertTrue(store.installed("amsterdam")!!.file(PackKind.MAP)!!.readBytes().contentEquals(files["amsterdam.pmtiles"]))
    }

    @Test
    fun aMapInstalledByAnOlderAppVersionKeepsWorking() = runBlocking {
        val store = PackStore(root, http)
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        // As an older version stored it: the map under the manifest's plain name.
        val dir = File(root, "amsterdam")
        assertTrue(File(dir, storedMap()).renameTo(File(dir, "amsterdam.pmtiles")))
        val meta = File(dir, "region.json")
        meta.writeText(meta.readText().replace(storedMap(), "amsterdam.pmtiles"))
        // A half-download of a map left by the older version: no file of the pack resumes from it.
        File(dir, "amsterdam.pmtiles.part").writeBytes(ByteArray(1_000))
        val legacyUrl = mapUrl(store)
        assertTrue(legacyUrl.endsWith("/amsterdam/amsterdam.pmtiles"))

        // An update that leaves the map as it is keeps it where it is, without downloading it again.
        files["amsterdam-search.json"] = """{"v":1,"items":[]}""".toByteArray()
        publish(version = "20261108")
        server.requests.clear()
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        assertFalse(server.requests.any { it.startsWith("amsterdam.pmtiles") })
        assertEquals(legacyUrl, mapUrl(store))
        assertFalse(File(dir, "amsterdam.pmtiles.part").exists())

        // A new map goes under a name of its own; the plain one is removed.
        files["amsterdam.pmtiles"] = "PMTiles".toByteArray() + Random(12).nextBytes(300_000)
        publish(version = "20261115")
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        assertTrue(mapUrl(store).endsWith("/amsterdam/${storedMap()}"))
        assertFalse(File(dir, "amsterdam.pmtiles").exists())
        assertTrue(store.installed("amsterdam")!!.file(PackKind.MAP)!!.readBytes().contentEquals(files["amsterdam.pmtiles"]))
    }

    @Test
    fun aCancelledUpdateRemovesTheReplacedMapOnly() = runBlocking {
        val store = PackStore(root, http)
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        val oldMap = storedMap()
        files["amsterdam.pmtiles"] = "PMTiles".toByteArray() + Random(13).nextBytes(300_000)
        files["amsterdam-features.json"] = """{"v":1,"items":[]}""".toByteArray()
        publish(version = "20261108")
        server.truncate = "amsterdam-features.json" to 5
        runCatching { store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT) }
        // The new map is in and listed; the old one is still on disk until the update finishes or is cancelled.
        assertTrue(mapUrl(store).endsWith("/amsterdam/${storedMap()}"))
        assertTrue(File(root, "amsterdam/$oldMap").exists())
        store.discardPartial("amsterdam", wasInstalled = true)
        assertFalse(File(root, "amsterdam/$oldMap").exists())
        val kept = store.installed("amsterdam")!!
        assertTrue(kept.file(PackKind.MAP)!!.readBytes().contentEquals(files["amsterdam.pmtiles"]))
        assertNotNull(kept.file(PackKind.FEATURES))
        assertNotNull(kept.file(PackKind.SEARCH))
        assertNotNull(kept.file(PackKind.ROUTING))
        assertTrue(File(root, "amsterdam/${ValhallaConfigWriter.FILE_NAME}").isFile)
        assertFalse(dirFiles().any { it.endsWith(".part") })
    }

    @Test
    fun anUpdateStoppedByTheAppClosingLosesItsOldMapOnTheNextSweep() = runBlocking {
        val store = PackStore(root, http)
        store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT)
        val oldMap = storedMap()
        files["amsterdam.pmtiles"] = "PMTiles".toByteArray() + Random(17).nextBytes(300_000)
        files["amsterdam-features.json"] = """{"v":1,"items":[]}""".toByteArray()
        publish(version = "20261108")
        server.truncate = "amsterdam-features.json" to 5
        runCatching { store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT) }
        // The app is closed here: the new map is listed, the old one still on disk.
        assertTrue(File(root, "amsterdam/$oldMap").isFile)
        val parts = dirFiles().filter { it.endsWith(".part") }
        // A timetable stored with the region's files is not the store's to remove.
        File(root, "amsterdam/amsterdam-transit.bin").writeBytes(ByteArray(7))
        val listed = store.installed("amsterdam")!!.pack.files.values.map { it.name }
        assertEquals(300_007L, store.sweepStale("amsterdam"))
        assertFalse(File(root, "amsterdam/$oldMap").exists())
        assertEquals(storedMap(), store.installed("amsterdam")!!.pack.files.getValue(PackKind.MAP).name)
        for (name in listed) assertTrue(name, File(root, "amsterdam/$name").isFile)
        assertEquals(parts, dirFiles().filter { it.endsWith(".part") })
        assertTrue(File(root, "amsterdam/amsterdam-transit.bin").isFile)
        assertTrue(File(root, "amsterdam/${ValhallaConfigWriter.FILE_NAME}").isFile)
        // Nothing more to remove; the update still continues from where it stopped.
        assertEquals(0L, store.sweepStale("amsterdam"))
        assertEquals(0L, store.sweepStale("nowhere"))
        server.truncate = null
        assertEquals("20261108", store.install(server.baseUrl, store.fetchManifest(server.baseUrl).regions.single(), PackKind.DEFAULT).pack.version)
    }

    @Test
    fun aVersionedNameIsUndoneOnlyForAVersionTag() {
        assertEquals("amsterdam.pmtiles", PackStore.unversioned("amsterdam.3fa2b1c4d5e6f708.pmtiles"))
        assertEquals("amsterdam.pmtiles", PackStore.unversioned("amsterdam.pmtiles"))
        assertEquals("amsterdam.3fa2b1c4d5e6f708.pmtiles.part", PackStore.unversioned("amsterdam.3fa2b1c4d5e6f708.pmtiles.part"))
        assertEquals("region.json", PackStore.unversioned("region.json"))
        val f = PackFile("delhi-terrain.pmtiles", 1, "ab".repeat(32))
        assertEquals(f.name, PackStore.unversioned(PackStore.storedName(PackKind.TERRAIN, f)))
    }

    @Test
    fun onlyTheFilesTheMapReadsAreStoredByVersion() {
        val sha = "0123456789abcdef" + "f".repeat(48)
        fun f(name: String) = PackFile(name, 1, sha)
        assertEquals("nl.0123456789abcdef.pmtiles", PackStore.storedName(PackKind.MAP, f("nl.pmtiles")))
        assertEquals("nl-dem.0123456789abcdef.pmtiles", PackStore.storedName(PackKind.TERRAIN, f("nl-dem.pmtiles")))
        assertEquals("nl-contours.0123456789abcdef.pmtiles", PackStore.storedName(PackKind.CONTOURS, f("nl-contours.pmtiles")))
        assertEquals("map.0123456789abcdef", PackStore.storedName(PackKind.MAP, f("map")))
        assertEquals("nl-search.json", PackStore.storedName(PackKind.SEARCH, f("nl-search.json")))
        assertEquals("nl-valhalla.tar", PackStore.storedName(PackKind.ROUTING, f("nl-valhalla.tar")))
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

    // ---- Byte caps: a server that sends more than the manifest says ----

    /** Install [kinds], returning the error and the most bytes the progress ever reported. */
    private fun installExpectingFailure(kinds: Set<PackKind>): Pair<PackIntegrityException, Long> = runBlocking {
        val store = PackStore(root, http)
        val region = store.fetchManifest(server.baseUrl).regions.single()
        var most = 0L
        val e = try {
            store.install(server.baseUrl, region, kinds) { done, _ -> most = maxOf(most, done) }
            null
        } catch (e: PackIntegrityException) {
            e
        }
        assertNotNull("expected an integrity error", e)
        e!! to most
    }

    @Test
    fun anEndlessBodyStopsAtTheExpectedSize() {
        val map = files.getValue("amsterdam.pmtiles")
        // The manifest says 300 kB; the server streams 4 MB more with no length announced.
        files["amsterdam.pmtiles"] = map + ByteArray(4_000_000)
        server.omitLength = true
        val (e, most) = installExpectingFailure(setOf(PackKind.MAP))
        assertTrue(e.message, e.message!!.contains("more than the expected"))
        assertTrue("read $most of ${map.size}", most <= map.size)
        assertFalse(File(root, "amsterdam/${storedMap(map)}.part").exists())
    }

    @Test
    fun aLargerAnnouncedBodyIsRefusedBeforeReading() {
        val map = files.getValue("amsterdam.pmtiles")
        files["amsterdam.pmtiles"] = map + ByteArray(4_000_000)
        val (e, most) = installExpectingFailure(setOf(PackKind.MAP))
        assertTrue(e.message, e.message!!.contains("the server sends"))
        assertEquals(0L, most)
    }

    @Test
    fun garbageAfterAGzipCopyStopsAtTheCopysSize() {
        publishCopy("amsterdam-search.json")
        val gz = files.getValue("amsterdam-search.json.gz")
        files["amsterdam-search.json.gz"] = gz + ByteArray(4_000_000)
        server.omitLength = true
        val (e, most) = installExpectingFailure(setOf(PackKind.SEARCH))
        assertTrue(e.message, e.message!!.contains("more than the expected"))
        assertTrue("read $most of ${gz.size}", most <= gz.size)
        assertFalse(File(root, "amsterdam/amsterdam-search.json.gz.part").exists())
    }

    @Test
    fun packsJsonIsReadOnlyUpToTheCap() {
        val big = ByteArray(5_000) { 'x'.code.toByte() }
        try {
            DownloadCap.readManifest(big.inputStream(), max = 4_096)
            fail("expected a size error")
        } catch (e: PackIntegrityException) {
            assertTrue(e.message!!.contains("packs.json"))
        }
        assertEquals("{}", DownloadCap.readManifest("{}".byteInputStream(), max = 4_096))
        assertEquals(4_096, DownloadCap.readManifest(ByteArray(4_096) { 'y'.code.toByte() }.inputStream(), max = 4_096).length)
    }

    @Test
    fun cappedStreamNeverHandsOnMoreThanTheLimit() {
        val buf = ByteArray(1_000)
        // Reads in small steps are handed on up to the limit…
        val steps = CappedInputStream(ByteArray(100).inputStream(), 60, "f")
        assertEquals(60, steps.read(buf, 0, 60))
        // …and the read that would pass it fails (it asks for one byte more, to notice the extra data).
        val input = CappedInputStream(ByteArray(100).inputStream(), 60, "f")
        try {
            input.read(buf)
            fail("expected an integrity error")
        } catch (e: PackIntegrityException) {
            assertTrue(e.message!!.contains("more than the expected 60 B"))
        }
        // Exactly the limit is fine.
        val exact = CappedInputStream(ByteArray(60).inputStream(), 60, "f")
        assertEquals(60, exact.read(buf))
        assertEquals(-1, exact.read(buf))
    }
}
