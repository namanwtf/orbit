package org.orbitmaps.app.packs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.orbitmaps.app.privacy.OnlinePurpose
import org.orbitmaps.app.routing.ValhallaConfigWriter
import org.tukaani.xz.XZIOException
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipException

/**
 * A region as stored on the device: only the files that were actually
 * downloaded and verified. [pending] lists the kinds a first download still
 * has to fetch and verify; while it is not empty the region is incomplete:
 * not installed, not on the map, only offered to continue or remove.
 * [unreadableIndex] is the SHA-256 of a binary search index this app could not
 * read (another format version, word lists or Unicode tables): the region then
 * takes the search file instead until the binary index is rebuilt
 * ([RegionPack.serving], [PackStore.searchIndexUnusable]).
 */
data class InstalledRegion(
    val pack: RegionPack,
    val dir: File,
    val pending: Set<PackKind> = emptySet(),
    val unreadableIndex: String? = null,
) {
    /** Every requested file is in and verified. */
    val complete: Boolean get() = pending.isEmpty()

    /**
     * The file place search reads: the binary search index when the phone has it, else the search file
     * (packs without a binary index, installs from before it, or one this app could not read). Null: none.
     */
    fun searchFile(): File? = file(PackKind.SEARCH_INDEX) ?: file(PackKind.SEARCH)

    /** The manifest entry of [searchFile] (its SHA-256 tells a republished search apart). */
    val searchPack: PackFile? get() = pack.files[PackKind.SEARCH_INDEX] ?: pack.files[PackKind.SEARCH]

    /**
     * The stored file of [kind]: a file, or for routing tiles kept as a folder
     * ([PackStorage.TILES]) that folder. Null when it is not on the phone.
     */
    fun file(kind: PackKind): File? = pack.files[kind]?.let { f ->
        File(dir, f.name).takeIf { if (f.stored == PackStorage.TILES) it.isDirectory else it.isFile }
    }

    /**
     * The phone holds [file] (the manifest's) as the [kind] of this region: the same SHA-256, and
     * what is stored for it is there at its size (the plain file, its gzip copy, or a tile folder).
     */
    fun holds(kind: PackKind, file: PackFile): Boolean {
        val have = pack.files[kind] ?: return false
        if (have.sha256 != file.sha256) return false
        val stored = File(dir, have.name)
        return when (have.stored) {
            PackStorage.PLAIN -> stored.isFile && stored.length() == file.bytes
            PackStorage.GZIP -> stored.isFile && stored.length() == have.gzip?.bytes
            PackStorage.TILES -> stored.isDirectory
        }
    }

    /** Disk I/O: call it off the main thread. */
    fun bytesOnDisk(): Long = dir.listFiles()?.sumOf { PackFiles.sizeOf(it) } ?: 0L
}

class PackIntegrityException(message: String) : IOException(message)

/** The pack server answered with an HTTP error [code] (a 404 is not worth retrying, a 503 is). */
open class PackHttpException(val code: Int, message: String) : IOException(message)

/**
 * File [kind] of a region is not on the server (HTTP 404 or 410, [MovedFile.isGone]), its gzip
 * and xz copies included: the region list the download started from may name a file replaced since.
 */
class PackFileGoneException(val kind: PackKind, code: Int, message: String) : PackHttpException(code, message)

/**
 * Downloads, verifies and stores region packs under [root] (the app's private
 * files dir). Plain JVM code (no Android types) so it is unit-tested on the JVM.
 *
 * Layout: root/<region id>/<file name> plus root/<region id>/region.json, the
 * manifest entry for the files present (each under the name it is stored as),
 * and root/<region id>/valhalla.json, the on-device router's config for the
 * region's routing tar. A file is written to "<name>.part", checked against the
 * manifest's byte count and SHA-256, then renamed, so a half-downloaded or
 * tampered file is never used. Interrupted downloads resume with an HTTP Range
 * request.
 *
 * The files the map reads ([PackKind.READ_BY_MAP]) are stored under a name of
 * their own for each version ([storedName]: "amsterdam.<hash>.pmtiles"), so an
 * update in place never puts new bytes behind a path the map already has open.
 * Packs installed by older versions keep their plain names until the file
 * changes; the store only ever renames within the region folder (no links, no
 * copies), which works on an SD card as on the phone's own storage.
 *
 * When the manifest lists a gzip copy of a file ([PackFile.gzip]), that copy is
 * downloaded instead (a third of the size for routing tiles) and decompressed
 * with java.util.zip while it streams in. The compressed bytes are kept in
 * "<name>.gz.part" until the file is verified, so an interrupted download still
 * resumes; the content is checked against the uncompressed size and SHA-256 as
 * above. Manifests without copies download the plain file.
 *
 * The manifest may also list an xz copy ([PackFile.xz]): smaller than the gzip one (measured
 * on Amsterdam: the search index 18 %, road features 24 %, routing tiles 32 %). It is downloaded
 * first, the same way ("<name>.xz.part", decompressed with XZ for Java and checked as above),
 * and what it inflates to goes into the same stored form as from the gzip copy: the plain
 * file, the tile folder, or for a file kept as gzip a gzip file made on the phone. Reads of a
 * stored file never see which copy it came through. When the server has no xz copy, or the
 * one it has does not check out, the gzip copy (then the plain file) is downloaded instead.
 *
 * Files downloaded through a gzip copy are kept compact ([CompactStorage]): the
 * search index and road features as the verified copy itself, the routing tar as
 * a folder of gzip-compressed Valhalla tiles split out of it while it inflates
 * ([ValhallaTiles]). region.json records the form of each file ([PackFile.stored]);
 * files stored plain by older versions stay as they are until they change.
 */
