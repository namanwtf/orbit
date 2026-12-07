package org.orbitmaps.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.orbitmaps.app.privacy.OnlinePurpose
import org.orbitmaps.app.settings.OnlineAccess
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** The update server answered with HTTP [code]. */
class UpdateHttpException(val code: Int, message: String) : IOException(message)

/** The downloaded APK is not the one update.json describes. */
class UpdateIntegrityException(message: String) : IOException(message)

/**
 * The updater's two requests, over the app's OkHttp client (no cache, no
 * cookies): the check, a plain GET of update.json, and the APK download.
 * Both carry only the neutral User-Agent ([OnlineAccess.NEUTRAL_USER_AGENT]:
 * no version, no device, no id) and no query parameters; the installed
 * version is compared on the phone. Plain JVM code, tested on a loopback server.
 */
class UpdateClient(private val http: OkHttpClient, private val userAgent: String = OnlineAccess.NEUTRAL_USER_AGENT) {

    /** GET update.json at [url] (taken as it is: no parameters are added). */
    suspend fun fetchManifest(url: String): UpdateManifest = withContext(Dispatchers.IO) {
        val u = url.trim().toHttpUrlOrNull() ?: throw IOException("Not an http(s) address: $url")
        val req = Request.Builder().url(u).header("User-Agent", userAgent).tag(OnlinePurpose::class.java, OnlinePurpose.UPDATE_CHECK).build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw UpdateHttpException(res.code, "HTTP ${res.code}")
            val body = res.body.byteStream().use { input -> readCapped(input, MAX_MANIFEST_BYTES) }
            UpdateManifest.parse(body)
        }
    }

    /**
     * Downloads [apk] to [target], resuming "<target>.part" with a Range
     * request when one is there, then checks its size and SHA-256 against
     * update.json before renaming it into place. A wrong file is deleted
     * ([UpdateIntegrityException]) and never handed to the installer.
     *
     * Every test build is published at the same URL, so the server may already
     * hold a newer build than the saved update.json describes: a whole-file size
     * (Content-Length, or the total of a Content-Range) other than update.json's
     * stops the download at once, and every integrity failure deletes the
     * partial file, so the next try never resumes from another build's bytes.
     */
    suspend fun download(apk: ApkEntry, target: File, progress: (doneBytes: Long, totalBytes: Long) -> Unit): File = withContext(Dispatchers.IO) {
        if (target.isFile && target.length() == apk.bytes && sha256(target) == apk.sha256) return@withContext target
        target.delete()
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + PART)
        val digest = MessageDigest.getInstance("SHA-256")
        var have = 0L
        if (part.isFile && part.length() in 1 until apk.bytes) {
            part.inputStream().use { input -> have = copy(input, null, digest) {} }
        } else {
            part.delete()
        }
        val builder = Request.Builder().url(apk.url).header("User-Agent", userAgent).tag(OnlinePurpose::class.java, OnlinePurpose.UPDATE_DOWNLOAD)
        if (have > 0) builder.header("Range", "bytes=$have-")
        http.newCall(builder.build()).execute().use { res ->
            if (!res.isSuccessful) throw UpdateHttpException(res.code, "${apk.name}: HTTP ${res.code}")
            val append = have > 0 && res.code == 206
            if (!append) {
                // The server ignored the range: start over.
                have = 0
                digest.reset()
            }
            val served = if (append) rangeTotal(res.header("Content-Range")) else res.body.contentLength().takeIf { it >= 0 }
            if (served != null && served != apk.bytes) {
                part.delete()
                throw UpdateIntegrityException("${apk.name}: the server has $served bytes, update.json gives ${apk.bytes}")
            }
            val ctx = currentCoroutineContext()
            try {
                FileOutputStream(part, append).use { out ->
                    res.body.byteStream().use { input ->
                        copy(input, out, digest) { n ->
                            ctx.ensureActive()
                            if (have + n > apk.bytes) throw UpdateIntegrityException("${apk.name}: longer than the ${apk.bytes} bytes update.json gives")
                            progress(have + n, apk.bytes)
                        }
                    }
                }
            } catch (e: UpdateIntegrityException) {
                part.delete()
                throw e
            }
        }
        val size = part.length()
        val sha = digest.digest().toHex()
        if (size != apk.bytes || sha != apk.sha256) {
            part.delete()
            throw UpdateIntegrityException("${apk.name}: expected ${apk.bytes} B / ${apk.sha256}, got $size B / $sha")
        }
        if (!part.renameTo(target)) throw IOException("Could not move ${part.name} into place")
        target
    }

    companion object {
        const val PART = ".part"

        /** update.json is a few kB; anything far larger is not one. */
        const val MAX_MANIFEST_BYTES = 256 * 1024

        /** The whole file's size from "bytes 100-299/300"; null when the server does not say ("*" or no header). */
        fun rangeTotal(contentRange: String?): Long? = contentRange?.substringAfterLast('/', "")?.trim()?.toLongOrNull()

        fun sha256(file: File): String {
            val d = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { copy(it, null, d) {} }
            return d.digest().toHex()
        }

        private fun readCapped(input: java.io.InputStream, max: Int): String {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > max) throw UpdateFormatException("update.json is larger than ${max / 1024} kB")
            }
            return out.toString(Charsets.UTF_8.name())
        }

        private inline fun copy(input: java.io.InputStream, out: java.io.OutputStream?, digest: MessageDigest, onChunk: (Long) -> Unit): Long {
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
