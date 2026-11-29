package org.orbitmaps.app.ui.regions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.DownloadJob
import org.orbitmaps.app.packs.DownloadStatus
import org.orbitmaps.app.packs.PackDownloads
import org.orbitmaps.app.packs.PackFile
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionLocator
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.packs.RingBorders
import org.orbitmaps.app.ui.regions.RegionBanner.Decision
import org.orbitmaps.app.ui.regions.RegionBanner.Hidden

class RegionBannerTest {
    private val sha = "c".repeat(64)

    private fun region(id: String, name: String, bbox: List<Double>, bytes: Long = 123_000_000) = RegionPack(
        id = id, name = name, bbox = bbox,
        center = listOf((bbox[0] + bbox[2]) / 2, (bbox[1] + bbox[3]) / 2),
        version = "1",
        files = mapOf(PackKind.MAP to PackFile("$id.pmtiles", bytes, sha)),
    )

    private val amsterdam = region("amsterdam", "Amsterdam", listOf(4.7, 52.27, 5.1, 52.46), 60_000_000)
    private val overijssel = region("netherlands-overijssel", "Overijssel", listOf(5.7, 52.0, 7.1, 52.9))
    private val netherlands = region("netherlands", "Netherlands", listOf(3.3, 50.7, 7.3, 53.6), 900_000_000)
    private val delhi = region("delhi-ncr", "Delhi NCR", listOf(76.8, 28.2, 77.6, 28.9))
    private val locator = RegionLocator(listOf(netherlands, overijssel, amsterdam, delhi))

    private val zwolle = MapRest(LngLat(6.09, 52.51), 11.0)

    private fun decide(
        rest: MapRest? = zwolle,
        navigating: Boolean = false,
        panelOpen: Boolean = false,
        installed: List<RegionPack> = emptyList(),
        busy: Set<String> = emptySet(),
        dismissed: Set<String> = emptySet(),
        locator: RegionLocator = this.locator,
    ) = RegionBanner.decide(rest, navigating, panelOpen, locator, installed, busy, dismissed)

    @Test
    fun offersTheSmallestRegionUnderTheMap() {
        val d = decide() as Decision.Show
        assertEquals("netherlands-overijssel", d.offer.region.id)
        assertEquals("Overijssel · ${PackDownloads.formatSize(123_000_000)}", d.offer.text)
        // Delhi at zoom 8 exactly: offered.
        assertEquals("delhi-ncr", (decide(rest = MapRest(LngLat(77.2, 28.6), 8.0)) as Decision.Show).offer.region.id)
        // Outside Overijssel but in the country: the country.
        assertEquals("netherlands", RegionBanner.offer(MapRest(LngLat(5.3, 51.7), 9.0), false, false, locator, emptyList(), emptySet(), emptySet())?.region?.id)
    }

    @Test
    fun neverWhileNavigatingOrWithAPanelOpen() {
        assertEquals(Decision.Hide(Hidden.NAVIGATING), decide(navigating = true))
        assertEquals(Decision.Hide(Hidden.NAVIGATING), decide(navigating = true, panelOpen = true))
        assertEquals(Decision.Hide(Hidden.PANEL_OPEN), decide(panelOpen = true))
    }

    @Test
    fun onlyCloseInOverARegionOfTheList() {
        assertEquals(Decision.Hide(Hidden.NO_CAMERA), decide(rest = null))
        assertEquals(Decision.Hide(Hidden.ZOOMED_OUT), decide(rest = zwolle.copy(zoom = 7.9)))
        assertEquals(Decision.Hide(Hidden.ZOOMED_OUT), decide(rest = zwolle.copy(zoom = 3.0)))
        // North Sea; and no region list loaded yet.
        assertEquals(Decision.Hide(Hidden.NO_REGION), decide(rest = MapRest(LngLat(2.5, 54.0), 9.0)))
        assertEquals(Decision.Hide(Hidden.NO_REGION), decide(locator = RegionLocator.EMPTY))
    }

    @Test
    fun notWhereARegionOnThePhoneHasTheMap() {
        val dam = MapRest(LngLat(4.89, 52.37), 12.0)
        assertEquals(Decision.Hide(Hidden.INSTALLED), decide(rest = dam, installed = listOf(amsterdam)))
        // The country on the phone covers its provinces too.
        assertEquals(Decision.Hide(Hidden.INSTALLED), decide(installed = listOf(netherlands)))
        // A city pack elsewhere does not hide the banner here.
        assertTrue(decide(installed = listOf(amsterdam)) is Decision.Show)
        // An installed region the list no longer has still counts.
        val old = region("old-twente", "Twente (old)", listOf(6.0, 52.0, 7.1, 52.6))
        assertEquals(Decision.Hide(Hidden.INSTALLED), decide(installed = listOf(old)))
    }

