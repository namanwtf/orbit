package org.orbitmaps.app.packs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** One region folder to move: its files and sizes. */
data class MoveRegion(val id: String, val files: List<MoveFile>) {
    val bytes: Long get() = files.sumOf { it.bytes }
}

data class MoveFile(val name: String, val bytes: Long)

/** What a move would copy from [from] to [to]; [alreadyThere] counts bytes of regions that are already in [to] and verified. */
data class MovePlan(val from: File, val to: File, val regions: List<MoveRegion>, val alreadyThere: Long) {
    val totalBytes: Long get() = regions.sumOf { it.bytes }

    /** Bytes still to copy: what [to] must have room for. */
    val toCopyBytes: Long get() = totalBytes - alreadyThere
    val isEmpty: Boolean get() = regions.isEmpty()
}

sealed interface MoveResult {
    /** Every region is copied and verified in [MovePlan.to]; the old copies are not deleted yet ([PackMover.deleteOriginals]). */
    data class Copied(val regions: Int, val bytes: Long) : MoveResult

    data class NotEnoughSpace(val requiredBytes: Long, val availableBytes: Long) : MoveResult

    /** Stopped on an error: the packs in [MovePlan.from] are untouched; copies already finished stay for a retry. */
    data class Failed(val message: String) : MoveResult
}

/**
 * Moves the packs folder between storage locations, safely: copy, verify, and only then (after the caller has
 * switched over) delete. Plain JVM code, unit-tested with temporary folders.
 *
 *  - A region is copied into "<id>.moving" next to its final place, every file checked (size; for the files
 *    region.json lists, also SHA-256), then renamed to "<id>". A half-copied region never has its real name.
 *  - The originals are not touched until [deleteOriginals], which the caller runs after it has pointed the
 *    app at the new folder. A failure or a cancel anywhere before that leaves the app exactly as it was.
 *  - Regions already complete in the destination (same files and sizes, same region.json) are skipped, so a
 *    move that stopped halfway carries on where it was.
 *  - Free space is checked first for the bytes still to copy, plus [marginBytes].
 */
