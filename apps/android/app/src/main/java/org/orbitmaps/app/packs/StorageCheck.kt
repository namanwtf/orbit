package org.orbitmaps.app.packs

/**
 * What installing (or updating) a region costs: [downloadBytes] over the
 * network, [installedBytes] on the phone once done, and [peakBytes], the most
 * extra storage it uses on the way.
 */
data class SpaceNeed(
    val files: Map<PackKind, PackFile>,
    val downloadBytes: Long,
    val installedBytes: Long,
    val peakBytes: Long,
) {
    val isEmpty: Boolean get() = files.isEmpty()
}

sealed interface StorageVerdict {
    data object Enough : StorageVerdict

    /** [requiredBytes] (the need plus [StorageCheck.MARGIN_BYTES]) is more than [availableBytes]. */
    data class NotEnough(val requiredBytes: Long, val availableBytes: Long) : StorageVerdict {
        val shortBy: Long get() = requiredBytes - availableBytes
    }
}

/**
 * The free-storage check before a download. Plain Kotlin: the caller passes
 * StatFs's available bytes for the packs folder.
 */
object StorageCheck {
    /**
     * Kept free on top of the download: a phone with a nearly full disk
     * misbehaves (Android itself warns below a few hundred MB), and Orbit's
     * map cache and saved places still need room.
     */
    const val MARGIN_BYTES = 100_000_000L

    /**
     * Files of [kinds] in [region] that still have to be downloaded: all of
     * them for a new region, only the changed or missing ones for an update
     * of [installed] (the same rule PackStore.install follows). Place search is
     * one file, the binary index or the search file ([RegionPack.serving]).
     */
    fun filesToFetch(region: RegionPack, kinds: Set<PackKind>, installed: InstalledRegion?): Map<PackKind, PackFile> {
        val serving = region.serving(kinds, installed?.unreadableIndex)
        return region.files.filter { (kind, file) -> kind in serving && installed?.holds(kind, file) != true }
    }

    /**
     * The cost of installing [kinds] of [region] over [installed] (null for a
     * new region). Installed sizes are what the files take compactly stored
     * ([CompactStorage.installedBytes]). Peak: the new files are written next to
     * the old ones (old versions go once all are verified), and the gzip copy
     * being inflated is kept until its file checks out, so the largest copy
     * counts once more (a copy that is itself what is kept counts once).
     * Bytes of an interrupted download already on the phone ([partialBytes])
     * are not needed again.
     */
    fun need(region: RegionPack, kinds: Set<PackKind>, installed: InstalledRegion?, partialBytes: Long = 0): SpaceNeed {
        val fetch = filesToFetch(region, kinds, installed)
        val download = fetch.values.sumOf { it.downloadBytes }
        val installedBytes = fetch.entries.sumOf { (kind, f) -> CompactStorage.installedBytes(kind, f) }
        val copy = fetch.entries.maxOfOrNull { (kind, f) -> if (CompactStorage.choose(kind, f) == PackStorage.GZIP) 0L else f.gzip?.bytes ?: 0L } ?: 0L
        val peak = (installedBytes + copy - partialBytes).coerceAtLeast(0)
        return SpaceNeed(fetch, download, installedBytes, peak)
    }

    fun check(need: SpaceNeed, availableBytes: Long): StorageVerdict {
        if (need.isEmpty) return StorageVerdict.Enough
        val required = need.peakBytes + MARGIN_BYTES
        return if (availableBytes >= required) StorageVerdict.Enough else StorageVerdict.NotEnough(required, availableBytes)
    }

    /** "Not enough storage: Amsterdam needs 180 MB free, the phone has 95 MB. Free up 85 MB and try again." */
    fun message(regionName: String, verdict: StorageVerdict.NotEnough, format: (Long) -> String): String =
        "Not enough storage for $regionName: it needs ${format(verdict.requiredBytes)} free and the phone has " +
            "${format(verdict.availableBytes.coerceAtLeast(0))}. Free up ${format(verdict.shortBy)} and try again."
}
