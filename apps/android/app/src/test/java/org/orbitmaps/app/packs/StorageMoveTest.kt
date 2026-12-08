package org.orbitmaps.app.packs

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/** The storage location choice ([StorageLocation]) and moving the packs between locations ([PackMover]). */
class StorageMoveTest {
    private lateinit var tmp: File
    private lateinit var from: File
    private lateinit var to: File

    @Before
    fun setUp() {
        tmp = Files.createTempDirectory("move").toFile()
        from = File(tmp, "internal/packs").apply { mkdirs() }
        to = File(tmp, "sd/packs")
    }

    @After
    fun tearDown() {
        tmp.deleteRecursively()
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** A region folder as PackStore writes it: files plus a region.json that lists them. */
    private fun region(id: String, map: ByteArray = ByteArray(5000) { (it % 251).toByte() }, extra: Map<String, ByteArray> = emptyMap()) {
        val dir = File(from, id).apply { mkdirs() }
        File(dir, "$id.pmtiles").writeBytes(map)
        File(dir, "$id-search.json").writeText("{}")
        extra.forEach { (n, b) -> File(dir, n).writeBytes(b) }
        val files = JSONObject()
            .put("map", JSONObject().put("name", "$id.pmtiles").put("bytes", map.size).put("sha256", sha(map)))
            .put("search", JSONObject().put("name", "$id-search.json").put("bytes", 2).put("sha256", sha("{}".toByteArray())))
        File(dir, PackStore.REGION_JSON).writeText(
            JSONObject().put("id", id).put("name", id).put("bbox", JSONArray(listOf(1.0, 2.0, 3.0, 4.0)))
                .put("center", JSONArray(listOf(2.0, 3.0))).put("version", "20261101").put("files", files).toString(),
        )
    }

    // ---- selection ------------------------------------------------------------

    @Test
    fun theCardIsTheFirstRemovableMountedSecondaryVolume() {
        val phone = File("/storage/emulated/0/Android/data/x/files")
        val usb = File("/storage/AAAA-1111/Android/data/x/files")
        val sd = File("/storage/BBBB-2222/Android/data/x/files")
        val dirs = listOf(phone, null, sd)
        assertEquals(sd, StorageLocation.sdBase(dirs, removable = { true }, mounted = { true }))
        // Entry 0 is the phone's own shared storage, never the card, even if it claims to be removable.
        assertNull(StorageLocation.sdBase(listOf(phone), removable = { true }, mounted = { true }))
        assertNull(StorageLocation.sdBase(listOf(phone, null), removable = { true }, mounted = { true }))
        assertNull(StorageLocation.sdBase(dirs, removable = { false }, mounted = { true }))
        assertNull(StorageLocation.sdBase(dirs, removable = { true }, mounted = { false }))
        assertEquals(usb, StorageLocation.sdBase(listOf(phone, usb, sd), removable = { true }, mounted = { true }))
    }

    @Test
    fun resolveFollowsTheChoiceAndFallsBackWhenTheCardIsGone() {
        val internal = File("/data/user/0/app/files")
        val sd = File("/storage/BBBB-2222/Android/data/app/files")
        val onCard = StorageLocation.resolve(StorageChoice.SD_CARD, internal, sd)
        assertEquals(File(sd, "packs"), onCard.root)
        assertFalse(onCard.unavailable)
        val gone = StorageLocation.resolve(StorageChoice.SD_CARD, internal, null)
        assertEquals(File(internal, "packs"), gone.root)
        assertEquals(StorageChoice.INTERNAL, gone.using)
        assertTrue(gone.unavailable)
        val phone = StorageLocation.resolve(StorageChoice.INTERNAL, internal, sd)
        assertEquals(File(internal, "packs"), phone.root)
        assertFalse(phone.unavailable)
    }

    @Test
    fun choicesParseAndOnlyAPresentOtherVolumeCanBeMovedTo() {
        assertEquals(StorageChoice.SD_CARD, StorageChoice.parse("sd"))
        assertEquals(StorageChoice.INTERNAL, StorageChoice.parse(null))
        assertEquals(StorageChoice.INTERNAL, StorageChoice.parse("floppy"))
        val vols = listOf(
            StorageVolume(StorageChoice.INTERNAL, File("a"), 10, 100),
            StorageVolume(StorageChoice.SD_CARD, null, 0, 0),
        )
        assertFalse(StorageLocation.canMoveTo(StorageChoice.SD_CARD, StorageChoice.INTERNAL, vols))
        val withCard = vols.dropLast(1) + StorageVolume(StorageChoice.SD_CARD, File("b"), 50, 100)
        assertTrue(StorageLocation.canMoveTo(StorageChoice.SD_CARD, StorageChoice.INTERNAL, withCard))
        assertFalse(StorageLocation.canMoveTo(StorageChoice.INTERNAL, StorageChoice.INTERNAL, withCard))
    }

    @Test
    fun volumeLines() {
        val fmt = { b: Long -> "${b / 1_000_000_000} GB" }
        assertEquals("12 GB free of 59 GB", StorageLocation.volumeLine(StorageVolume(StorageChoice.SD_CARD, File("x"), 12_400_000_000, 59_000_000_000), fmt))
        assertEquals("Not inserted", StorageLocation.volumeLine(StorageVolume(StorageChoice.SD_CARD, null, 0, 0), fmt))
    }

    // ---- the move ----------------------------------------------------------------

    @Test
    fun planListsRegionsAndSkipsFoldersThatAreNotPacks() {
        region("amsterdam")
        region("delhi")
        File(from, "stray").apply { mkdirs() }.resolve("x.bin").writeText("not a pack")
        val plan = PackMover().plan(from, to)
        assertEquals(listOf("amsterdam", "delhi"), plan.regions.map { it.id })
        assertEquals(plan.regions.sumOf { it.bytes }, plan.totalBytes)
        assertEquals(0L, plan.alreadyThere)
        assertEquals(plan.totalBytes, plan.toCopyBytes)
    }

    @Test
    fun copiesVerifiesAndOnlyThenTheOriginalsCanGo() = runBlocking {
        region("amsterdam")
        region("delhi", extra = mapOf("delhi-valhalla.tar" to ByteArray(3000) { 7 }))
        val mover = PackMover(marginBytes = 0)
        val plan = mover.plan(from, to)
        val seen = ArrayList<Pair<Long, Long>>()
        val done = ArrayList<String>()
        val result = mover.copy(plan, freeBytes = 1_000_000, progress = { d, t -> seen += d to t }, afterCopy = { done += it.name })
        assertEquals(MoveResult.Copied(2, plan.totalBytes), result)
        // Everything is in place and the originals are still untouched.
        for (r in plan.regions) {
            for (f in r.files) assertEquals(f.bytes, File(to, "${r.id}/${f.name}").length())
            assertTrue(File(from, "${r.id}/${PackStore.REGION_JSON}").isFile)
        }
        assertEquals(listOf("amsterdam", "delhi"), done)
        assertEquals(plan.totalBytes to plan.totalBytes, seen.last())
        assertTrue(seen.zipWithNext().all { (a, b) -> b.first >= a.first })
        assertFalse(to.listFiles()!!.any { it.name.endsWith(PackMover.MOVING) })
        // The destination reads as a normal pack store.
        val store = PackStore(to, OkHttpClient())
        assertEquals(listOf("amsterdam", "delhi"), store.installed().map { it.pack.id })

        val freed = mover.deleteOriginals(plan)
        assertEquals(plan.totalBytes, freed)
        assertFalse(File(from, "amsterdam").exists())
        assertTrue(File(to, "delhi/delhi-valhalla.tar").isFile)
    }

    @Test
    fun refusesWhenTheCardHasNoRoom() = runBlocking {
        region("amsterdam")
        val mover = PackMover(marginBytes = 1000)
        val plan = mover.plan(from, to)
        val r = mover.copy(plan, freeBytes = plan.totalBytes + 999)
        assertEquals(MoveResult.NotEnoughSpace(plan.totalBytes + 1000, plan.totalBytes + 999), r)
        assertFalse(to.exists())
        assertTrue(File(from, "amsterdam/${PackStore.REGION_JSON}").isFile)
    }

    @Test
    fun aBadCopyIsCaughtAndLeavesTheOriginalAlone() = runBlocking {
        region("amsterdam")
        // A card that flips a byte.
        val corrupting = PackMover(
            copyFile = { a, b, onBytes ->
                PackMover.copyWithProgress(a, b, onBytes)
                if (a.name.endsWith(".pmtiles")) b.writeBytes(b.readBytes().also { it[10] = (it[10] + 1).toByte() })
            },
            marginBytes = 0,
        )
        val plan = corrupting.plan(from, to)
        val r = corrupting.copy(plan, freeBytes = 1_000_000)
        assertTrue(r.toString(), r is MoveResult.Failed)
        assertTrue((r as MoveResult.Failed).message.contains("checksum"))
        assertFalse(File(to, "amsterdam").exists())
        assertTrue(File(from, "amsterdam/amsterdam.pmtiles").isFile)
        assertEquals(5000L, File(from, "amsterdam/amsterdam.pmtiles").length())
    }

    @Test
    fun aTruncatedCopyIsCaught() = runBlocking {
        region("amsterdam")
        val truncating = PackMover(
            copyFile = { a, b, onBytes ->
                PackMover.copyWithProgress(a, b, onBytes)
                if (a.name.endsWith(".pmtiles")) b.writeBytes(b.readBytes().copyOf(100))
            },
            marginBytes = 0,
        )
        val r = truncating.copy(truncating.plan(from, to), freeBytes = 1_000_000)
        assertTrue(r is MoveResult.Failed)
        assertFalse(File(to, "amsterdam").exists())
    }

    @Test
    fun aMoveThatStoppedCarriesOnWithoutCopyingFinishedRegionsAgain() = runBlocking {
        region("amsterdam")
        region("delhi")
        var copies = 0
        var failDelhi = true
        val mover = PackMover(
            copyFile = { a, b, onBytes ->
                if (failDelhi && a.parentFile.name == "delhi") throw java.io.IOException("card removed")
                copies++
                PackMover.copyWithProgress(a, b, onBytes)
            },
            marginBytes = 0,
        )
        val first = mover.copy(mover.plan(from, to), freeBytes = 1_000_000)
        assertEquals(MoveResult.Failed("card removed"), first)
        // Amsterdam is complete in the destination, Delhi is not there under its real name, the originals are all still in place.
        assertTrue(File(to, "amsterdam/${PackStore.REGION_JSON}").isFile)
        assertFalse(File(to, "delhi").exists())
        assertTrue(File(from, "delhi/${PackStore.REGION_JSON}").isFile)
        assertTrue(File(from, "amsterdam/${PackStore.REGION_JSON}").isFile)

        failDelhi = false
        copies = 0
        val plan = mover.plan(from, to)
        assertEquals(File(from, "amsterdam").walkTopDown().filter { it.isFile }.sumOf { it.length() }, plan.alreadyThere)
        val second = mover.copy(plan, freeBytes = plan.toCopyBytes + 10)
        assertTrue(second is MoveResult.Copied)
        // Only Delhi's three files were copied this time.
        assertEquals(3, copies)
        assertTrue(File(to, "delhi/${PackStore.REGION_JSON}").isFile)
    }

    @Test
    fun aStaleCopyInTheDestinationIsReplaced() = runBlocking {
        region("amsterdam")
        val mover = PackMover(marginBytes = 0)
        assertTrue(mover.copy(mover.plan(from, to), 1_000_000) is MoveResult.Copied)
        // The region is updated in the original (new map), then moved again.
        region("amsterdam", map = ByteArray(6000) { 9 })
        val plan = mover.plan(from, to)
        assertEquals(0L, plan.alreadyThere)
        assertTrue(mover.copy(plan, 1_000_000) is MoveResult.Copied)
        assertEquals(6000L, File(to, "amsterdam/amsterdam.pmtiles").length())
    }

    @Test
    fun partialDownloadsMoveToo() = runBlocking {
        region("amsterdam", extra = mapOf("amsterdam-valhalla.tar.part" to ByteArray(700)))
        val mover = PackMover(marginBytes = 0)
        assertTrue(mover.copy(mover.plan(from, to), 1_000_000) is MoveResult.Copied)
        assertEquals(700L, File(to, "amsterdam/amsterdam-valhalla.tar.part").length())
    }

    @Test
    fun aCompactRegionMovesWithItsTileFolderAndGzipCopies() = runBlocking {
        // What PackStore writes for a region downloaded through gzip copies.
        val dir = File(from, "delhi").apply { mkdirs() }
        val gz = java.io.ByteArrayOutputStream().also { o -> java.util.zip.GZIPOutputStream(o).use { it.write("{\"v\":1}".toByteArray()) } }.toByteArray()
        File(dir, "delhi-search.json.gz").writeBytes(gz)
        val tiles = File(dir, "delhi-valhalla.0123456789abcdef.tiles")
        File(tiles, "2/000/683").mkdirs()
        File(tiles, "2/000/683/588.gph.gz").writeBytes(ByteArray(3000) { 1 })
        File(tiles, "0/002").mkdirs()
        File(tiles, "0/002/674.gph.gz").writeBytes(ByteArray(1000) { 2 })
        val plainSha = sha("{\"v\":1}".toByteArray())
        val files = JSONObject()
            .put("search", JSONObject().put("name", "delhi-search.json.gz").put("bytes", 7).put("sha256", plainSha).put("stored", "gzip")
                .put("gzip", JSONObject().put("name", "delhi-search.json.gz").put("bytes", gz.size).put("sha256", sha(gz))))
            .put("routing", JSONObject().put("name", tiles.name).put("bytes", 9000).put("sha256", "d".repeat(64)).put("stored", "tiles"))
        File(dir, PackStore.REGION_JSON).writeText(
            JSONObject().put("id", "delhi").put("name", "Delhi").put("bbox", JSONArray(listOf(1.0, 2.0, 3.0, 4.0)))
                .put("center", JSONArray(listOf(2.0, 3.0))).put("version", "20261101").put("files", files).toString(),
        )
        val mover = PackMover(marginBytes = 0)
        val plan = mover.plan(from, to)
        assertEquals(gz.size + 4000L + File(dir, PackStore.REGION_JSON).length(), plan.totalBytes)
        assertTrue(plan.regions.single().files.any { it.name == "${tiles.name}/2/000/683/588.gph.gz" })
        assertTrue(mover.copy(plan, 1_000_000) is MoveResult.Copied)
        val moved = PackStore(to, OkHttpClient()).installed("delhi")!!
        assertTrue(moved.file(PackKind.ROUTING)!!.isDirectory)
        assertEquals(3000L, File(to, "delhi/${tiles.name}/2/000/683/588.gph.gz").length())
        assertEquals("{\"v\":1}", PackFiles.readText(moved.file(PackKind.SEARCH)!!))
        // Moved again: already there.
        assertEquals(mover.plan(from, to).totalBytes, mover.plan(from, to).alreadyThere)
        // A gzip copy that does not match its checksum is caught.
        File(to, "delhi").deleteRecursively()
        File(dir, "delhi-search.json.gz").writeBytes(gz.copyOf().also { it[gz.size - 1] = (it[gz.size - 1].toInt() xor 1).toByte() })
        assertTrue(mover.copy(mover.plan(from, to), 1_000_000) is MoveResult.Failed)
    }

    @Test
    fun nothingToMoveIsFine() = runBlocking {
        val mover = PackMover(marginBytes = 0)
        val plan = mover.plan(from, to)
        assertTrue(plan.isEmpty)
        assertEquals(MoveResult.Copied(0, 0), mover.copy(plan, 0))
    }
}
