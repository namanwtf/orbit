package org.orbitmaps.app.packs

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.orbitmaps.app.routing.ValhallaConfigWriter
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** A region as stored on the device: only the files that were actually downloaded and verified. */
data class InstalledRegion(val pack: RegionPack, val dir: File) {
    fun file(kind: PackKind): File? = pack.files[kind]?.let { File(dir, it.name) }?.takeIf { it.isFile }

    fun bytesOnDisk(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L
}

class PackIntegrityException(message: String) : IOException(message)

/**
 * Downloads, verifies and stores region packs under [root] (the app's private
 * files dir). Plain JVM code (no Android types) so it is unit-tested on the JVM.
 *
 * Layout: root/<region id>/<file name> plus root/<region id>/region.json, the
 * manifest entry for the files present, and root/<region id>/valhalla.json, the
 * on-device router's config for the region's routing tar. A file is written to "<name>.part",
 * checked against the manifest's byte count and SHA-256, then renamed, so a
 * half-downloaded or tampered file is never used. Interrupted downloads resume
 * with an HTTP Range request.
 */
class PackStore(
    private val root: File,
    private val http: OkHttpClient,
    /** Valhalla's default config (valhalla-mobile's bundled one unless a test passes its own). */
    private val routingDefaults: () -> String = ValhallaConfigWriter::bundledDefaults,
) {

    fun interface Progress {
        fun onProgress(doneBytes: Long, totalBytes: Long)
    }

    suspend fun fetchManifest(baseUrl: String): PackManifest = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(join(baseUrl, "packs.json")).build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IOException("packs.json: HTTP ${res.code}")
            PackManifest.parse(res.body.string())
        }
    }

    fun installed(): List<InstalledRegion> {
        val dirs = root.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val meta = File(dir, REGION_JSON)
            if (!meta.isFile) return@mapNotNull null
            runCatching { InstalledRegion(RegionPack.fromJson(JSONObject(meta.readText())), dir) }.getOrNull()
        }.sortedBy { it.pack.name }
    }

    fun installed(id: String): InstalledRegion? = installed().firstOrNull { it.pack.id == id }

    /**
     * Download [kinds] of [region] from [baseUrl]. Files already present with
     * the right hash are kept (an update only fetches what changed).
     */
    suspend fun install(baseUrl: String, region: RegionPack, kinds: Set<PackKind>, progress: Progress? = null): InstalledRegion =
        withContext(Dispatchers.IO) {
            val dir = File(root, region.id).apply { mkdirs() }
            // Map first: it is what makes the region usable; then search and features.
            val wanted = region.files.filterKeys { it in kinds }.toSortedMap(compareBy { it.ordinal })
            val total = wanted.values.sumOf { it.bytes }
            var done = 0L
            val previous = installed(region.id)?.pack?.files.orEmpty()
            val present = mutableMapOf<PackKind, PackFile>()
            // Keep files of kinds not requested this time if they are still installed.
            for ((k, f) in previous) if (k !in kinds && File(dir, f.name).isFile) present[k] = f
            for ((kind, file) in wanted) {
                currentCoroutineContext().ensureActive()
                val target = File(dir, file.name)
                val upToDate = previous[kind]?.sha256 == file.sha256 && target.isFile && target.length() == file.bytes
                if (!upToDate) {
                    download(join(baseUrl, file.name), file, target) { d, _ -> progress?.onProgress(done + d, total) }
                }
                done += file.bytes
                progress?.onProgress(done, total)
                present[kind] = file
                writeMeta(dir, region.copy(files = present.toMap()))
            }
            // The on-device router reads the routing tar through a Valhalla config next to it.
            val routing = present[PackKind.ROUTING]?.let { File(dir, it.name) }
            if (routing != null) ValhallaConfigWriter.write(routing, routingDefaults())
            // Remove files that belonged to an older version of the pack.
            val keep = present.values.map { it.name }.toSet() + REGION_JSON + (if (routing != null) setOf(ValhallaConfigWriter.FILE_NAME) else emptySet())
            dir.listFiles()?.filter { it.name !in keep && !it.name.endsWith(PART) }?.forEach { it.delete() }
            InstalledRegion(region.copy(files = present.toMap()), dir)
        }

    fun delete(id: String): Boolean {
        val dir = File(root, id)
        if (dir.parentFile?.canonicalPath != root.canonicalPath) return false
        return dir.deleteRecursively()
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
        val builder = Request.Builder().url(url)
        if (have > 0) builder.header("Range", "bytes=$have-")
        http.newCall(builder.build()).execute().use { res ->
            if (!res.isSuccessful) throw IOException("${file.name}: HTTP ${res.code}")
            val append = have > 0 && res.code == 206
            if (!append) {
                // Server ignored the range: start over.
                have = 0
                digest.reset()
            }
            FileOutputStream(part, append).use { out ->
                val ctx = currentCoroutineContext()
                res.body.byteStream().use { input ->
                    copyHashing(input, out, digest) { n ->
                        ctx.ensureActive()
                        progress.onProgress(have + n, file.bytes)
                    }
                }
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

    private fun writeMeta(dir: File, region: RegionPack) {
        val tmp = File(dir, "$REGION_JSON.tmp")
        tmp.writeText(region.toJson().toString(1))
        val dst = File(dir, REGION_JSON)
        if (!tmp.renameTo(dst)) {
            dst.delete()
            tmp.renameTo(dst)
        }
    }

    companion object {
        const val REGION_JSON = "region.json"
        private const val PART = ".part"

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
