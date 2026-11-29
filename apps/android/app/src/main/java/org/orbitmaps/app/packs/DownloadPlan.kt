package org.orbitmaps.app.packs

/** What tapping Download (or Update) leads to. */
sealed interface DownloadPlan {
    /** Queue it now; it starts at once or when a network appears. */
    data object Start : DownloadPlan

    /** On mobile data with "Wi-Fi only" on and a large download: ask once. */
    data class AskMobileData(val downloadBytes: Long) : DownloadPlan

    /** Refuse: the phone does not have the space, with margin. */
    data class NoSpace(val verdict: StorageVerdict.NotEnough) : DownloadPlan

    /** Every file is already installed and verified. */
    data object UpToDate : DownloadPlan

    companion object {
        /** Storage first (no point asking about mobile data for a download that cannot fit), then the Wi-Fi rule. */
        fun of(need: SpaceNeed, availableBytes: Long, network: NetworkKind, wifiOnly: Boolean, largeBytes: Long = NetworkRule.LARGE_DOWNLOAD_BYTES): DownloadPlan {
            if (need.isEmpty) return UpToDate
            val verdict = StorageCheck.check(need, availableBytes)
            if (verdict is StorageVerdict.NotEnough) return NoSpace(verdict)
            return when (NetworkRule.onRequest(network, need.downloadBytes, wifiOnly, largeBytes)) {
                NetworkDecision.ASK -> AskMobileData(need.downloadBytes)
                else -> Start
            }
        }
    }
}
