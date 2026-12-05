package org.orbitmaps.app.packs

import java.io.File

/** Where the region packs are kept: the phone's own storage, or an SD card (removable external storage). */
enum class StorageChoice(val key: String, val label: String) {
    INTERNAL("internal", "Phone storage"),
    SD_CARD("sd", "SD card");

    companion object {
        fun parse(stored: String?): StorageChoice = entries.firstOrNull { it.key == stored } ?: INTERNAL
    }
}

/** One place packs can live, with its room: [baseDir] is the app's own folder on it, null when it is not there. */
data class StorageVolume(val choice: StorageChoice, val baseDir: File?, val freeBytes: Long, val totalBytes: Long) {
    val available: Boolean get() = baseDir != null
}

/**
 * Which folder holds the packs right now ([root]), and whether that is what the user chose ([wanted]): a
 * card that was chosen and is not there (taken out, unmounted) falls back to the phone's storage so the
 * app keeps working, and the settings say "Maps on SD card unavailable".
 */
data class StorageResolution(val wanted: StorageChoice, val using: StorageChoice, val root: File) {
    val unavailable: Boolean get() = wanted != using
}

/**
 * The storage-location rules, plain Kotlin and unit-tested; the Android side ([AndroidStorage]) only reads
 * the folders and the free space. Everything lives in the app's own folders (Context.filesDir and
 * Context.getExternalFilesDirs), which need no storage permission, and an uninstall removes them.
 */
object StorageLocation {
    const val PACKS_FOLDER = "packs"

    /** The packs folder inside an app folder ([base]). */
    fun packsRoot(base: File): File = File(base, PACKS_FOLDER)

    /**
     * The SD card's app folder out of Context.getExternalFilesDirs: entry 0 is the phone's shared storage
     * (even when emulated), the others are secondary volumes, null while not mounted. The first one that
     * is [removable] and [mounted] is the card.
     */
    fun sdBase(externalDirs: List<File?>, removable: (File) -> Boolean, mounted: (File) -> Boolean): File? =
        externalDirs.drop(1).firstOrNull { it != null && mounted(it) && removable(it) }

    /** The folder to use for [wanted]: the card's when chosen and present, else the phone's. */
    fun resolve(wanted: StorageChoice, internalBase: File, sdBase: File?): StorageResolution = when {
        wanted == StorageChoice.SD_CARD && sdBase != null -> StorageResolution(wanted, StorageChoice.SD_CARD, packsRoot(sdBase))
        else -> StorageResolution(wanted, StorageChoice.INTERNAL, packsRoot(internalBase))
    }

    /** The settings line for a volume: "12.3 GB free of 59.4 GB", or that the card is not there. */
    fun volumeLine(v: StorageVolume, format: (Long) -> String): String =
        if (!v.available) "Not inserted" else "${format(v.freeBytes)} free of ${format(v.totalBytes)}"

    const val SD_UNAVAILABLE = "Maps on SD card unavailable"
    const val SD_UNAVAILABLE_DETAIL = "Insert the card to use them again. Until then Orbit uses the phone's storage, where nothing is downloaded yet."

    /** Whether the choice [to] can be moved to: the card must be there and differ from where the packs are. */
    fun canMoveTo(to: StorageChoice, using: StorageChoice, volumes: List<StorageVolume>): Boolean =
        to != using && volumes.firstOrNull { it.choice == to }?.available == true
}
