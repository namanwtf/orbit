package org.orbitmaps.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.packs.DownloadJob
import org.orbitmaps.app.packs.DownloadStatus
import org.orbitmaps.app.packs.RegionPack

class DownloadNoticesTest {
    private fun job(id: String, name: String) = DownloadJob(
        region = RegionPack(id, name, listOf(4.0, 52.0, 5.0, 53.0), listOf(4.5, 52.5), "1", emptyMap()),
        kinds = emptySet(),
        allowMetered = false,
        update = false,
        downloadBytes = 1_000_000,
        status = DownloadStatus.RUNNING,
    )

    @Test
    fun finishedRegionsKeepTheirOwnNotification() {
        val ids = listOf("netherlands", "belgium", "india-delhi", "germany-bayern").map(DownloadNotices::outcomeId)
        assertEquals(ids.size, ids.toSet().size)
        // The same region always uses the same id, so its next outcome replaces its own.
        assertEquals(DownloadNotices.outcomeId("netherlands"), DownloadNotices.outcomeId("netherlands"))
    }

    @Test
    fun outcomeIdsStayInTheirRange() {
        val reserved = setOf(DownloadService.NOTIFICATION_ID, DownloadNotices.PAUSED_ID)
        for (i in 0 until 5_000) {
            val id = DownloadNotices.outcomeId("region-$i")
            assertTrue(id in DownloadNotices.OUTCOME_BASE_ID until DownloadNotices.OUTCOME_BASE_ID + DownloadNotices.OUTCOME_SLOTS)
            assertFalse(id in reserved)
        }
        assertTrue(DownloadNotices.outcomeId("") >= DownloadNotices.OUTCOME_BASE_ID)
    }

    @Test
    fun pausedSaysSoAndHowToGoOn() {
        val (title, text) = DownloadNotices.paused(listOf(job("nl", "Netherlands")))!!
        assertEquals("Download paused — open Orbit to continue", title)
        assertEquals("Netherlands: what is downloaded so far is kept.", text)
        val (_, more) = DownloadNotices.paused(listOf(job("nl", "Netherlands"), job("be", "Belgium"), job("lu", "Luxembourg")))!!
        assertTrue(more.startsWith("Netherlands and 2 more"))
        assertNotEquals(title, more)
    }

    @Test
    fun nothingDownloadingIsNoNotice() {
        assertNull(DownloadNotices.paused(emptyList()))
    }
}
