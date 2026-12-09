package org.orbitmaps.app.transit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.orbitmaps.app.packs.PackFile
import org.orbitmaps.app.packs.PackIntegrityException
import org.orbitmaps.app.packs.PackStore
import org.orbitmaps.app.privacy.OnlinePurpose
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/**
 * The optional transit timetable file of a region pack.
 *
 * packs.json may list it next to the other files of a region:
 *
 *     "files": { "map": {…}, "search": {…}, …,
 *                "transit": {"name": "amsterdam-transit.bin", "bytes": N, "sha256": "…"} }
 *
 * (built by infra/packs/transit, format "ORTP" v1 read by packages/transit-core).
 * Regions without one simply have no "transit" entry. The file is downloaded
 * only when the user asks for it on the transit screen, checked against the
 * manifest's byte count and SHA-256 like every pack file, and stored under
 * [root]/<region id>/ — apart from the region folder that [PackStore] manages,
 * so a map update does not remove the timetables and deleting a region calls
 * [delete] here too.
 */
class TransitPacks(private val root: File, private val http: OkHttpClient) {

    fun interface Progress {
        fun onProgress(doneBytes: Long, totalBytes: Long)
    }

    /** The installed timetable file of [regionId], if any (a copy inside the region folder also counts). */
    fun installed(regionId: String, regionDir: File? = null): File? {
        val meta = File(File(root, regionId), META)
        if (meta.isFile) {
            val ref = runCatching { PackFile.fromJson(JSONObject(meta.readText())) }.getOrNull()
            val f = ref?.let { File(File(root, regionId), it.name) }
            if (f != null && f.isFile && f.length() == ref.bytes) return f
        }
        // A pack builder or a later app version may store it with the region's other files.
        return regionDir?.let { File(it, "$regionId-transit.bin") }?.takeIf { it.isFile }
    }

    /** The manifest's transit entry for [regionId], or null when the region has none. Network: packs.json. */
    suspend fun lookup(baseUrl: String, regionId: String): PackFile? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(PackStore.join(baseUrl, "packs.json")).tag(OnlinePurpose::class.java, OnlinePurpose.TIMETABLES).build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IOException("packs.json: HTTP ${res.code}")
            transitEntry(res.body.byteStream().use { org.orbitmaps.app.packs.DownloadCap.readManifest(it) }, regionId)
        }
    }

    /**
     * Downloads and verifies [file] for [regionId]; returns the installed file.
     *
     * The download goes to a ".part" file and stops as soon as the server sends
     * more than the manifest's byte count (a wrong or hostile server cannot fill
     * the disk). The timetable already installed stays in use until the new one
     * has its size and SHA-256 checked: the new file is then renamed into place
     * (a rename replaces a file of the same name atomically), the reference in
     * transit.json is switched the same way, and only then are older files of
     * the region removed. A failed or cancelled download changes nothing.
     */
    suspend fun install(baseUrl: String, regionId: String, file: PackFile, progress: Progress? = null): File = withContext(Dispatchers.IO) {
        val dir = File(root, regionId).apply { mkdirs() }
        require(dir.parentFile?.canonicalPath == root.canonicalPath) { "Invalid region id: $regionId" }
        require(file.name != META && file.name != "$META.tmp" && !file.name.endsWith(PART)) { "Invalid timetable file name: ${file.name}" }
        val target = File(dir, file.name)
        val part = File(dir, file.name + PART)
        try {
            download(baseUrl, file, part, progress)
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
        if (!part.renameTo(target)) {
            part.delete()
            throw IOException("Could not move ${part.name} into place")
        }
        val metaTmp = File(dir, "$META.tmp")
        metaTmp.writeText(file.toJson().toString())
        if (!metaTmp.renameTo(File(dir, META))) {
            metaTmp.delete()
            throw IOException("Could not record ${file.name}")
        }
        // Older timetables (other names) and leftovers of interrupted downloads.
        dir.listFiles()?.filter { it.name != target.name && it.name != META }?.forEach { it.delete() }
        target
    }

    private suspend fun download(baseUrl: String, file: PackFile, part: File, progress: Progress?) {
        val digest = MessageDigest.getInstance("SHA-256")
        var done = 0L
        http.newCall(Request.Builder().url(file.downloadUrl(baseUrl)).tag(OnlinePurpose::class.java, OnlinePurpose.TIMETABLES).build()).execute().use { res ->
            if (!res.isSuccessful) throw IOException("${file.name}: HTTP ${res.code}")
            val declared = res.body.contentLength()
            if (declared > file.bytes) throw PackIntegrityException("${file.name}: the server sends $declared B, the manifest says ${file.bytes} B")
            val ctx = currentCoroutineContext()
            FileOutputStream(part).use { out ->
                res.body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        // Never ask for more than what is still expected (plus one byte to notice extra data).
                        val want = (file.bytes - done + 1).coerceIn(1L, buf.size.toLong()).toInt()
                        val n = input.read(buf, 0, want)
                        if (n < 0) break
                        ctx.ensureActive()
                        if (done + n > file.bytes) throw PackIntegrityException("${file.name}: more than the expected ${file.bytes} B")
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                        done += n
                        progress?.onProgress(done, file.bytes)
                    }
                }
            }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        if (done != file.bytes || !sha.equals(file.sha256, ignoreCase = true)) {
            throw PackIntegrityException("${file.name}: expected ${file.bytes} B / ${file.sha256}, got $done B / $sha")
        }
    }

    fun delete(regionId: String): Boolean {
        val dir = File(root, regionId)
        if (dir.parentFile?.canonicalPath != root.canonicalPath) return false
        return dir.deleteRecursively()
    }

    companion object {
        private const val META = "transit.json"
        private const val PART = ".part"

        /** The "transit" file entry of [regionId] in a packs.json document, or null. */
        fun transitEntry(packsJson: String, regionId: String): PackFile? {
            val regions = JSONObject(packsJson).optJSONArray("regions") ?: return null
            for (i in 0 until regions.length()) {
                val r = regions.optJSONObject(i) ?: continue
                if (r.optString("id") != regionId) continue
                val t = r.optJSONObject("files")?.optJSONObject("transit") ?: return null
                return runCatching { PackFile.fromJson(t) }.getOrNull()
            }
            return null
        }
    }
}
