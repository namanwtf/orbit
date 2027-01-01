package org.orbitmaps.app.nav

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

/** A model download failed because the bytes did not match the published SHA-256. */
class NeuralVoiceIntegrityException(message: String) : IOException(message)

/** A model's archive answered an HTTP error. */
class NeuralVoiceHttpException(val code: Int) : IOException("HTTP $code")

/**
 * Downloads and keeps neural voice models on disk, reusing the same approach as region packs
 * (packs/PackStore): fetch to a temporary file, check its SHA-256, then unpack it into the model's
 * directory; only once every required file is present is the model usable. No weights ship in the
 * app. Like a pack, a model is fetched ahead of time and never while navigating
 * (nav/NeuralVoiceDownloadGate); the foreground download service keeps the process alive, exactly as
 * it does for packs.
 *
 * Models live under filesDir/voices/<id>/. [isInstalled] is what nav/VoiceEngineChoice reads to
 * decide whether the neural voice may speak.
 *
 * The networked parts (download, unpack) need a device to verify; [safeChildPath] and the readiness
 * check are unit-tested.
 */
class NeuralVoiceStore(
    private val root: File,
    private val http: OkHttpClient,
    private val baseUrl: () -> String = { NeuralVoiceConfig.MODELS_BASE_URL },
) {
    /** The directory a model's files live in (created on install). */
    fun modelDir(model: NeuralVoiceModel): File = File(root, model.id)

    /** True when every file the engine needs is on disk. */
    fun isInstalled(model: NeuralVoiceModel): Boolean {
        val dir = modelDir(model)
        return model.isInstalled { rel -> File(dir, rel).exists() }
    }

    /** Delete a downloaded model (frees its disk). Returns the bytes freed. */
    fun delete(model: NeuralVoiceModel): Long {
        val dir = modelDir(model)
        val freed = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        dir.deleteRecursively()
        return freed
    }

    /**
     * Download [model] and unpack it, reporting progress in bytes. Refuses a model with no published
     * checksum ([NeuralVoiceConfig.isPublished]) rather than trust an unverified download. Suspends
     * on [Dispatchers.IO]; cancellation deletes the partial archive.
     */
    suspend fun install(model: NeuralVoiceModel, progress: (doneBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }) {
        if (!NeuralVoiceConfig.isPublished(model)) {
            throw NeuralVoiceIntegrityException("No published checksum for voice model ${model.id}")
        }
        if (isInstalled(model)) return
        withContext(Dispatchers.IO) {
            val dir = modelDir(model).apply { mkdirs() }
            val archive = File(dir, model.archiveFileName + ".part")
            try {
                download(NeuralVoiceConfig.archiveUrl(model, baseUrl()), archive, model.downloadBytes, progress)
                verify(archive, model.archiveSha256)
                unpack(archive, dir)
                if (!isInstalled(model)) throw NeuralVoiceIntegrityException("Voice model ${model.id} is missing files after unpack")
            } catch (e: CancellationException) {
                archive.delete()
                throw e
            } finally {
                archive.delete()
            }
        }
    }

    private suspend fun download(url: String, target: File, expectedBytes: Long, progress: (Long, Long) -> Unit) {
        val response = http.newCall(Request.Builder().url(url).build()).execute()
        response.use { r ->
            if (!r.isSuccessful) throw NeuralVoiceHttpException(r.code)
            val body = r.body
            val total = body.contentLength().takeIf { it > 0 } ?: expectedBytes
            target.outputStream().use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        progress(done, total)
                    }
                }
            }
        }
    }

    private fun verify(file: File, expectedSha256: String) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        if (!actual.equals(expectedSha256, ignoreCase = true)) {
            throw NeuralVoiceIntegrityException("Checksum mismatch: expected $expectedSha256, got $actual")
        }
    }

    private fun unpack(archive: File, dir: File) {
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val out = safeChildPath(dir, entry.name) ?: throw IOException("Unsafe path in archive: ${entry.name}")
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zip.copyTo(it) }
                }
                zip.closeEntry()
            }
        }
        runCatching { Log.i(TAG, "unpacked voice model into ${dir.name}") }
    }

    companion object {
        private const val TAG = "OrbitVoice"

        /**
         * The file an archive entry unpacks to, or null when the entry name would escape [dir] (a
         * "zip slip": an absolute path or one with "..") — such an entry is rejected. Pure, so it is
         * unit-tested.
         */
        fun safeChildPath(dir: File, entryName: String): File? {
            val normalizedRoot = dir.canonicalFile
            val child = File(dir, entryName).canonicalFile
            val rootPath = normalizedRoot.path + File.separator
            return if (child == normalizedRoot || (child.path + File.separator).startsWith(rootPath)) child else null
        }

        /** Same human size style as the rest of the app. */
        fun formatSize(bytes: Long): String = when {
            bytes >= 1_000_000_000 -> String.format(Locale.ROOT, "%.2f GB", bytes / 1e9)
            bytes >= 1_000_000 -> String.format(Locale.ROOT, "%.1f MB", bytes / 1e6)
            bytes >= 1_000 -> String.format(Locale.ROOT, "%.0f kB", bytes / 1e3)
            else -> "$bytes B"
        }
    }
}