    @Test
    fun notWhileDownloadingNorOnceDismissed() {
        assertEquals(Decision.Hide(Hidden.DOWNLOADING), decide(busy = setOf("netherlands-overijssel")))
        assertEquals(Decision.Hide(Hidden.DISMISSED), decide(dismissed = setOf("netherlands-overijssel")))
        // Dismissing the province does not offer the country in its place.
        assertNull(RegionBanner.offer(zwolle, false, false, locator, emptyList(), emptySet(), setOf("netherlands-overijssel")))
        // Dismissed elsewhere: still offered here.
        assertTrue(decide(dismissed = setOf("delhi-ncr")) is Decision.Show)
    }

    @Test
    fun bordersDecideOverBoxes() {
        // Overijssel's border stops at 52.4 N: the north of its box is Friesland, so the country is offered there.
        val borders = RingBorders(
            mapOf("netherlands-overijssel" to listOf(listOf(LngLat(5.7, 52.0), LngLat(7.1, 52.0), LngLat(7.1, 52.4), LngLat(5.7, 52.4)))),
        )
        val withBorders = RegionLocator(listOf(netherlands, overijssel), borders)
        val north = MapRest(LngLat(6.0, 52.8), 10.0)
        assertEquals("netherlands", RegionBanner.offer(north, false, false, withBorders, emptyList(), emptySet(), emptySet())?.region?.id)
        assertEquals("netherlands-overijssel", RegionBanner.offer(north, false, false, locator, emptyList(), emptySet(), emptySet())?.region?.id)
    }

    @Test
    fun aTightBorderStillOffersTheRegionWhoseBoxAndPackCoverThePoint() {
        // Delhi NCR's pack covers Noida (inside its box), but a border drawn only around the Delhi
        // NCT excludes Noida (which is in Uttar Pradesh). The owner saw no "Download this region?"
        // prompt there. The box-based nearest fallback offers Delhi NCR all the same.
        val noida = MapRest(LngLat(77.39, 28.54), 12.0)
        assertEquals("delhi-ncr", RegionBanner.offer(noida, false, false, locator, emptyList(), emptySet(), emptySet())?.region?.id)
        val nct = RingBorders(mapOf("delhi-ncr" to listOf(listOf(LngLat(76.9, 28.4), LngLat(77.3, 28.4), LngLat(77.3, 28.8), LngLat(76.9, 28.8)))))
        val tight = RegionLocator(listOf(delhi), nct)
        // No border or box holds Noida now, but Delhi NCR's box is the nearest (0 km: inside it).
        assertNull(tight.at(LngLat(77.39, 28.54)).firstOrNull())
        assertEquals("delhi-ncr", RegionBanner.offer(noida, false, false, tight, emptyList(), emptySet(), emptySet())?.region?.id)
    }

    @Test
    fun theFallbackOffersOnlyARegionWhoseBoxCoversThePointNotANeighbour() {
        // Just outside Delhi NCR's box (east of 77.6): a mere neighbour is never offered in its place.
        assertNull(RegionBanner.offer(MapRest(LngLat(77.75, 28.55), 10.0), false, false, locator, emptyList(), emptySet(), emptySet()))
        assertNull(RegionBanner.boxCovering(LngLat(77.75, 28.55), RegionLocator(listOf(delhi)), emptyList()))
        // The smallest box covering the point wins when several boxes do.
        val wider = region("india-north", "North India", listOf(74.0, 26.0, 80.0, 31.0))
        assertEquals("delhi-ncr", RegionBanner.boxCovering(LngLat(77.39, 28.54), RegionLocator(listOf(wider, delhi)), emptyList())?.id)
    }

    @Test
    fun theFallbackRespectsDismissedDownloadingAndWhatIsOnThePhone() {
        val nct = RingBorders(mapOf("delhi-ncr" to listOf(listOf(LngLat(76.9, 28.4), LngLat(77.3, 28.4), LngLat(77.3, 28.8), LngLat(76.9, 28.8)))))
        val tight = RegionLocator(listOf(delhi), nct)
        val noida = MapRest(LngLat(77.39, 28.54), 12.0)
        assertEquals(Decision.Hide(Hidden.DISMISSED), RegionBanner.decide(noida, false, false, tight, emptyList(), emptySet(), setOf("delhi-ncr")))
        assertEquals(Decision.Hide(Hidden.DOWNLOADING), RegionBanner.decide(noida, false, false, tight, emptyList(), setOf("delhi-ncr"), emptySet()))
        // A region already on the phone is not offered again through the fallback.
        assertNull(RegionBanner.boxCovering(LngLat(77.39, 28.54), tight, listOf(delhi)))
    }

