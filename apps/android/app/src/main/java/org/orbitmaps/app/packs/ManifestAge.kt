package org.orbitmaps.app.packs

/**
 * How long a downloaded region list (packs.json) is trusted (pure, unit-tested).
 *
 * The list was read once per app process and kept for as long as Android kept the process
 * alive, often days. A region republished in the meantime under the same version (Delhi NCR's
 * search index gained its Overture places that way) then looked up to date on Offline regions,
 * or an update fetched the files the old list named, so the new data never reached the phone.
 * Now a list older than [MAX_AGE_MS] is read again when Offline regions opens and before a
 * download or update starts.
 */
object ManifestAge {
    /** A list read longer ago than this is read again before it is used to download. */
    const val MAX_AGE_MS = 10L * 60 * 1000

    /**
     * True when the list read at [fetchedAtMs] (a monotonic clock; 0 or null: never read)
     * should be read again at [nowMs]. A clock that went backwards counts as stale.
     */
    fun stale(fetchedAtMs: Long?, nowMs: Long): Boolean {
        if (fetchedAtMs == null || fetchedAtMs <= 0) return true
        val age = nowMs - fetchedAtMs
        return age < 0 || age > MAX_AGE_MS
    }

    /**
     * [regions] as the fresh list [manifest] has them (same ids), so a download uses the files
     * published now; regions the list no longer has are left out.
     */
    fun current(regions: List<RegionPack>, manifest: PackManifest): List<RegionPack> {
        val byId = manifest.regions.associateBy { it.id }
        return regions.mapNotNull { byId[it.id] }
    }
}
