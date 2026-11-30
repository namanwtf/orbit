package org.orbitmaps.app.ui.regions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.PackDownloads
import org.orbitmaps.app.packs.PackFile
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionLocator
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.packs.RingBorders

/**
 * The in-drive "Download this area" coverage: the region resolution it shares
 * with the browse banner ([RegionBanner.offerAt]) and the pure rules behind
 * the honest blank-map line and the battery-sparing recompute ([DriveCoverage]).
 * The owner's real case — driving in Noida with no pack, a black void and no
 * prompt — is pinned here so it never silently regresses.
 */
class DriveCoverageTest {
    private val sha = "d".repeat(64)

    private fun region(id: String, name: String, bbox: List<Double>, bytes: Long = 49_233_509) = RegionPack(
        id = id, name = name, bbox = bbox,
        center = listOf((bbox[0] + bbox[2]) / 2, (bbox[1] + bbox[3]) / 2),
        version = "1",
        files = mapOf(PackKind.MAP to PackFile("$id.pmtiles", bytes, sha)),
    )

    // Delhi NCR's box exactly as the bundled region-index.json gives it.
    private val delhiNcr = region("delhi-ncr", "Delhi NCR", listOf(76.8, 28.3, 77.6, 28.9))
    private val uttarPradesh = region("india-central-zone-uttar-pradesh", "Uttar Pradesh", listOf(77.06, 23.85, 84.66, 30.43), bytes = 331_296_227)
    private val locator = RegionLocator(listOf(delhiNcr, uttarPradesh))

    // Noida (Delhi NCR), where the owner saw the black void: ~28.57 N, 77.32 E.
    private val noida = LngLat(77.32, 28.57)

    @Test
    fun drivingInNoidaOffersDelhiNcrWithItsSize() {
        val offer = RegionBanner.offerAt(noida, locator, installed = emptyList(), busy = emptySet(), dismissed = emptySet())
        assertEquals("delhi-ncr", offer?.region?.id)
        // The smallest box wins over the state around it.
        assertEquals("Delhi NCR · ${PackDownloads.formatSize(49_233_509)}", offer?.text)
    }

    @Test
    fun drivingOutOfANarrowerDownloadedPackIsReportedUncoveredAndOffersTheWiderRegion() {
        // The owner's real case: they had the narrower "Delhi" pack (the National Capital Territory,
        // east edge ~77.35), fine in Delhi. Driving east into Noida (~77.38 E) leaves that pack's
        // coverage, so the map went blank with no buildings and no prompt. The coverage check keys off
        // the DOWNLOADED pack's real extent — not "is a region defined here" — so the point is reported
        // uncovered, and the region offered is the one that actually covers it: Delhi NCR.
        val delhiNct = region("india-northern-zone-national-capital-territory-of-delhi", "Delhi", listOf(76.83, 28.4, 77.35, 28.89), bytes = 32_659_798)
        val catalog = RegionLocator(listOf(delhiNct, delhiNcr, uttarPradesh))
        val noidaEast = LngLat(77.38, 28.57)
        // Not covered though a downloaded pack (Delhi NCT) is right next door.
        assertFalse(RegionBanner.covered(noidaEast, catalog, installed = listOf(delhiNct)))
        val offer = RegionBanner.offerAt(noidaEast, catalog, installed = listOf(delhiNct), busy = emptySet(), dismissed = emptySet())
        assertEquals("delhi-ncr", offer?.region?.id)
        // Back inside the Delhi NCT pack (central Delhi): covered, so no card.
        assertTrue(RegionBanner.covered(LngLat(77.2, 28.6), catalog, installed = listOf(delhiNct)))
        assertNull(RegionBanner.offerAt(LngLat(77.2, 28.6), catalog, installed = listOf(delhiNct), busy = emptySet(), dismissed = emptySet()))
    }

