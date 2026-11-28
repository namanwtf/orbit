package org.orbitmaps.app.packs

/** What the phone's default network is, as far as a download cares. */
enum class NetworkKind {
    /** No usable network. */
    NONE,

    /** Mobile data, or a Wi-Fi hotspot the system marks as metered. */
    METERED,

    /** Wi-Fi or Ethernet that costs nothing per byte. */
    UNMETERED,
}

enum class NetworkDecision {
    /** Download now. */
    START,

    /** On mobile data with a large download and "Wi-Fi only" on: ask the user once. */
    ASK,

    /** No network: queue the download and start it when one appears. */
    WAIT_FOR_NETWORK,

    /** The user chose to wait for Wi-Fi (or has not allowed mobile data): start on an unmetered network. */
    WAIT_FOR_UNMETERED,
}

/**
 * The "Wi-Fi only" rule for region downloads. With the setting on (the
 * default), a download larger than [LARGE_DOWNLOAD_BYTES] does not start on
 * mobile data unless the user says so for that download; smaller ones start on
 * any network. Plain Kotlin, unit-tested.
 */
object NetworkRule {
    /** 50 MB: downloads above this size wait for Wi-Fi unless the user allows mobile data. */
    const val LARGE_DOWNLOAD_BYTES = 50_000_000L

    fun needsUnmetered(downloadBytes: Long, wifiOnly: Boolean, largeBytes: Long = LARGE_DOWNLOAD_BYTES): Boolean =
        wifiOnly && downloadBytes > largeBytes

    /** When the user taps Download: start, ask about mobile data, or wait for a network. */
    fun onRequest(network: NetworkKind, downloadBytes: Long, wifiOnly: Boolean, largeBytes: Long = LARGE_DOWNLOAD_BYTES): NetworkDecision =
        when (network) {
            NetworkKind.NONE -> NetworkDecision.WAIT_FOR_NETWORK
            NetworkKind.UNMETERED -> NetworkDecision.START
            NetworkKind.METERED -> if (needsUnmetered(downloadBytes, wifiOnly, largeBytes)) NetworkDecision.ASK else NetworkDecision.START
        }

    /**
     * Before each attempt of a queued download, once the user has answered
     * ([allowMetered]: they chose to use mobile data for this download). Never
     * [NetworkDecision.ASK]: the question is asked once, when the download is requested.
     */
    fun canRun(
        network: NetworkKind,
        downloadBytes: Long,
        wifiOnly: Boolean,
        allowMetered: Boolean,
        largeBytes: Long = LARGE_DOWNLOAD_BYTES,
    ): NetworkDecision = when (network) {
        NetworkKind.NONE -> NetworkDecision.WAIT_FOR_NETWORK
        NetworkKind.UNMETERED -> NetworkDecision.START
        NetworkKind.METERED ->
            if (allowMetered || !needsUnmetered(downloadBytes, wifiOnly, largeBytes)) NetworkDecision.START else NetworkDecision.WAIT_FOR_UNMETERED
    }
}
