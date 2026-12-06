package org.orbitmaps.app.tracks

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** How [TracksStore.load] got its data (mirrors the saved-places store). */
enum class TracksRecovery {
    /** The file read fine, or there was none yet (first start). */
    NONE,

    /** The file was damaged; the copy from before the last save was used. */
    FROM_BACKUP,

    /** The file and its backup were damaged; Orbit starts with no tracks. */
    RESET,
}

data class TracksLoad(val data: TracksData, val recovery: TracksRecovery)

/**
 * Recorded and imported tracks in one JSON file in the app's private files
 * (`files/tracks/tracks.json`). Modelled exactly on the saved-places store
 * (places/PlacesStore): nothing is synced or uploaded, and the app's data is
 * excluded from cloud backup and device transfer (`allowBackup=false`, data
 * extraction rules).
 *
 * Writes are atomic: the new content goes to `tracks.json.tmp`, is flushed to
 * disk (fsync), the current file becomes `tracks.json.bak`, and the temporary
 * file is renamed over `tracks.json` (a rename within a directory is atomic).
 * A crash at any point leaves either the old or the new content readable, and
 * the backup covers a file that is damaged later.
 *
 * Reading never throws: a damaged file is set aside as `tracks.json.damaged`
 * (one copy, replaced next time) and the backup is used; with both damaged,
 * the app starts empty instead of failing.
 *
 * Not thread-safe; [TracksBook] calls it from one writer at a time.
 */
class TracksStore(private val dir: File) {
    val file: File get() = File(dir, FILE)
    private val tmp: File get() = File(dir, "$FILE.tmp")
    private val backup: File get() = File(dir, "$FILE.bak")
    private val damaged: File get() = File(dir, "$FILE.damaged")

    fun load(): TracksLoad {
        val main = read(file)
        if (main != null) {
            tmp.delete()
            return TracksLoad(main, TracksRecovery.NONE)
        }
        if (!file.exists()) {
            val pending = read(tmp)
            if (pending != null && runCatching { move(tmp, file) }.isSuccess) return TracksLoad(pending, TracksRecovery.NONE)
        }
        tmp.delete()
        val hadMain = file.exists()
        if (hadMain) setAside(file)
        val bak = read(backup)
        return when {
            bak != null -> {
                runCatching { write(bak, keepBackup = false) }
                TracksLoad(bak, if (hadMain) TracksRecovery.FROM_BACKUP else TracksRecovery.NONE)
            }
            hadMain || backup.exists() -> {
                if (backup.exists()) setAside(backup)
                TracksLoad(TracksData(), TracksRecovery.RESET)
            }
            else -> TracksLoad(TracksData(), TracksRecovery.NONE)
        }
    }

    /**
     * Replaces the file with [data] atomically; the previous file becomes the backup. When [data]
     * drops or renames a track the previous file had ([forgets]), the previous file is not kept:
     * the backup becomes a copy of [data] and an old damaged copy is deleted, so a deleted track is
     * gone from the phone and cannot come back from a backup.
     */
    @Throws(IOException::class)
    fun write(data: TracksData, keepBackup: Boolean = true) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create ${dir.path}")
        val bytes = TracksJson.encode(data).toByteArray(Charsets.UTF_8)
        writeSynced(tmp, bytes)
        val previous = if (file.exists()) read(file) else null
        if (previous != null && forgets(previous, data)) {
            backup.delete()
            damaged.delete()
            move(tmp, file)
            writeSynced(backup, bytes)
            return
        }
        if (keepBackup && previous != null) move(file, backup)
        move(tmp, file)
    }

    private fun writeSynced(f: File, bytes: ByteArray) {
        FileOutputStream(f).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
    }

    private fun read(f: File): TracksData? {
        if (!f.isFile) return null
        return runCatching { TracksJson.decode(f.readText(Charsets.UTF_8)) }.getOrNull()
    }

    private fun setAside(f: File) {
        runCatching { move(f, damaged) }.onFailure { f.delete() }
    }

    private fun move(from: File, to: File) {
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        const val FILE = "tracks.json"

        /** True when [next] no longer has a track [previous] had, by id, or has renamed one. */
        fun forgets(previous: TracksData, next: TracksData): Boolean {
            val names = next.tracks.associate { it.id to it.name }
            return previous.tracks.any { names[it.id] != it.name }
        }
    }
}