    @Test
    fun theOfferHoldsEvenWhereAHandMadeBorderIsTighterThanThePack() {
        // A border drawn only around the Delhi NCT excludes Noida (which is in Uttar Pradesh), yet
        // Delhi NCR's pack covers it: the box fallback still offers Delhi NCR, as on the browse map.
        val nct = RingBorders(mapOf("delhi-ncr" to listOf(listOf(LngLat(76.9, 28.4), LngLat(77.3, 28.4), LngLat(77.3, 28.8), LngLat(76.9, 28.8)))))
        val tight = RegionLocator(listOf(delhiNcr), nct)
        assertNull("no border or box ring holds Noida now", tight.at(noida).firstOrNull())
        assertEquals("delhi-ncr", RegionBanner.offerAt(noida, tight, emptyList(), emptySet(), emptySet())?.region?.id)
    }

    @Test
    fun nothingIsOfferedWhereAPackOnThePhoneAlreadyCoversTheFix() {
        assertNull(RegionBanner.offerAt(noida, locator, installed = listOf(delhiNcr), busy = emptySet(), dismissed = emptySet()))
        // A pack elsewhere does not cover Noida: still offered.
        val berlin = region("berlin", "Berlin", listOf(13.0, 52.3, 13.8, 52.7))
        assertEquals("delhi-ncr", RegionBanner.offerAt(noida, locator, installed = listOf(berlin), busy = emptySet(), dismissed = emptySet())?.region?.id)
    }

    @Test
    fun aDownloadingOrDismissedAreaIsNotOfferedAgain() {
        assertNull(RegionBanner.offerAt(noida, locator, emptyList(), busy = setOf("delhi-ncr"), dismissed = emptySet()))
        assertNull(RegionBanner.offerAt(noida, locator, emptyList(), busy = emptySet(), dismissed = setOf("delhi-ncr")))
    }

    @Test
    fun outsideEveryRegionNothingIsOffered() {
        // The Bay of Bengal: no region of the list holds it, and no mere neighbour is offered.
        assertNull(RegionBanner.offerAt(LngLat(88.0, 15.0), locator, emptyList(), emptySet(), emptySet()))
    }

    @Test
    fun coverageRecomputesPerCellNotPerFix() {
        // Two fixes a few metres apart share a cell (no recompute); a fix a kilometre away is a new cell.
        assertEquals(DriveCoverage.cell(LngLat(77.320, 28.570)), DriveCoverage.cell(LngLat(77.323, 28.572)))
        assertNotEquals(DriveCoverage.cell(LngLat(77.32, 28.57)), DriveCoverage.cell(LngLat(77.36, 28.57)))
        // Cells are distinct across the sign of each axis (no aliasing of + and − coordinates).
        assertNotEquals(DriveCoverage.cell(LngLat(1.0, 1.0)), DriveCoverage.cell(LngLat(-1.0, 1.0)))
        assertNotEquals(DriveCoverage.cell(LngLat(1.0, 1.0)), DriveCoverage.cell(LngLat(1.0, -1.0)))
    }

    @Test
    fun theHonestLineShowsOnlyOnAGenuinelyBlankMap() {
        // Zoomed in to streets, uncovered, and nothing drawing online (Private mode, or online failed): say so.
        assertTrue(DriveCoverage.showNoMapLine(hasOffer = true, onlineDrawing = false, zoomedToStreets = true))
        // Online tiles are drawing: the map is not blank, so no "no map" line (the card still offers download).
        assertFalse(DriveCoverage.showNoMapLine(hasOffer = true, onlineDrawing = true, zoomedToStreets = true))
        // Covered by a pack (no offer): never.
        assertFalse(DriveCoverage.showNoMapLine(hasOffer = false, onlineDrawing = false, zoomedToStreets = true))
        // Zoomed out (overview): the low-zoom base can draw, so no blank-map claim.
        assertFalse(DriveCoverage.showNoMapLine(hasOffer = true, onlineDrawing = false, zoomedToStreets = false))
        // The street threshold matches the browse banner's minimum zoom.
        assertTrue(DriveCoverage.zoomedToStreets(DriveCoverage.STREET_ZOOM))
        assertFalse(DriveCoverage.zoomedToStreets(DriveCoverage.STREET_ZOOM - 0.1))
    }
}