    @Test
    fun onlyPendingDownloadsAreBusy() {
        fun job(region: RegionPack, status: DownloadStatus) =
            DownloadJob(region, PackKind.DEFAULT, allowMetered = false, update = false, downloadBytes = 1, status = status)
        val jobs = listOf(
            job(overijssel, DownloadStatus.FAILED),
            job(netherlands, DownloadStatus.RUNNING),
        )
        assertEquals(setOf("netherlands", "c", "i"), RegionBanner.busy(jobs, setOf("c"), listOf("i")))
        // A failed download is offered again: its Download button is the retry.
        val busy = RegionBanner.busy(listOf(job(overijssel, DownloadStatus.FAILED)), emptySet(), emptyList())
        assertTrue(busy.isEmpty())
        assertEquals("netherlands-overijssel", RegionBanner.offer(zwolle, false, false, locator, emptyList(), busy, emptySet())?.region?.id)
        for (s in DownloadStatus.entries.filter { it != DownloadStatus.FAILED }) {
            assertEquals(setOf("netherlands-overijssel"), RegionBanner.busy(listOf(job(overijssel, s)), emptySet(), emptyList()))
        }
    }

    @Test
    fun theRegionListIsWantedOnlyCloseInAndOutsideRegionsOnThePhone() {
        assertTrue(RegionBanner.wantsRegionList(zwolle, navigating = false, haveList = false, installed = emptyList()))
        assertFalse(RegionBanner.wantsRegionList(zwolle, navigating = false, haveList = true, installed = emptyList()))
        assertFalse(RegionBanner.wantsRegionList(zwolle, navigating = true, haveList = false, installed = emptyList()))
        assertFalse(RegionBanner.wantsRegionList(zwolle.copy(zoom = 5.0), navigating = false, haveList = false, installed = emptyList()))
        assertFalse(RegionBanner.wantsRegionList(null, navigating = false, haveList = false, installed = emptyList()))
        assertFalse(RegionBanner.wantsRegionList(zwolle, navigating = false, haveList = false, installed = listOf(netherlands)))
    }

    @Test
    fun dismissalsAreRememberedAndBounded() {
        var stored: String? = null
        var reads = 0
        val d = RegionBannerDismissals({ reads++; stored }, { stored = it })
        // Nothing is read when it is made (the first composition): null until load().
        assertEquals(0, reads)
        assertNull(d.ids.value)
        d.load()
        d.load()
        assertEquals(1, reads)
        assertTrue(d.ids.value!!.isEmpty())
        d.dismiss("netherlands-overijssel")
        d.dismiss("netherlands-overijssel")
        assertEquals(setOf("netherlands-overijssel"), d.ids.value)
        assertEquals("netherlands-overijssel", stored)
        // A new start reads them back.
        val again = RegionBannerDismissals({ stored }, { stored = it })
        assertNull(again.ids.value)
        again.load()
        assertEquals(setOf("netherlands-overijssel"), again.ids.value)
        // Closed before the file was read: what was stored is kept.
        val early = RegionBannerDismissals({ stored }, { stored = it })
        early.dismiss("netherlands-drenthe")
        assertEquals(setOf("netherlands-overijssel", "netherlands-drenthe"), early.ids.value)
        early.load()
        assertEquals(setOf("netherlands-overijssel", "netherlands-drenthe"), early.ids.value)
        // Only the most recent are kept.
        for (i in 0 until RegionBannerDismissals.MAX + 5) d.dismiss("r$i")
        assertEquals(RegionBannerDismissals.MAX, d.ids.value!!.size)
        assertFalse("netherlands-overijssel" in d.ids.value!!)
        assertTrue("r${RegionBannerDismissals.MAX + 4}" in d.ids.value!!)
        assertEquals(RegionBannerDismissals.MAX, RegionBannerDismissals.parse(stored).size)
        assertTrue(RegionBannerDismissals.parse(null).isEmpty())
        assertEquals(setOf("a", "b"), RegionBannerDismissals.parse("a\n\n b \n"))
    }
}