class PackMover(
    private val copyFile: (from: File, to: File, onBytes: (Long) -> Unit) -> Unit = ::copyWithProgress,
    private val sha256: (File) -> String = PackStore.Companion::sha256,
    private val marginBytes: Long = StorageCheck.MARGIN_BYTES,
) {
    fun interface Progress {
        fun onProgress(doneBytes: Long, totalBytes: Long)
    }

    /** Disk I/O: what a move from [from] to [to] would copy. Folders without a region.json are not packs and are left out. */
    fun plan(from: File, to: File): MovePlan {
        val dirs = from.listFiles { f -> f.isDirectory && !f.name.endsWith(MOVING) }?.sortedBy { it.name }.orEmpty()
        // Files inside folders too (routing tiles kept as a folder, PackStorage.TILES), by their path in the region folder.
        val regions = dirs.filter { File(it, PackStore.REGION_JSON).isFile }.map { dir ->
            val files = dir.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }
                .map { MoveFile(it.relativeTo(dir).invariantSeparatorsPath, it.length()) }.sortedBy { it.name }.toList()
            MoveRegion(dir.name, files)
        }
        val there = regions.filter { isCopied(it, File(from, it.id), File(to, it.id)) }.sumOf { it.bytes }
        return MovePlan(from, to, regions, there)
    }

    suspend fun copy(plan: MovePlan, freeBytes: Long, progress: Progress? = null, afterCopy: (File) -> Unit = {}): MoveResult =
        withContext(Dispatchers.IO) {
            val required = plan.toCopyBytes + marginBytes
            if (plan.toCopyBytes > 0 && freeBytes < required) return@withContext MoveResult.NotEnoughSpace(required, freeBytes)
            try {
                plan.to.mkdirs()
                if (!plan.to.isDirectory) throw IOException("Cannot create ${plan.to}")
                var done = plan.alreadyThere
                progress?.onProgress(done, plan.totalBytes)
                for (region in plan.regions) {
                    currentCoroutineContext().ensureActive()
                    val src = File(plan.from, region.id)
                    val dst = File(plan.to, region.id)
                    if (!isCopied(region, src, dst)) {
                        done += copyRegion(region, src, dst) { n -> progress?.onProgress(done + n, plan.totalBytes) }
                    }
                    afterCopy(dst)
                }
                progress?.onProgress(plan.totalBytes, plan.totalBytes)
                MoveResult.Copied(plan.regions.size, plan.totalBytes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MoveResult.Failed(e.message ?: e.javaClass.simpleName)
            }
        }

    /** Delete the originals after the switch (a failure here only leaves the old copy behind). Returns the bytes freed. */
    suspend fun deleteOriginals(plan: MovePlan): Long = withContext(Dispatchers.IO) {
        var freed = 0L
        for (region in plan.regions) {
            val dir = File(plan.from, region.id)
            val bytes = region.bytes
            if (dir.deleteRecursively()) freed += bytes
        }
        plan.from.listFiles { f -> f.name.endsWith(MOVING) }?.forEach { it.deleteRecursively() }
        freed
    }

    private suspend fun copyRegion(region: MoveRegion, src: File, dst: File, onRegionBytes: (Long) -> Unit): Long {
        val tmp = File(dst.parentFile, region.id + MOVING)
        tmp.deleteRecursively()
        if (!tmp.mkdirs()) throw IOException("Cannot create ${tmp.name}")
        val listed = listedFiles(File(src, PackStore.REGION_JSON))
        var done = 0L
        // region.json goes last: a folder with it is a complete one.
        val ordered = region.files.sortedBy { it.name == PackStore.REGION_JSON }
        for (f in ordered) {
            currentCoroutineContext().ensureActive()
            val from = File(src, f.name)
            val to = File(tmp, f.name)
            to.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("Cannot create ${it.name}") }
            var fileDone = 0L
            copyFile(from, to) { n ->
                fileDone += n
                onRegionBytes(done + fileDone)
            }
            if (to.length() != from.length()) throw IOException("${f.name}: copied ${to.length()} of ${from.length()} bytes")
            listed[f.name]?.let { expected ->
                if (!sha256(to).equals(expected, ignoreCase = true)) throw IOException("${f.name}: the copy does not match (checksum)")
            }
            done += f.bytes
        }
        dst.deleteRecursively()
        if (!tmp.renameTo(dst)) throw IOException("Cannot move ${tmp.name} into place")
        return done
    }

    /** The destination already holds this region: the same files at the same sizes and the same region.json. */
    private fun isCopied(region: MoveRegion, src: File, dst: File): Boolean {
        if (!dst.isDirectory) return false
        val meta = File(dst, PackStore.REGION_JSON)
        val srcMeta = File(src, PackStore.REGION_JSON)
        if (!meta.isFile || !srcMeta.isFile || meta.readBytes().contentEquals(srcMeta.readBytes()).not()) return false
        return region.files.all { f -> File(dst, f.name).let { it.isFile && it.length() == f.bytes } }
    }

    /**
     * file name to expected SHA-256, from a region.json: the file's, or for a file kept as its gzip
     * copy the copy's. Tile folders are not listed (their files are checked by size).
     */
    private fun listedFiles(meta: File): Map<String, String> = runCatching {
        val files = JSONObject(meta.readText()).getJSONObject("files")
        files.keys().asSequence().mapNotNull { k ->
            val f = PackFile.fromJson(files.getJSONObject(k))
            when (f.stored) {
                PackStorage.PLAIN -> f.name to f.sha256
                PackStorage.GZIP -> f.gzip?.let { f.name to it.sha256 }
                PackStorage.TILES -> null
            }
        }.toMap()
    }.getOrDefault(emptyMap())

    companion object {
        const val MOVING = ".moving"

        fun copyWithProgress(from: File, to: File, onBytes: (Long) -> Unit) {
            from.inputStream().use { input ->
                to.outputStream().use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        onBytes(n.toLong())
                    }
                    output.flush()
                    output.fd.sync()
                }
            }
        }
    }
}
