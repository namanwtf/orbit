package org.orbitmaps.app.service

import org.orbitmaps.app.packs.DownloadJob

/** The texts and ids of the download notifications that outlive the progress one ([DownloadService]). */
object DownloadNotices {
    /** First id of the per-region outcome notifications ("ready offline", "could not be downloaded"). */
    const val OUTCOME_BASE_ID = 1000

    /** How many outcome ids there are: one per region, so finished regions do not replace each other; two regions may share one. */
    const val OUTCOME_SLOTS = 64

    /** The "Download paused" notification. */
    const val PAUSED_ID = 46

    /** The outcome notification's id for region [regionId]: stable, in [OUTCOME_BASE_ID] until [OUTCOME_SLOTS] ids later. */
    fun outcomeId(regionId: String): Int = OUTCOME_BASE_ID + Math.floorMod(regionId.hashCode(), OUTCOME_SLOTS)

    /**
     * What the user is told when Android stopped the download service (its background time ran out):
     * the downloads in [pending] stop soon, what they fetched is kept, and opening Orbit carries on.
     * Null when nothing was downloading.
     */
    fun paused(pending: List<DownloadJob>): Pair<String, String>? {
        val first = pending.firstOrNull() ?: return null
        val name = first.region.name
        val more = pending.size - 1
        val what = if (more > 0) "$name and $more more" else name
        return "Download paused — open Orbit to continue" to "$what: what is downloaded so far is kept."
    }
}
