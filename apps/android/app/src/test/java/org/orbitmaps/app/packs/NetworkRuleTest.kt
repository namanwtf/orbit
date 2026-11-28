package org.orbitmaps.app.packs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkRuleTest {
    private val big = NetworkRule.LARGE_DOWNLOAD_BYTES + 1
    private val small = NetworkRule.LARGE_DOWNLOAD_BYTES

    @Test
    fun onlyLargeDownloadsNeedWifiAndOnlyWithTheSettingOn() {
        assertTrue(NetworkRule.needsUnmetered(big, wifiOnly = true))
        // 50 MB exactly is not "over 50 MB".
        assertFalse(NetworkRule.needsUnmetered(small, wifiOnly = true))
        assertFalse(NetworkRule.needsUnmetered(big, wifiOnly = false))
    }

    @Test
    fun onRequest() {
        assertEquals(NetworkDecision.START, NetworkRule.onRequest(NetworkKind.UNMETERED, big, wifiOnly = true))
        assertEquals(NetworkDecision.ASK, NetworkRule.onRequest(NetworkKind.METERED, big, wifiOnly = true))
        assertEquals(NetworkDecision.START, NetworkRule.onRequest(NetworkKind.METERED, small, wifiOnly = true))
        assertEquals(NetworkDecision.START, NetworkRule.onRequest(NetworkKind.METERED, big, wifiOnly = false))
        assertEquals(NetworkDecision.WAIT_FOR_NETWORK, NetworkRule.onRequest(NetworkKind.NONE, small, wifiOnly = false))
    }

    @Test
    fun queuedDownloadsAreNeverAskedAgain() {
        for (kind in NetworkKind.entries) for (bytes in listOf(small, big)) for (wifi in listOf(true, false)) for (allow in listOf(true, false)) {
            assertTrue(NetworkRule.canRun(kind, bytes, wifi, allow) != NetworkDecision.ASK)
        }
        assertEquals(NetworkDecision.WAIT_FOR_UNMETERED, NetworkRule.canRun(NetworkKind.METERED, big, wifiOnly = true, allowMetered = false))
        assertEquals(NetworkDecision.START, NetworkRule.canRun(NetworkKind.METERED, big, wifiOnly = true, allowMetered = true))
        assertEquals(NetworkDecision.START, NetworkRule.canRun(NetworkKind.UNMETERED, big, wifiOnly = true, allowMetered = false))
        assertEquals(NetworkDecision.WAIT_FOR_NETWORK, NetworkRule.canRun(NetworkKind.NONE, big, wifiOnly = true, allowMetered = true))
    }

    private fun need(download: Long, installed: Long = download) =
        SpaceNeed(mapOf(PackKind.MAP to PackFile("a.pmtiles", installed, "0".repeat(64))), download, installed, installed)

    @Test
    fun planChecksStorageBeforeAskingAboutMobileData() {
        val n = need(big)
        val short = DownloadPlan.of(n, availableBytes = big, network = NetworkKind.METERED, wifiOnly = true)
        assertTrue(short.toString(), short is DownloadPlan.NoSpace)
        assertEquals(DownloadPlan.AskMobileData(big), DownloadPlan.of(n, 10_000_000_000, NetworkKind.METERED, wifiOnly = true))
        assertEquals(DownloadPlan.Start, DownloadPlan.of(n, 10_000_000_000, NetworkKind.UNMETERED, wifiOnly = true))
        // Offline: queued, it starts when a network appears.
        assertEquals(DownloadPlan.Start, DownloadPlan.of(n, 10_000_000_000, NetworkKind.NONE, wifiOnly = true))
        assertEquals(DownloadPlan.UpToDate, DownloadPlan.of(SpaceNeed(emptyMap(), 0, 0, 0), 0, NetworkKind.NONE, wifiOnly = true))
    }

    @Test
    fun theCompressedSizeDecides() {
        // 80 MB on the phone, 34 MB over the network: no question on mobile data.
        val n = need(download = 34_000_000, installed = 80_000_000)
        assertEquals(DownloadPlan.Start, DownloadPlan.of(n, 10_000_000_000, NetworkKind.METERED, wifiOnly = true))
    }
}