class PackStore(
    /** The folder packs are stored in, read each time: it follows the storage location setting ([StorageLocation]). */
    private val rootDir: () -> File,
    private val http: OkHttpClient,
    /** Valhalla's default config (valhalla-mobile's bundled one unless a test passes its own). */
    private val routingDefaults: () -> String = ValhallaConfigWriter::bundledDefaults,
) {
    constructor(
        root: File,
        http: OkHttpClient,
        routingDefaults: () -> String = ValhallaConfigWriter::bundledDefaults,
    ) : this({ root }, http, routingDefaults)

    private val root: File get() = rootDir()

    fun interface Progress {
        fun onProgress(doneBytes: Long, totalBytes: Long)
    }

    suspend fun fetchManifest(baseUrl: String): PackManifest = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(join(baseUrl, "packs.json")).tag(OnlinePurpose::class.java, OnlinePurpose.REGION_LIST).build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw PackHttpException(res.code, "packs.json: HTTP ${res.code}")
            PackManifest.parse(res.body.byteStream().use { DownloadCap.readManifest(it) })
        }
    }

    /** Regions whose every file is in and verified, by name. Disk I/O. */
    fun installed(): List<InstalledRegion> = stored().filter { it.complete }

    /** Region [id] when it is completely installed. */
    fun installed(id: String): InstalledRegion? = stored(id)?.takeIf { it.complete }

    /** First downloads that stopped before every file was verified (they continue or are removed). */
    fun incomplete(): List<InstalledRegion> = stored().filter { !it.complete }

    /** Everything with a region.json: installed regions and incomplete first downloads. */
    fun stored(): List<InstalledRegion> {
        val dirs = root.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull(::read).sortedBy { it.pack.name }
    }

    /** Region [id] as stored, complete or not: the files verified so far. */
    fun stored(id: String): InstalledRegion? = regionDir(id)?.let(::read)?.takeIf { it.pack.id == id }

    private fun read(dir: File): InstalledRegion? {
        val meta = File(dir, REGION_JSON)
        if (!meta.isFile) return null
        return runCatching {
            val o = JSONObject(meta.readText())
            val pending = o.optJSONArray(PENDING)?.let { a -> (0 until a.length()).mapNotNull { PackKind.fromKey(a.optString(it)) } }.orEmpty()
            val unreadable = o.optString(UNREADABLE_INDEX).takeIf { it.matches(SHA256) }
            InstalledRegion(RegionPack.fromJson(o), dir, pending.toSet(), unreadable)
        }.getOrNull()
    }

    /**
     * Download [kinds] of [region] from [baseUrl]. Files already present with
     * the right hash are kept (an update only fetches what changed, a retry of
     * a stopped first download only what is not verified yet).
     *
     * region.json is rewritten after every verified file. For a first
     * download it lists the files verified so far and, under "pending", the
     * kinds still to come, so a download that fails half-way is stored as
     * incomplete ([InstalledRegion.complete] false) and never looks installed.
     * For an update of an installed region it keeps the installed version and
     * lists, per kind, the newest verified file, so the region stays usable
     * (and the update still offered) until the last file is in.
     */
    suspend fun install(baseUrl: String, region: RegionPack, kinds: Set<PackKind>, progress: Progress? = null): InstalledRegion =
        withContext(Dispatchers.IO) {
            val dir = File(root, region.id).apply { mkdirs() }
            val stored = stored(region.id)
            // A binary index this app could not read stays marked while the region still has that one.
            val unreadable = stored?.unreadableIndex?.takeIf { it == region.files[PackKind.SEARCH_INDEX]?.sha256 }
            // Map first: it is what makes the region usable; then search and features. Place search once: the
            // binary index where the region has one (the search file it replaces goes once it is in), else the file.
            val wanted = region.files.filterKeys { it in region.serving(kinds, unreadable) }.toSortedMap(compareBy { it.ordinal })
            val installedBefore = stored?.takeIf { it.complete }
            val previous = stored?.pack?.files.orEmpty()
            fun onDisk(f: PackFile) = File(dir, f.name).let { if (f.stored == PackStorage.TILES) it.isDirectory else it.isFile }
            // The installed file is [file] (same hash and size), whatever name and form it is stored in.
            fun upToDate(kind: PackKind, file: PackFile): Boolean = stored?.holds(kind, file) == true
            // Progress counts the bytes that come over the network: an update only those of the changed files.
            val total = wanted.filter { (k, f) -> !upToDate(k, f) }.values.sumOf { it.downloadBytes }
            var done = 0L
            // Files of kinds not requested this time stay if they are still on the phone.
            val kept = previous.filter { (k, f) -> k !in kinds && onDisk(f) }
            val verified = mutableMapOf<PackKind, PackFile>()
            // Kept under the name and in the form it has (a pack from an older app version keeps its plain file).
            for ((kind, file) in wanted) {
                if (!upToDate(kind, file)) continue
                val prev = previous.getValue(kind)
                verified[kind] = file.copy(name = prev.name, stored = prev.stored, gzip = if (prev.stored == PackStorage.GZIP) prev.gzip else file.gzip)
            }
            fun record() {
                if (installedBefore != null) {
                    writeMeta(dir, installedBefore.pack.copy(files = previous.filterValues(::onDisk) + verified), emptySet(), unreadable)
                } else {
                    writeMeta(dir, region.copy(files = kept + verified), wanted.keys - verified.keys, unreadable)
                }
            }
            // A first download is listed (as incomplete) before its first byte arrives.
            if (installedBefore == null) record()
            for ((kind, file) in wanted) {
                currentCoroutineContext().ensureActive()
                if (kind in verified) continue
                val perFile = Progress { d, _ -> progress?.onProgress(minOf(done + d, total), total) }
                // Map-update fast path: when this is an update whose map already on the phone is exactly the
                // delta's base, fetch the small delta and rebuild locally; ANY problem falls through to the
                // full download below. Only ever for the map, never a first download.
                val delta = file.delta
                val oldMap = if (kind == PackKind.MAP) installedBefore?.file(PackKind.MAP) else null
                val oldMapSha = if (kind == PackKind.MAP) installedBefore?.pack?.files?.get(PackKind.MAP)?.sha256 else null
                var got: PackFile? = null
                if (delta != null && oldMap != null && oldMapSha != null && oldMapSha.equals(delta.base, ignoreCase = true)) {
                    got = fetchMapViaDelta(baseUrl, file, delta, oldMap, dir, perFile)
                }
                if (got == null) {
                    got = try {
                        fetch(baseUrl, kind, file, dir, perFile)
                    } catch (e: PackHttpException) {
                        // Which file is gone, so the download can look it up in the region list again.
                        if (e !is PackFileGoneException && MovedFile.isGone(e.code)) throw PackFileGoneException(kind, e.code, e.message.orEmpty())
                        throw e
                    }
                }
                done += file.downloadBytes
                progress?.onProgress(done, total)
                verified[kind] = got
                record()
            }
            progress?.onProgress(done, total)
            val present = kept + verified
            // The on-device router reads the routing tar (or tile folder) through a Valhalla config next to it.
            val routing = present[PackKind.ROUTING]?.let { File(dir, it.name) }
            if (routing != null) ValhallaConfigWriter.write(routing, routingDefaults())
            // Complete only now: every file verified and the router's config written.
            writeMeta(dir, region.copy(files = present), emptySet(), unreadable)
            // Remove files that belonged to an older version of the pack (an older map's own name too),
            // never the ones region.json now lists. Half-downloaded files stay for a resume while a file
            // of this version could continue from them.
            val keep = present.values.map { it.name }.toSet() + REGION_JSON + (if (routing != null) setOf(ValhallaConfigWriter.FILE_NAME) else emptySet())
            val resumable = region.files.flatMap { (k, f) -> listOfNotNull(storedName(k, f) + PART, f.gzip?.let { it.name + PART }, f.xz?.let { it.name + PART }, f.delta?.let { it.name + PART }) }.toSet()
            dir.listFiles()?.filter { it.name !in keep && (!it.name.endsWith(PART) || it.name !in resumable || it.isDirectory) }?.forEach { PackFiles.remove(it) }
            InstalledRegion(region.copy(files = present), dir, unreadableIndex = unreadable)
        }

    /**
     * The binary search index [file] of region [id] cannot be used: it is taken off the region (region.json no
     * longer lists it, and it is deleted) so the region shows it needs an update, which the user starts from
     * Offline regions as any other ([MapUpdateCheck]). [damaged] true: the file is corrupt or cut short, and
     * the update downloads it again. False: it is intact but this app does not read it (another format
     * version, word lists or Unicode tables); the region is marked so the update takes the search file, until
     * the region has another binary index. Nothing is downloaded here. Returns whether the region listed
     * [file]. Disk I/O; never call it while [id] is downloading.
     */
    fun searchIndexUnusable(id: String, file: File, damaged: Boolean): Boolean {
        val region = stored(id) ?: return false
        val listed = region.pack.files[PackKind.SEARCH_INDEX] ?: return false
        if (File(region.dir, listed.name).canonicalFile != file.canonicalFile) return false
        writeMeta(
            region.dir, region.pack.copy(files = region.pack.files - PackKind.SEARCH_INDEX), region.pending,
            if (damaged) region.unreadableIndex else listed.sha256,
        )
        PackFiles.remove(File(region.dir, listed.name))
        return true
    }

    fun delete(id: String): Boolean {
        val dir = regionDir(id) ?: return false
        return dir.deleteRecursively()
    }

    /**
     * Remove the files of [kinds] from the installed region [id] (the optional terrain parts) and
     * rewrite region.json without them. Returns the bytes freed; nothing else of the region changes.
     */
    fun removeKinds(id: String, kinds: Set<PackKind>): Long {
        val stored = stored(id) ?: return 0
        val dir = stored.dir
        var freed = 0L
        for (kind in kinds) {
            val f = stored.pack.files[kind] ?: continue
            val file = File(dir, f.name)
            val n = PackFiles.sizeOf(file)
            if (!file.exists() || PackFiles.remove(file)) freed += n
        }
        writeMeta(dir, stored.pack.copy(files = stored.pack.files.filterKeys { it !in kinds }), stored.pending - kinds, stored.unreadableIndex)
        return freed
    }

    /**
     * Throw away what a cancelled download of [id] left behind: the
     * half-downloaded ".part" files, and, when the region was not installed
     * before the download started ([wasInstalled] false), the whole region
     * folder, so a cancel frees every byte it took. For an update, an older
     * map that region.json no longer lists (the new one was already in) goes
     * too. Returns the bytes freed.
     */
    fun discardPartial(id: String, wasInstalled: Boolean): Long {
        val dir = regionDir(id) ?: return 0
        if (!dir.isDirectory) return 0
        if (!wasInstalled) {
            val bytes = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
            dir.deleteRecursively()
            return bytes
        }
        var freed = 0L
        val listed = read(dir)?.pack?.files?.values?.map { it.name }?.toSet()
        val keep = listed.orEmpty() + REGION_JSON + ValhallaConfigWriter.FILE_NAME
        fun stale(f: File) = f.name.endsWith(PART) || (listed != null && f.name !in keep && !f.name.endsWith(TMP))
        // Folders too: a tile folder being split out of a download, or the tiles of a replaced version.
        dir.listFiles()?.filter { stale(it) }?.forEach { f ->
            val n = PackFiles.sizeOf(f)
            if (PackFiles.remove(f)) freed += n
        }
        return freed
    }

    /**
     * Remove older copies of the files the map reads that region.json of [id] no longer lists: an update
     * lists its new map as soon as it is verified, and removes the old one only when the whole update is
     * in, so an app closed in between leaves the old one behind. Only a file stored under another version's
     * name of a listed file ("amsterdam.<hash>.pmtiles", or the plain "amsterdam.pmtiles") goes; the
     * listed files, half-downloaded ".part" files (they resume) and anything else stay. Never call it while
     * [id] is downloading. Returns the bytes freed. Disk I/O.
     */
    fun sweepStale(id: String): Long {
        val region = stored(id) ?: return 0
        val listed = region.pack.files.filterKeys { it in PackKind.READ_BY_MAP }.values.map { it.name }.toSet()
        if (listed.isEmpty()) return 0
        val bases = listed.map(::unversioned).toSet()
        var freed = 0L
        region.dir.listFiles()?.filter { it.isFile && it.name !in listed && unversioned(it.name) in bases }?.forEach { f ->
            val n = f.length()
            if (f.delete()) freed += n
        }
        return freed
    }

    /**
     * Delete the half-downloaded bytes of [files] of region [id] (the plain file's and its copies'):
     * files the region list now names differently, whose bytes must not be resumed into the new build.
     * Returns the bytes freed. Disk I/O.
     */
    fun discardParts(id: String, files: Map<PackKind, PackFile>): Long {
        val dir = regionDir(id) ?: return 0
        var freed = 0L
        for ((kind, file) in files) {
            val tiles = CompactStorage.storedName(kind, file, PackStorage.TILES) + PART
            for (name in listOfNotNull(storedName(kind, file) + PART, file.gzip?.let { it.name + PART }, file.xz?.let { it.name + PART }, file.delta?.let { it.name + PART }, tiles.takeIf { kind == PackKind.ROUTING })) {
                val f = File(dir, name)
                val n = PackFiles.sizeOf(f)
                if (f.exists() && PackFiles.remove(f)) freed += n
            }
        }
        return freed
    }

    /** Bytes of half-downloaded files kept for [id] (they resume on the next attempt). */
    fun partialBytes(id: String): Long =
        regionDir(id)?.listFiles()?.filter { it.name.endsWith(PART) }?.sumOf { PackFiles.sizeOf(it) } ?: 0L

    /** The folder for region [id], or null when [id] would point outside [root]. */
    private fun regionDir(id: String): File? {
        val dir = File(root, id)
        return dir.takeIf { it.parentFile?.canonicalPath == root.canonicalPath }
    }

    /** The folder region packs are stored in (for the free-space check). */
    val directory: File get() = root

    /**
     * Rebuild the map [file] from the delta [delta] and the old map [oldMap] already on the phone, and
     * return it as stored (the versioned [storedName], [PackStorage.PLAIN]), or null to fall back to the
     * full download. The delta blob is downloaded like any other verified file (resume/[DownloadCap]/size
     * +SHA-256 via [download]) into "<delta name>.part", then applied; the rebuilt map's SHA-256 is checked
     * against the manifest's (defense in depth — [PmTilesDelta.apply] already checks its own recorded one).
     *
     * On ANY failure (delta not on the server, base mismatch found late, a bad delta, an apply/verify
     * failure) nothing of a wrong map is kept and null is returned, so the caller downloads the full map.
     * A half-downloaded delta is left as its ".part" for a later resume; the old map is never touched
     * (the new map lands at a name of its own, and the old version is swept later by [sweepStale]).
     */
    private suspend fun fetchMapViaDelta(baseUrl: String, file: PackFile, delta: PackDelta, oldMap: File, dir: File, progress: Progress): PackFile? {
        val deltaBlob = PackFile(delta.name, delta.bytes, delta.sha256, url = delta.url)
        val deltaFile = File(dir, delta.name)
        val newMap = File(dir, storedName(PackKind.MAP, file))
        val planned = file.downloadBytes
        // The delta is far smaller than the full map the progress total budgets for: scale it to that budget.
        val scaled = if (delta.bytes <= 0 || delta.bytes == planned) progress else Progress { d, _ -> progress.onProgress(d * planned / delta.bytes, planned) }
        try {
            download(delta.downloadUrl(baseUrl), deltaBlob, deltaFile, scaled)
            val sha = PmTilesDelta.apply(oldMap, deltaFile, newMap, file.bytes)
            if (!sha.equals(file.sha256, ignoreCase = true)) {
                newMap.delete()
                throw PackIntegrityException("${file.name}: delta rebuilt $sha, expected ${file.sha256}")
            }
            deltaFile.delete()
            return file.copy(name = newMap.name, stored = PackStorage.PLAIN)
        } catch (_: IOException) {
            // A verified-but-unusable delta and any rebuilt map go; a half download stays as ".part" to resume.
            deltaFile.delete()
            newMap.delete()
            return null
        }
    }

    /**
     * Download [file] of [kind] into the region folder [dir]: through its xz copy when the manifest has
     * one, else (or when it is not on the server or does not check out) through its gzip copy, both kept
     * in the form [CompactStorage.choose] picks, else (or when a copy is not on the server) the plain file. Returns
     * [file] as stored: its name there and its form. [progress] counts up to [PackFile.downloadBytes],
     * also when a copy is missing and a larger download replaces it. Each comes from its own "url" when
     * the manifest has one, else from [baseUrl] ([PackFile.downloadUrl]).
     */
    private suspend fun fetch(baseUrl: String, kind: PackKind, file: PackFile, dir: File, progress: Progress): PackFile {
        val plain = File(dir, storedName(kind, file))
        val planned = file.downloadBytes
        fun scaled(total: Long) = if (total == planned) progress else Progress { d, _ -> progress.onProgress(d * planned / total, planned) }
        val xz = file.xz
        if (xz != null) {
            try {
                val got = downloadCopy(xz.downloadUrl(baseUrl), kind, file, xz, Codec.XZ, dir, progress)
                // A gzip copy half-downloaded by an earlier attempt is not needed any more.
                file.gzip?.let { File(dir, it.name + PART).delete() }
                return got
            } catch (_: CopyMissingException) {
                // Not published (any more): the gzip copy, or the plain file.
            } catch (_: PackIntegrityException) {
                // Damaged, not xz, more decoder memory than allowed, or not this file: nothing of it was kept,
                // and the gzip copy (then the plain file) has checks of its own.
            }
        }
        val gz = file.gzip
        if (gz != null) {
            try {
                return downloadCopy(gz.downloadUrl(baseUrl), kind, file, gz, Codec.GZIP, dir, scaled(gz.bytes))
            } catch (_: CopyMissingException) {
                // Not published (any more): the plain file is always there.
            }
        }
        download(file.downloadUrl(baseUrl), file, plain, scaled(file.bytes))
        return file.copy(name = plain.name, stored = PackStorage.PLAIN)
    }

    /**
     * Download the compressed copy [copy] of [file] ([codec]: its gzip or xz copy) and decompress it on
     * the fly. Every compressed byte received is also appended to "<copy name>.part"; a later attempt
     * decompresses that saved prefix again and asks the server (Range) only for the rest. Checks the
     * copy's size and SHA-256 and the uncompressed content's, and never inflates more than [PackFile.bytes].
     *
     * What is kept, from either copy ([CompactStorage.choose]): for [PackStorage.GZIP] the verified gzip
     * copy itself, or, from an xz copy, the inflating content gzip-compressed into "<name>.part" as it
     * streams ([CompactStorage.GZIP_LEVEL]); for [PackStorage.TILES] a folder of compressed tiles split
     * out of the inflating tar ([ValhallaTiles]), or the plain tar when it is not a tile tar the split
     * understands; else the plain file. Memory stays bounded: everything streams in 64 KiB buffers (plus
     * the xz decoder's dictionary). Returns [file] as stored: its name there, its form, and for a gzip
     * file made here that file as its [PackFile.gzip] (what [InstalledRegion.holds] and moves check).
     */
    private suspend fun downloadCopy(url: String, kind: PackKind, file: PackFile, copy: PackFile, codec: Codec, dir: File, progress: Progress): PackFile {
        val storage = CompactStorage.choose(kind, file)
        // Kept as gzip but arriving as xz: the content is gzip-compressed here, into the inflated part's name.
        val keptDigest = if (storage == PackStorage.GZIP && codec != Codec.GZIP) MessageDigest.getInstance("SHA-256") else null
        val copyPart = File(dir, copy.name + PART)
        val plain = File(dir, storedName(kind, file))
        val part = File(dir, plain.name + PART)
        val tilesPart = File(dir, CompactStorage.storedName(kind, file, PackStorage.TILES) + PART)
        var have = 0L
        if (copyPart.isFile && copyPart.length() in 1 until copy.bytes) have = copyPart.length() else copyPart.delete()
        // "identity": the body must arrive as the copy's bytes, never re-encoded or
        // transparently decoded by the HTTP stack.
        val builder = Request.Builder().url(url).header("Accept-Encoding", "identity").tag(OnlinePurpose::class.java, OnlinePurpose.REGION_DOWNLOAD)
        if (have > 0) builder.header("Range", "bytes=$have-")
        val copyDigest = MessageDigest.getInstance("SHA-256")
        val rawDigest = MessageDigest.getInstance("SHA-256")
        var raw = 0L
        var ok = false
        var kept = storage
        var tiles: ValhallaTiles? = null
        try {
            http.newCall(builder.build()).execute().use { res ->
                if (MovedFile.isGone(res.code)) {
                    copyPart.delete()
                    throw CopyMissingException()
                }
                if (!res.isSuccessful) throw PackHttpException(res.code, "${copy.name}: HTTP ${res.code}")
                // A server that ignores the range sends the whole copy: start over.
                if (have > 0 && res.code != 206) have = 0
                // Never more than the copy's size: a server that sends more cannot fill the disk.
                DownloadCap.checkDeclared(copy.name, res.body.contentLength(), copy.bytes - have)
                val ctx = currentCoroutineContext()
                FileOutputStream(copyPart, have > 0).use { copyOut ->
                    val saved: InputStream = if (have > 0) BoundedInputStream(copyPart.inputStream(), have) else ByteArrayInputStream(ByteArray(0))
                    val network = TeeInputStream(CappedInputStream(res.body.byteStream(), copy.bytes - have, copy.name), copyOut) { n ->
                        ctx.ensureActive()
                        progress.onProgress(have + n, copy.bytes)
                    }
                    val compressed = DigestInputStream(SequenceInputStream(saved, network), copyDigest)
                    // The inflated bytes go to the plain file, to the tile split, to a gzip file made here, or (the
                    // copy is what is kept) only to the checksum.
                    val out: OutputStream? = when (storage) {
                        PackStorage.PLAIN -> FileOutputStream(part)
                        PackStorage.TILES -> {
                            tilesPart.deleteRecursively()
                            tilesPart.mkdirs()
                            ValhallaTiles(tilesPart).also { tiles = it }
                        }
                        PackStorage.GZIP -> keptDigest?.let { LevelGzip(DigestOutputStream(FileOutputStream(part), it), CompactStorage.GZIP_LEVEL) }
                    }
                    try {
                        codec.open(compressed).use { inflated ->
                            raw = copyHashing(inflated, out, rawDigest) { n ->
                                if (n > file.bytes) throw PackIntegrityException("${file.name}: ${copy.name} inflates beyond ${file.bytes} B")
                            }
                            // Anything after the compressed stream is part of the download too (and of its checksum).
                            val rest = ByteArray(BUFFER)
                            while (compressed.read(rest) >= 0) Unit
                        }
                    } finally {
                        out?.close()
                    }
                }
            }
            val copySize = copyPart.length()
            val copySha = copyDigest.digest().toHex()
            if (copySize != copy.bytes || !copySha.equals(copy.sha256, ignoreCase = true)) {
                throw PackIntegrityException("${copy.name}: expected ${copy.bytes} B / ${copy.sha256}, got $copySize B / $copySha")
            }
            val sha = rawDigest.digest().toHex()
            if (raw != file.bytes || (storage == PackStorage.PLAIN && part.length() != file.bytes) || !sha.equals(file.sha256, ignoreCase = true)) {
                throw PackIntegrityException("${file.name}: expected ${file.bytes} B / ${file.sha256}, got $raw B / $sha (from ${copy.name})")
            }
            when (storage) {
                PackStorage.PLAIN -> moveInto(part, plain)
                PackStorage.GZIP -> moveInto(if (keptDigest != null) part else copyPart, File(dir, CompactStorage.storedName(kind, file, storage)))
                PackStorage.TILES -> if (tiles?.finish()?.ok == true) {
                    moveInto(tilesPart, File(dir, CompactStorage.storedName(kind, file, storage)))
                } else {
                    // Not a tile tar this split understands: keep the tar, inflated again from the verified copy.
                    tilesPart.deleteRecursively()
                    inflateVerified(copyPart, codec, file, part)
                    moveInto(part, plain)
                    kept = PackStorage.PLAIN
                }
            }
            ok = true
        } catch (e: PackIntegrityException) {
            // Bad bytes somewhere in the copy: nothing of it is worth resuming.
            copyPart.delete()
            throw e
        } catch (e: ZipException) {
            copyPart.delete()
            throw PackIntegrityException("${copy.name}: not a valid gzip file (${e.message})")
        } catch (e: XZIOException) {
            // Not xz, corrupt, or asking for more decoder memory than [XZ_MEMORY_LIMIT_KIB].
            copyPart.delete()
            throw PackIntegrityException("${copy.name}: not a valid xz file (${e.message})")
        } finally {
            // The inflated part (or tile folder) is rebuilt from the compressed one on the next attempt.
            part.delete()
            tiles?.close()
            if (tilesPart.exists()) tilesPart.deleteRecursively()
            if (ok) copyPart.delete()
        }
        val name = CompactStorage.storedName(kind, file, kept)
        if (keptDigest == null) return file.copy(name = name, stored = kept)
        // The gzip file made here: not the published copy's bytes, so region.json describes it instead.
        return file.copy(name = name, stored = kept, gzip = PackFile(name, File(dir, name).length(), keptDigest.digest().toHex()))
    }

    /** Inflate the verified copy [copy] (compressed with [codec]) into [out] and check it against [file] again. */
    private fun inflateVerified(copy: File, codec: Codec, file: PackFile, out: File) {
        val digest = MessageDigest.getInstance("SHA-256")
        val n = codec.open(copy.inputStream()).use { input -> FileOutputStream(out).use { o -> copyHashing(input, o, digest) {} } }
        val sha = digest.digest().toHex()
        if (n != file.bytes || !sha.equals(file.sha256, ignoreCase = true)) {
            throw PackIntegrityException("${file.name}: expected ${file.bytes} B / ${file.sha256}, got $n B / $sha (from ${copy.name})")
        }
    }

    /** Replace [target] (a file or a folder) with [from]. */
    private fun moveInto(from: File, target: File) {
        if (target.exists()) PackFiles.remove(target)
        if (!from.renameTo(target)) throw IOException("Could not move ${from.name} into place")
    }

    private suspend fun download(url: String, file: PackFile, target: File, progress: Progress) {
        val part = File(target.parentFile, target.name + PART)
        val digest = MessageDigest.getInstance("SHA-256")
        var have = 0L
        if (part.isFile && part.length() in 1 until file.bytes) {
            part.inputStream().use { input -> have = copyHashing(input, null, digest) {} }
        } else {
            part.delete()
        }
        val builder = Request.Builder().url(url).tag(OnlinePurpose::class.java, OnlinePurpose.REGION_DOWNLOAD)
        if (have > 0) builder.header("Range", "bytes=$have-")
        http.newCall(builder.build()).execute().use { res ->
            if (!res.isSuccessful) throw PackHttpException(res.code, "${file.name}: HTTP ${res.code}")
            val append = have > 0 && res.code == 206
            if (!append) {
                // Server ignored the range: start over.
                have = 0
                digest.reset()
            }
            try {
                // Never more than the file's size: a server that sends more cannot fill the disk.
                DownloadCap.checkDeclared(file.name, res.body.contentLength(), file.bytes - have)
                FileOutputStream(part, append).use { out ->
                    val ctx = currentCoroutineContext()
                    CappedInputStream(res.body.byteStream(), file.bytes - have, file.name).use { input ->
                        copyHashing(input, out, digest) { n ->
                            ctx.ensureActive()
                            progress.onProgress(have + n, file.bytes)
                        }
                    }
                }
            } catch (e: PackIntegrityException) {
                part.delete()
                throw e
            }
        }
        val size = part.length()
        val sha = digest.digest().toHex()
        if (size != file.bytes || !sha.equals(file.sha256, ignoreCase = true)) {
            part.delete()
            throw PackIntegrityException("${file.name}: expected ${file.bytes} B / ${file.sha256}, got $size B / $sha")
        }
        if (target.exists()) target.delete()
        if (!part.renameTo(target)) throw IOException("Could not move ${part.name} into place")
    }

    private fun writeMeta(dir: File, region: RegionPack, pending: Set<PackKind>, unreadableIndex: String? = null) {
        val tmp = File(dir, "$REGION_JSON.tmp")
        val json = region.toJson()
        if (pending.isNotEmpty()) json.put(PENDING, org.json.JSONArray(pending.sortedBy { it.ordinal }.map { it.key }))
        if (unreadableIndex != null) json.put(UNREADABLE_INDEX, unreadableIndex)
        tmp.writeText(json.toString(1))
        val dst = File(dir, REGION_JSON)
        if (!tmp.renameTo(dst)) {
            dst.delete()
            tmp.renameTo(dst)
        }
    }

    companion object {
        const val REGION_JSON = "region.json"

        /** region.json key: the kinds a first download has not verified yet (absent once complete). */
        private const val PENDING = "pending"

        /** region.json key: the SHA-256 of a binary search index this app could not read ([InstalledRegion.unreadableIndex]). */
        private const val UNREADABLE_INDEX = "unreadable_search_index"
        private val SHA256 = Regex("[0-9a-f]{64}")
        private const val PART = ".part"
        private const val TMP = ".tmp"
        private const val BUFFER = 64 * 1024

        /**
         * Decoder memory an xz copy may ask for, in KiB: the packs use an 8 MiB dictionary (about 9 MiB to
         * decode); a copy that needs more than this is refused as invalid rather than allocated.
         */
        internal const val XZ_MEMORY_LIMIT_KIB = 16 * 1024

        /**
         * The name [file] of [kind] is stored under in the region folder: for the files the map reads
         * ([PackKind.READ_BY_MAP]) the manifest's name with the first 16 hex digits of its SHA-256 before
         * the extension ("amsterdam.pmtiles" is "amsterdam.3fa2b1c4d5e6f708.pmtiles"), so each version has
         * a path of its own; other files keep the manifest's name.
         */
        fun storedName(kind: PackKind, file: PackFile): String {
            if (kind !in PackKind.READ_BY_MAP) return file.name
            val tag = file.sha256.take(16).lowercase()
            val dot = file.name.lastIndexOf('.')
            return if (dot > 0) "${file.name.substring(0, dot)}.$tag${file.name.substring(dot)}" else "${file.name}.$tag"
        }

        private val VERSIONED = Regex("^(.+)\\.[0-9a-f]{16}(\\.[^.]+)$")

        /** [storedName] undone: "amsterdam.3fa2b1c4d5e6f708.pmtiles" is "amsterdam.pmtiles"; other names stay. */
        internal fun unversioned(name: String): String =
            VERSIONED.matchEntire(name)?.let { it.groupValues[1] + it.groupValues[2] } ?: name

        /** Base URL + file name; tolerates a missing trailing slash. */
        fun join(baseUrl: String, name: String): String = baseUrl.trim().trimEnd('/') + "/" + name

        fun sha256(file: File): String {
            val d = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { copyHashing(it, null, d) {} }
            return d.digest().toHex()
        }

        private inline fun copyHashing(
            input: java.io.InputStream,
            out: java.io.OutputStream?,
            digest: MessageDigest,
            onChunk: (Long) -> Unit,
        ): Long {
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
                out?.write(buf, 0, n)
                total += n
                onChunk(total)
            }
            return total
        }

        private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}

