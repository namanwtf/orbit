package org.orbitmaps.app.packs

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.orbitmaps.search.PackIndex
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.GZIPOutputStream
import kotlin.random.Random

/**
 * The xz copy of the binary search index ("xz" in packs.json): downloaded before the gzip copy,
 * decompressed into the same plain file, resumed, checked, and replaced by the gzip copy (then the
 * plain file) when the server does not have it.
 */
class PackStoreXzTest {
    private lateinit var root: File
    private lateinit var server: TinyHttpServer
    private val files = HashMap<String, ByteArray>()
    private val http = OkHttpClient()
    private val index = "amsterdam-search-v2.bin"

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun gzip(b: ByteArray): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(b) } }.toByteArray()

    /** An xz copy: one stream, LZMA2 (a 1 MiB dictionary keeps the encoder small; [aCopyMadeByTheXzToolDecodes] has the packs' 8 MiB). */
    private fun xz(b: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
        XZOutputStream(out, LZMA2Options(6).apply { dictSize = 1 shl 20 }).use { it.write(b) }
    }.toByteArray()

    private fun entry(name: String, gz: Boolean = false, xz: Boolean = false): JSONObject {
        val body = files.getValue(name)
        return JSONObject().put("name", name).put("bytes", body.size).put("sha256", sha(body)).also { o ->
            fun copy(n: String) = files[n]?.let { JSONObject().put("name", n).put("bytes", it.size).put("sha256", sha(it)) }
            if (gz) o.put("gzip", copy("$name.gz"))
            if (xz) o.put("xz", copy("$name.xz"))
        }
    }

    /** The region, its binary index listed with a gzip and an xz copy of what [files] holds for them now. */
    private fun publish() {
        val region = JSONObject()
            .put("id", "amsterdam").put("name", "Amsterdam")
            .put("bbox", JSONArray(listOf(4.7, 52.27, 5.1, 52.46))).put("center", JSONArray(listOf(4.9, 52.365)))
            .put("version", "20261211")
            .put(
                "files",
                JSONObject()
                    .put("map", entry("amsterdam.pmtiles"))
                    .put("search", entry("amsterdam-search.json"))
                    .put("features", entry("amsterdam-features.json"))
                    .put("routing", entry("amsterdam-valhalla.tar"))
                    .put("search-index-v2", entry(index, gz = true, xz = true)),
            )
        files["packs.json"] = JSONObject().put("v", 2).put("generated", "2026-12-11T00:00:00Z")
            .put("regions", JSONArray().put(region)).toString().toByteArray()
    }

    /** Publish [content] as the binary index with both copies ([served]: the xz copy's bytes as served). */
    private fun publishIndex(content: ByteArray, served: ByteArray = xz(content)) {
        files[index] = content
        files["$index.gz"] = gzip(content)
        files["$index.xz"] = served
        publish()
    }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("packs-xz").toFile()
        files["amsterdam.pmtiles"] = "PMTiles".toByteArray() + Random(1).nextBytes(20_000)
        val json = """{"v":1,"region":"amsterdam","items":[["Amsterdam","city",4.89,52.37,100],["Damrak","street",4.89,52.375,40]]}""".toByteArray()
        files["amsterdam-search.json"] = json
        files["amsterdam-features.json"] = """{"v":1,"items":[["camera",4.9,52.36,"","maxspeed=50"]]}""".toByteArray()
        files["amsterdam-valhalla.tar"] = Random(2).nextBytes(2_048)
        // A real binary search index (packages/search-core/FORMAT.md) built from that file.
        publishIndex(ByteArrayOutputStream().also { PackIndex.write(String(json).reader(), it, sourceBytes = { json.size.toLong() }) }.toByteArray())
        server = TinyHttpServer(files)
    }

    @After
    fun tearDown() {
        server.close()
        root.deleteRecursively()
    }

    private fun dirFiles() = File(root, "amsterdam").list()!!.sorted()

    private suspend fun region(store: PackStore) = store.fetchManifest(server.baseUrl).regions.single()

    @Test
    fun downloadsTheXzCopyAndKeepsThePlainIndex() = runBlocking {
        val store = PackStore(root, http)
        val region = region(store)
        val file = region.files.getValue(PackKind.SEARCH_INDEX)
        assertEquals(files.getValue("$index.xz").size.toLong(), file.downloadBytes)
        assertTrue(file.xz!!.bytes < file.gzip!!.bytes)
        var lastDone = 0L
        var lastTotal = 0L
        val installed = store.install(server.baseUrl, region, PackKind.DEFAULT) { done, total ->
            assertTrue("$done of $total", done <= total)
            lastDone = done
            lastTotal = total
        }
        // Progress and the download size count the xz copy.
        assertEquals(region.downloadBytesFor(PackKind.DEFAULT), lastTotal)
        assertEquals(lastTotal, lastDone)
        assertEquals(listOf("$index.xz"), server.requests.filter { it.startsWith(index) })
        // The phone keeps the plain index, byte for byte what the gzip copy would have given, and opens it.
        val stored = installed.searchFile()!!
        assertEquals(index, stored.name)
        assertTrue(stored.readBytes().contentEquals(files.getValue(index)))
        assertEquals(PackStorage.PLAIN, installed.pack.files.getValue(PackKind.SEARCH_INDEX).stored)
        assertTrue(org.orbitmaps.app.search.PlaceIndex.read(stored).binary)
        assertFalse(dirFiles().any { it.endsWith(".part") || it.endsWith(".xz") || it.endsWith(".gz") })
        // region.json keeps the copy, so the installed file reads as up to date.
        val listed = store.installed("amsterdam")!!
        assertEquals(file, listed.pack.files.getValue(PackKind.SEARCH_INDEX).copy(name = file.name))
        assertTrue(StorageCheck.need(region, PackKind.DEFAULT, listed).isEmpty)
        assertTrue(MapUpdateCheck.updates(listOf(listed), store.fetchManifest(server.baseUrl)).isEmpty())
    }

    @Test
    fun aCopyMadeByTheXzToolDecodes() = runBlocking {
        // Made by `xz -c -T1 --lzma2=preset=9e,dict=8MiB` (XZ Utils 5.4.5), as package-region.sh makes the copies.
        val text = (0 until 200).joinToString("") { "Orbit xz fixture line $it: Damrak ${it * 7 % 100}, Amsterdam\n" }.toByteArray()
        assertEquals("e010cc9e414d81acfd274726add892542baac6b9f46fed2b62d3141c9c8896cd", sha(text))
        publishIndex(text, served = Base64.getDecoder().decode(XZ_TOOL_FIXTURE))
        val store = PackStore(root, http)
        val installed = store.install(server.baseUrl, region(store), setOf(PackKind.SEARCH_INDEX))
        assertEquals(listOf("$index.xz"), server.requests.filter { it.startsWith(index) })
        assertTrue(installed.file(PackKind.SEARCH_INDEX)!!.readBytes().contentEquals(text))
    }

    @Test
    fun fallsBackToTheGzipCopyThenThePlainFile() = runBlocking {
        files.remove("$index.xz")
        val store = PackStore(root, http)
        val region = region(store)
        var lastDone = 0L
        var installed = store.install(server.baseUrl, region, setOf(PackKind.SEARCH_INDEX)) { done, total ->
            // The gzip copy is larger than planned: progress is scaled to the planned size.
            assertEquals(region.downloadBytesFor(setOf(PackKind.SEARCH_INDEX)), total)
            assertTrue("$done of $total", done <= total)
            lastDone = done
        }
        assertEquals(region.downloadBytesFor(setOf(PackKind.SEARCH_INDEX)), lastDone)
        assertEquals(listOf("$index.xz", "$index.gz"), server.requests.filter { it.startsWith(index) })
        assertTrue(installed.file(PackKind.SEARCH_INDEX)!!.readBytes().contentEquals(files.getValue(index)))
        // Neither copy: the plain file, which is always published.
        store.delete("amsterdam")
        server.requests.clear()
        server.statusFor["$index.gz"] = 410
        installed = store.install(server.baseUrl, region, setOf(PackKind.SEARCH_INDEX))
        assertEquals(listOf("$index.xz", "$index.gz", index), server.requests.filter { it.startsWith(index) })
        assertTrue(installed.file(PackKind.SEARCH_INDEX)!!.readBytes().contentEquals(files.getValue(index)))
    }

    @Test
    fun resumesAnInterruptedXzDownload() = runBlocking {
        publishIndex(Random(3).nextBytes(200_000)) // incompressible: a long copy
        val copy = files.getValue("$index.xz")
        val store = PackStore(root, http)
        val region = region(store)
        server.truncate = "$index.xz" to 80_000
        try {
            store.install(server.baseUrl, region, setOf(PackKind.SEARCH_INDEX))
            fail("expected the connection drop to surface")
        } catch (_: java.io.IOException) {
        }
        val part = File(root, "amsterdam/$index.xz.part")
        assertTrue(part.length() in 1 until copy.size)
        // Only the compressed bytes are kept between attempts.
        assertFalse(File(root, "amsterdam/$index.part").exists())
        val saved = part.length()
        server.truncate = null
        server.requests.clear()
        val installed = store.install(server.baseUrl, region, setOf(PackKind.SEARCH_INDEX))
        assertEquals(listOf("$index.xz bytes=$saved-"), server.requests.filter { it.startsWith(index) })
        assertTrue(installed.file(PackKind.SEARCH_INDEX)!!.readBytes().contentEquals(files.getValue(index)))
        assertFalse(dirFiles().any { it.endsWith(".part") })
    }

    @Test
    fun aHalfDownloadedGzipCopyGoesOnceTheXzCopyIsIn() = runBlocking {
        // Left by an earlier attempt through the gzip copy (an app version without xz).
        File(root, "amsterdam").mkdirs()
        File(root, "amsterdam/$index.gz.part").writeBytes(files.getValue("$index.gz").copyOfRange(0, 100))
        val store = PackStore(root, http)
        store.install(server.baseUrl, region(store), PackKind.DEFAULT)
        assertFalse(dirFiles().any { it.endsWith(".part") })
    }

    private fun expectIntegrityError(prefix: String) = runBlocking {
        val store = PackStore(root, http)
        try {
            store.install(server.baseUrl, region(store), setOf(PackKind.SEARCH_INDEX))
            fail("expected an integrity error")
        } catch (e: PackIntegrityException) {
            assertTrue(e.message!!, e.message!!.startsWith(prefix))
        }
        assertFalse(dirFiles().any { it.startsWith(index) })
    }

    @Test
    fun aCopyOfAnotherFileIsRejected() {
        files["$index.xz"] = xz(Random(4).nextBytes(500))
        publish()
        expectIntegrityError("$index:")
    }

    @Test
    fun notXzIsAnIntegrityError() {
        publishIndex(files.getValue(index), served = gzip(files.getValue(index)))
        expectIntegrityError("$index.xz: not a valid xz file")
    }

    @Test
    fun aCorruptCopyIsAnIntegrityError() {
        val copy = xz(files.getValue(index))
        copy[copy.size / 2] = (copy[copy.size / 2].toInt() xor 0x55).toByte()
        publishIndex(files.getValue(index), served = copy)
        expectIntegrityError("$index")
    }

    @Test
    fun aCopyThatNeedsTooMuchMemoryIsRefused() {
        // The tool's fixture with its block header asking for a 64 MiB dictionary (xz -9's): the store
        // refuses it before allocating anything rather than take that much memory on a phone.
        val text = (0 until 200).joinToString("") { "Orbit xz fixture line $it: Damrak ${it * 7 % 100}, Amsterdam\n" }.toByteArray()
        val copy = Base64.getDecoder().decode(XZ_TOOL_FIXTURE)
        val header = 12
        val size = ((copy[header].toInt() and 0xff) + 1) * 4
        assertEquals("LZMA2 filter", 0x21, copy[header + 2].toInt())
        copy[header + 4] = 28 // dictionary 64 MiB
        val crc = CRC32().apply { update(copy, header, size - 4) }.value
        for (i in 0 until 4) copy[header + size - 4 + i] = (crc ushr (8 * i)).toByte()
        publishIndex(text, served = copy)
        expectIntegrityError("$index.xz: not a valid xz file")
    }

    @Test
    fun aCopyThatInflatesBeyondTheFileIsCutShort() {
        publishIndex(files.getValue(index), served = xz(ByteArray(1 shl 20)))
        expectIntegrityError("$index: $index.xz inflates beyond")
    }

    @Test
    fun theStorageCheckHoldsRoomForTheXzCopy() = runBlocking {
        val store = PackStore(root, http)
        val region = region(store)
        val need = StorageCheck.need(region, setOf(PackKind.SEARCH_INDEX), null)
        val file = region.files.getValue(PackKind.SEARCH_INDEX)
        assertEquals(file.xz!!.bytes, need.downloadBytes)
        assertEquals(file.bytes, need.installedBytes)
        assertEquals(file.bytes + file.xz!!.bytes, need.peakBytes)
    }

    private companion object {
        /** `xz -c -T1 --lzma2=preset=9e,dict=8MiB` of the 200 fixture lines (9,470 bytes). */
        const val XZ_TOOL_FIXTURE =
            "/Td6WFoAAATm1rRGAgAhARYAAAB0L+Wj4CT9AjtdACeciEa5nR5R1zaLewOE2PUpbVWhBYKgbDpruhFiO0soOwflm+1KiWDkG+pj" +
                "W5E8ATXWIx9imA2A/qIgNOyb2o29j/ZzymZaXmfG2eHTYiTAKCfZ0YyB3DBTh8UDWj2cxTcwXNnlCVQHxUMYVygkPJRYQOqUlY3c" +
                "uEfo7OWHutaFHUGT+hXtw0owAAxstjTTYfpGyuatTQt2tPq4+D63SiXpbWY6JKcqNF2slc+Wg9Cp1ykXMTXjrN6YeS0dZskdlyPi" +
                "PX/s1qRiVBJL1m/pP8j7LVKVSDSZsLnnljCzPwedo/vUjOT5pvPIvZPdLuCjDBILFM6mhj49vN5RIh4RYa8WcoODnmHVoMXu/v34" +
                "7zvamlM2LjjW+s4+r6OmrPVfgNtYoKemxkE0pEZplgdWu257+EvfG/F4TCBexIgRCySZZ8OZZ7tu861tRwbXRCbNJum1lNf++xx0" +
                "C6N5m8xZ7BcD25b/iSwXUJIiaYktjGdxIGbkrF8pE/nuJ82RG+gqRLQ0fvSx7Lwwimfu4duG//1QyvxMafZSNEDfRlTmqb8fI+41" +
                "fWeiiYjTyrzk83J3zQj7x7Q7JzmQW0dFkz5mTl0amh7dpvkPqfGQc/5YQaa+zpQK57wh67H1KI0NfFet73bTy6uDoJXafXDbX0px" +
                "WG+Igzt788LmF1i7ElKsjw7Ww3ebMyvOfiTA8+jnfsIUXnmfsAWF+BmP6SD03ePEeQM0hMcqYvv+tjdxR6sTmgnrKOp5CEIqetB7" +
                "1AAAACoqxXv+fGUuAAHXBP5JAABRiRwgscRn+wIAAAAABFla"
    }
}
