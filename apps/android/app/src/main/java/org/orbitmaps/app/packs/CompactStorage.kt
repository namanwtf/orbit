package org.orbitmaps.app.packs

import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream

/**
 * How the store keeps a pack file on the phone (region.json "stored"; absent: [PLAIN]).
 *
 * Packs are published as they always were (plain files plus gzip copies for the download,
 * see [PackFile.gzip]); only what the phone keeps changed. Regions installed before keep
 * their plain files and work as before; the next download of a file stores it compactly.
 */
enum class PackStorage(val key: String) {
    /** The file as published, under its own name. */
    PLAIN("plain"),

    /**
     * The published gzip copy, kept as downloaded ("amsterdam-search.json.gz"). The search
     * index and road features are read whole when used, so [PackFiles.open] inflates them as
     * they are read; on the phone they take about a ninth (search) and a fifth (features).
     * A file that came through its xz copy is gzip-compressed on the phone as it inflates
     * ([CompactStorage.GZIP_LEVEL]): the same content, read the same way, about the same size.
     */
    GZIP("gzip"),

    /**
     * Routing tiles as a folder of Valhalla tiles, each gzip-compressed on its own
     * ("amsterdam-valhalla.53a3f2a6b676e8a4.tiles/2/000/820/099.gph.gz"), split out of the
     * tile tar as it downloads ([ValhallaTiles]). Valhalla reads such a folder through its
     * `tile_dir` and inflates a tile when a route first needs it: the same tile bytes as in
     * the tar, about a third of the storage.
     */
    TILES("tiles");

    companion object {
        fun fromKey(key: String?): PackStorage = entries.firstOrNull { it.key == key } ?: PLAIN
    }
}

/** Which form the store keeps each kind of file in, and under which name. Plain Kotlin, unit-tested. */
object CompactStorage {
    /** Kinds kept as their gzip copy: read whole and only when used. */
    val GZIP_KINDS = setOf(PackKind.SEARCH, PackKind.FEATURES)

    /** Folder suffix of [PackStorage.TILES]. */
    const val TILES_SUFFIX = ".tiles"

    /**
     * Compression level of a file kept as gzip ([PackStorage.GZIP]) that came through its xz copy: the
     * level the packs' gzip copies are made with (gzip -9), so it takes what the copy would have (measured:
     * Amsterdam's road features 211,633 bytes for the published copy's 211,998). Paid once per download.
     */
    const val GZIP_LEVEL = 9

    /**
     * Bytes of the compressed copy of [file] held next to it while it downloads and inflates (until the
     * file checks out), for the storage check: the xz or gzip copy the store fetches, or none when the
     * copy is itself what is kept ([PackStorage.GZIP]) or the plain file is downloaded. Whichever copy
     * comes in, the file is kept in the same form ([choose]).
     */
    fun transientCopyBytes(kind: PackKind, file: PackFile): Long = when {
        file.xz != null -> file.xz.bytes
        choose(kind, file) == PackStorage.GZIP -> 0L
        else -> file.gzip?.bytes ?: 0L
    }

    /**
     * The form [file] of [kind] is stored in when its download goes through its gzip or xz copy
     * (the same for both). Without a gzip copy (or when no copy is on the server) the plain file is stored.
     */
    fun choose(kind: PackKind, file: PackFile): PackStorage = when {
        file.gzip == null -> PackStorage.PLAIN
        kind in GZIP_KINDS -> PackStorage.GZIP
        kind == PackKind.ROUTING -> PackStorage.TILES
        else -> PackStorage.PLAIN
    }

    /**
     * The name [file] is kept under in [storage]: "<name>.gz" for [PackStorage.GZIP]; for
     * [PackStorage.TILES] a folder named for this version of the tar
     * ("amsterdam-valhalla.<16 hex digits of its SHA-256>.tiles"), so an update never mixes
     * tiles of two builds in one folder while the router may still read the old one.
     */
    fun storedName(kind: PackKind, file: PackFile, storage: PackStorage): String = when (storage) {
        PackStorage.PLAIN -> PackStore.storedName(kind, file)
        PackStorage.GZIP -> file.name + ".gz"
        PackStorage.TILES -> file.name.removeSuffix(".tar") + "." + file.sha256.take(16).lowercase() + TILES_SUFFIX
    }

    /**
     * Bytes [file] of [kind] takes on the phone once installed, for the sizes shown before a
     * download and the storage check: the gzip copy's size where it is kept compressed. Tiles
     * compressed one by one (at [ValhallaTiles.LEVEL]) take about 5 % more than the copy
     * of the whole tar (measured: Amsterdam 16.1 MB for a 15.3 MB copy, Delhi NCR 46.2 for
     * 44.0), plus a little per folder.
     */
    fun installedBytes(kind: PackKind, file: PackFile): Long {
        val gz = file.gzip?.bytes ?: return file.bytes
        return when (choose(kind, file)) {
            PackStorage.GZIP -> gz
            PackStorage.TILES -> minOf(file.bytes, gz + gz / 16 + TILES_OVERHEAD_BYTES)
            PackStorage.PLAIN -> file.bytes
        }
    }

    /** Folders and file-system blocks of a tile folder, roughly. */
    private const val TILES_OVERHEAD_BYTES = 256L * 1024
}

/** Reading and measuring pack files in whichever form they are stored. Plain JVM code. */
object PackFiles {
    private const val GZIP_MAGIC_0 = 0x1f
    private const val GZIP_MAGIC_1 = 0x8b

    /**
     * The content of [file], inflated when it is a gzip file (told by its first two bytes,
     * so plain files stored by older versions read as they are).
     */
    fun open(file: File): InputStream {
        val input = BufferedInputStream(file.inputStream(), 64 * 1024)
        return try {
            input.mark(2)
            val a = input.read()
            val b = input.read()
            input.reset()
            if (a == GZIP_MAGIC_0 && b == GZIP_MAGIC_1) GZIPInputStream(input, 64 * 1024) else input
        } catch (e: Exception) {
            input.close()
            throw e
        }
    }

    fun readText(file: File): String = open(file).use { it.readBytes().decodeToString() }

    /**
     * The size of [file]'s content: its own length, or for a gzip file the size the gzip
     * trailer records (modulo 4 GiB; pack files are far smaller). For memory budgets.
     */
    fun contentLength(file: File): Long {
        val length = file.length()
        if (length < 18) return length
        return try {
            RandomAccessFile(file, "r").use { f ->
                if (f.read() != GZIP_MAGIC_0 || f.read() != GZIP_MAGIC_1) return length
                f.seek(length - 4)
                val b = ByteArray(4)
                f.readFully(b)
                (b[0].toLong() and 0xff) or ((b[1].toLong() and 0xff) shl 8) or ((b[2].toLong() and 0xff) shl 16) or ((b[3].toLong() and 0xff) shl 24)
            }
        } catch (_: Exception) {
            length
        }
    }

    /** Bytes [file] takes: a file's length, or the sum of the files inside a folder. Disk I/O. */
    fun sizeOf(file: File): Long = if (file.isDirectory) file.walkBottomUp().filter { it.isFile }.sumOf { it.length() } else file.length()

    /** Deletes [file], or a folder with everything in it. True when nothing is left. */
    fun remove(file: File): Boolean = if (file.isDirectory) file.deleteRecursively() else file.delete() || !file.exists()
}
