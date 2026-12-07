package org.orbitmaps.app.places

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** How [PlacesStore.load] got its data. */
enum class PlacesRecovery {
    /** The file read fine, or there was none yet (first start). */
    NONE,

    /** The file was damaged; the copy from before the last save was used. */
    FROM_BACKUP,

    /** The file and its backup were damaged; Orbit starts with no saved places. */
    RESET,
}

data class PlacesLoad(val data: PlacesData, val recovery: PlacesRecovery)

/**
 * Saved places and recents in one small JSON file in the app's private files
 * (`files/places/places.json`). Nothing is synced or uploaded, and the app's
 * data is excluded from cloud backup and device transfer (`allowBackup=false`,
 * data extraction rules).
 *
 * Writes are atomic: the new content goes to `places.json.tmp`, is flushed to
 * disk (fsync), the current file becomes `places.json.bak`, and the temporary
 * file is renamed over `places.json` (a rename within a directory is atomic).
 * A crash at any point leaves either the old or the new content readable
 * (a crash right between the two renames is finished on the next load), and
 * the backup covers a file that is damaged later.
 *
 * Reading never throws: a damaged file is set aside as `places.json.damaged`
 * (one copy, replaced next time) and the backup is used; with both damaged,
 * the app starts empty instead of failing.
 *
 * [load] and [write] are for the single owner of the file ([PlacesBook]) and
 * are not thread-safe: [load] finishes or undoes an interrupted save, which
 * moves and deletes files. Anyone else (the home-screen widget) uses [peek],
 * which only reads, so it can never break a save the app is making.
 */
class PlacesStore(private val dir: File) {
    val file: File get() = File(dir, FILE)
    private val tmp: File get() = File(dir, "$FILE.tmp")
    private val backup: File get() = File(dir, "$FILE.bak")
    private val damaged: File get() = File(dir, "$FILE.damaged")

    fun load(): PlacesLoad {
        val main = read(file)
        if (main != null) {
            // Left by a save interrupted while writing it: the main file is still the current one.
            tmp.delete()
            return PlacesLoad(main, PlacesRecovery.NONE)
        }
        // Interrupted between "current → backup" and "temporary → current": the temporary
        // file was complete and synced before the current file was moved away.
        if (!file.exists()) {
            val pending = read(tmp)
            if (pending != null && runCatching { move(tmp, file) }.isSuccess) return PlacesLoad(pending, PlacesRecovery.NONE)
        }
        tmp.delete()
        val hadMain = file.exists()
        if (hadMain) setAside(file)
        val bak = read(backup)
        return when {
            bak != null -> {
                // Put the good copy back in place so the next start reads it directly.
                runCatching { write(bak, keepBackup = false) }
                PlacesLoad(bak, if (hadMain) PlacesRecovery.FROM_BACKUP else PlacesRecovery.NONE)
            }
            hadMain || backup.exists() -> {
                if (backup.exists()) setAside(backup)
                PlacesLoad(PlacesData(), PlacesRecovery.RESET)
            }
            else -> PlacesLoad(PlacesData(), PlacesRecovery.NONE)
        }
    }

    /**
     * Reads the saved places without changing any file: no delete, no move, no write. For readers
     * other than the file's owner, which may run while the app is saving. Tries the main file, then
     * a complete temporary file when the main one is missing (a save between its two renames), then
     * the backup; empty when none reads.
     */
    fun peek(): PlacesData =
        read(file) ?: (if (!file.exists()) read(tmp) else null) ?: read(backup) ?: PlacesData()

    /**
     * Replaces the file with [data] atomically; the previous file becomes the backup. When [data]
     * drops something the previous file had ([forgets]: a removed place, a cleared recent, a
     * deleted list), the previous file is not kept: the backup becomes a copy of [data] and an old
     * damaged copy is deleted, so what the user removed is gone from the phone and cannot come back
     * from a backup.
     */
    @Throws(IOException::class)
    fun write(data: PlacesData, keepBackup: Boolean = true) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create ${dir.path}")
        val bytes = PlacesJson.encode(data).toByteArray(Charsets.UTF_8)
        writeSynced(tmp, bytes)
        val previous = if (file.exists()) read(file) else null
        if (previous != null && forgets(previous, data)) {
            backup.delete()
            damaged.delete()
            move(tmp, file)
            writeSynced(backup, bytes)
            return
        }
        // Only a file that reads fine becomes the backup: a damaged one would replace a good copy.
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

    private fun read(f: File): PlacesData? {
        if (!f.isFile) return null
        return runCatching { PlacesJson.decode(f.readText(Charsets.UTF_8)) }.getOrNull()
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
        const val FILE = "places.json"

        /** True when [next] no longer has a saved place, recent destination or list that [previous] had (or has it changed). */
        fun forgets(previous: PlacesData, next: PlacesData): Boolean =
            !next.saved.containsAll(previous.saved) ||
                !next.recents.containsAll(previous.recents) ||
                !next.lists.containsAll(previous.lists)
    }
}