/** The server has no gzip or xz copy of a file (HTTP 404 or 410): download the next smallest instead. */
private class CopyMissingException : IOException()

/** How a transport copy of a pack file is compressed. */
private enum class Codec {
    GZIP {
        override fun open(input: InputStream): InputStream = GZIPInputStream(input, 64 * 1024)
    },

    /** XZ for Java (pure Java, 0BSD): about 9 MiB of memory for the packs' 8 MiB dictionary. */
    XZ {
        override fun open(input: InputStream): InputStream = XZInputStream(BufferedInputStream(input, 64 * 1024), PackStore.XZ_MEMORY_LIMIT_KIB)
    },
    ;

    abstract fun open(input: InputStream): InputStream
}

/** gzip at [level] (java.util.zip's own default is 6). */
private class LevelGzip(out: OutputStream, level: Int) : GZIPOutputStream(out, 64 * 1024) {
    init {
        def.setLevel(level)
    }
}

/** Copies every byte read from [input] to [copy]; [onRead] gets the running total. */
private class TeeInputStream(input: InputStream, private val copy: OutputStream, private val onRead: (Long) -> Unit) :
    FilterInputStream(input) {
    private var total = 0L

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) {
            copy.write(b)
            count(1)
        }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) {
            copy.write(b, off, n)
            count(n)
        }
        return n
    }

    override fun skip(n: Long): Long = throw IOException("skip is not supported")

    override fun markSupported(): Boolean = false

    private fun count(n: Int) {
        total += n
        onRead(total)
    }
}

/** At most [limit] bytes of [input]. */
private class BoundedInputStream(input: InputStream, private var limit: Long) : FilterInputStream(input) {
    override fun read(): Int {
        if (limit <= 0) return -1
        val b = super.read()
        if (b >= 0) limit--
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (limit <= 0) return -1
        val n = super.read(b, off, minOf(len.toLong(), limit).toInt())
        if (n > 0) limit -= n
        return n
    }

    override fun skip(n: Long): Long = throw IOException("skip is not supported")

    override fun available(): Int = minOf(super.available().toLong(), limit).toInt()

    override fun markSupported(): Boolean = false
}
