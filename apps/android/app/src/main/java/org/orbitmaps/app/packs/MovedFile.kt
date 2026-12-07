package org.orbitmaps.app.packs

/**
 * What to do when the server says a region file is gone (HTTP 404 or 410) (pure, unit-tested).
 *
 * The pack server stores each region file under a name of its own for each build and prunes
 * the old ones some hours after a newer region list stops naming them. A phone that read the
 * region list (packs.json) before that, and downloads from it now, asks for a file that is
 * no longer there. The download then reads the list once more and, when the region's entry
 * names that file differently now (another address or checksum), starts again from the new
 * entry; files already verified that the new entry still names are kept. When the list names
 * the same file, or no longer has it, the download fails as before. [PackDownloads] reads the
 * list at most once per file for each download, so this never loops.
 */
object MovedFile {
    /** HTTP answers that mean "this file is not on the server". */
    fun isGone(code: Int): Boolean = code == 404 || code == 410

    /**
     * The entry to restart from after file [kind] of [old] was gone: [fresh]'s entry for the same
     * region when it names that file differently (url, checksum, size or gzip copy). Null, and the
     * download fails as before, when the list could not be read ([fresh] null), no longer has the
     * region or the file, names the same file, or now offers the region only through its parts
     * ([RegionPack.superseded]) and this is a first download ([update] false), which is never queued.
     */
    fun restartWith(old: RegionPack, kind: PackKind, fresh: PackManifest?, update: Boolean): RegionPack? {
        val oldFile = old.files[kind] ?: return null
        val entry = fresh?.regions?.firstOrNull { it.id == old.id } ?: return null
        val newFile = entry.files[kind] ?: return null
        if (newFile == oldFile) return null
        if (entry.superseded && !update) return null
        return entry
    }

    /**
     * The files of [old] that [new] names differently, by kind: their half-downloaded bytes
     * belong to the old build and must not be resumed into the new one.
     */
    fun replaced(old: RegionPack, new: RegionPack): Map<PackKind, PackFile> =
        old.files.filter { (kind, file) -> new.files[kind] != file }
}
