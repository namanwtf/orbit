package org.orbitmaps.app.packs

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.map.Basemap
import org.orbitmaps.app.map.BasemapChoice
import org.orbitmaps.app.map.MapInputs
import org.orbitmaps.app.routing.RoutingFixtures
import org.orbitmaps.app.routing.RoutingRegions
import org.orbitmaps.app.ui.regions.MapRest
import org.orbitmaps.app.ui.regions.RegionBanner
import org.orbitmaps.app.ui.regions.RouteRegions
import org.orbitmaps.app.ui.regions.SwitchTexts
import java.io.File
import java.nio.file.Files

/** Split regions: the old region is never offered, an installed copy keeps working, its parts win where they cover. */
class SupersessionTest {
    private val sha = "d".repeat(64)
    private val mb = 1_000_000L

    private fun region(id: String, name: String, bbox: List<Double>, mapMb: Long = 100, parent: String? = null, supersededBy: List<String> = emptyList()) = RegionPack(
        id = id, name = name, bbox = bbox,
        center = listOf((bbox[0] + bbox[2]) / 2, (bbox[1] + bbox[3]) / 2),
        version = "20261129",
        files = mapOf(
            PackKind.MAP to PackFile("$id.pmtiles", mapMb * mb, sha),
            PackKind.ROUTING to PackFile("$id-valhalla.tar", mapMb * mb, sha, PackFile("$id-valhalla.tar.gz", mapMb * mb / 2, sha)),
        ),
        country = "NL", continent = "europe", parent = parent, path = if (parent != null) listOf("Netherlands") else emptyList(),
        supersededBy = supersededBy,
    )

    private val partIds = listOf("netherlands-drenthe", "netherlands-noord-holland", "netherlands-utrecht")
    private val netherlands = region("netherlands", "Netherlands", listOf(3.3, 50.7, 7.3, 53.6), mapMb = 900, supersededBy = partIds)

    /** The copy on the phone, written before the manifest marked it (region.json has no superseded_by). */
    private val netherlandsOnPhone = netherlands.copy(supersededBy = emptyList(), version = "20261127")
    private val utrecht = region("netherlands-utrecht", "Utrecht", listOf(4.79, 51.85, 5.63, 52.31), mapMb = 60, parent = "netherlands")
    private val noordHolland = region("netherlands-noord-holland", "Noord-Holland", listOf(4.49, 52.16, 5.33, 53.2), mapMb = 110, parent = "netherlands")
    private val drenthe = region("netherlands-drenthe", "Drenthe", listOf(6.11, 52.61, 7.1, 53.21), mapMb = 40, parent = "netherlands")
    private val amsterdam = region("amsterdam", "Amsterdam", listOf(4.7, 52.27, 5.1, 52.46), mapMb = 30)
    private val belgium = region("belgium", "Belgium", listOf(2.5, 49.5, 6.4, 51.5), mapMb = 300)
    private val manifest = listOf(netherlands, utrecht, noordHolland, drenthe, amsterdam, belgium)
    private val remote = manifest.associateBy { it.id }

    private val utrechtCity = LngLat(5.12, 52.09)
    private val centraal = LngLat(4.90, 52.378)
    private val groningen = LngLat(6.57, 53.4) // in the Netherlands, in none of the listed provinces
    private val assen = LngLat(6.56, 52.99)

    // ---- Never offered --------------------------------------------------------

    @Test
    fun theCatalogueSearchAndNearYouLeaveOutTheOldRegion() {
        val catalog = RegionCatalog.of(manifest)
        assertNull(catalog["netherlands"])
        assertEquals(5, catalog.size)
        // Searching the country lists its provinces, not the old whole-country region.
        val hits = catalog.search("netherlands").map { it.region.id }
        assertFalse(hits.toString(), "netherlands" in hits)
        assertTrue(hits.containsAll(partIds))
        // Near you in Groningen (no province of the list holds it): the old region would be "You are here".
        assertTrue(catalog.near(groningen).none { it.entry.region.id == "netherlands" })
        assertEquals("netherlands-utrecht", catalog.near(utrechtCity).first().entry.region.id)
        // The tree, all groups open.
        val rows = RegionBrowse.build(catalog, hidden = emptySet(), query = "", position = groningen, toggled = emptySet())
        assertTrue(rows.visibleKeys().toString(), rows.visibleKeys().none { it.endsWith(":netherlands") })
        // The first-start suggestions too.
        assertTrue(RegionSuggest.choices(manifest, groningen).all.none { it.region.id == "netherlands" })
        // "Groningen is in …": no offered region holds it, so no row; Assen is in Drenthe.
        val towns = TownRegions.of(
            listOf(TownHit("Groningen", groningen), TownHit("Assen", assen)), catalog,
            RegionLocator(catalog.entries.map { it.region }), onPhone = emptySet(),
        )
        assertEquals(listOf("netherlands-drenthe"), towns.map { it.entry.region.id })
        // An installed old copy is still listed under On this phone, through its own entry.
        assertEquals("Netherlands", RegionCatalog.entry(netherlandsOnPhone).region.name)
    }

    @Test
    fun theMapBannerOffersThePartNeverTheOldRegion() {
        val locator = RegionLocator(manifest)
        fun at(p: LngLat, installed: List<RegionPack> = emptyList()) =
            RegionBanner.decide(MapRest(p, 11.0), false, false, locator, installed, emptySet(), emptySet())
        assertEquals("netherlands-utrecht", (at(utrechtCity) as RegionBanner.Decision.Show).offer.region.id)
        // Only the old region holds Groningen: no banner rather than offering it.
        assertEquals(RegionBanner.Decision.Hide(RegionBanner.Hidden.NO_REGION), at(groningen))
        // The old region on the phone covers the map: nothing to offer while it is there.
        assertEquals(RegionBanner.Decision.Hide(RegionBanner.Hidden.INSTALLED), at(utrechtCity, listOf(netherlandsOnPhone)))
    }

    @Test
    fun theRouteSheetSuggestsThePartsNeverTheOldRegion() {
        val line = listOf(centraal, utrechtCity, assen)
        val summary = RouteRegions.missing(line, RegionLocator(manifest), installed = emptyList(), busy = emptySet())
        val ids = summary.regions.map { it.id }
        assertFalse(ids.toString(), "netherlands" in ids)
        // Amsterdam, then Utrecht; between Utrecht and Drenthe only the old region holds the line: skipped.
        assertEquals(listOf("amsterdam", "netherlands-utrecht", "netherlands-drenthe"), ids)
        // With the old region on the phone the whole route is covered.
        assertTrue(RouteRegions.missing(line, RegionLocator(manifest), listOf(netherlandsOnPhone), emptySet()).isEmpty)
    }

    // ---- Update all -----------------------------------------------------------

    @Test
    fun updateAllNeverRedownloadsTheOldRegionAndListsItAsReplaced() {
        val dir = File("unused")
        val installed = listOf(netherlandsOnPhone, utrecht.copy(version = "20261101")).map { InstalledRegion(it, dir) }
        val file = PackFile("x.pmtiles", 10, sha)
        fun need(bytes: Long) = SpaceNeed(mapOf(PackKind.MAP to file), bytes, bytes, bytes)
        // Both have changed files: the old region's would be a full re-download.
        val needs = mapOf("netherlands" to need(900 * mb), "netherlands-utrecht" to need(60 * mb))
        val u = UpdateSummary.of(installed, remote, needs, busy = emptySet())
        assertEquals(listOf("netherlands-utrecht"), u.regions.map { it.id })
        assertEquals(60 * mb, u.downloadBytes)
        assertEquals(listOf("netherlands"), u.replaced.map { it.id })
        assertEquals("Netherlands: replaced by smaller regions, not updated", SwitchTexts.replacedLine(u.replaced))
        // Only the replaced region: nothing to update, still listed.
        val only = UpdateSummary.of(installed.take(1), remote, needs, emptySet())
        assertTrue(only.isEmpty)
        assertEquals(listOf("netherlands"), only.replaced.map { it.id })
        assertNull(SwitchTexts.replacedLine(UpdateSummary.NONE.replaced))
    }

    // ---- Switch: which parts are ticked -----------------------------------------

    private fun plan(
        here: LngLat? = null,
        places: List<LngLat> = emptyList(),
        onPhone: Set<String> = setOf("netherlands"),
        busy: Set<String> = emptySet(),
        holds: (RegionPack, LngLat) -> Boolean = RegionLocator.EMPTY::holds,
    ) = Supersession.plan(netherlandsOnPhone, netherlands, remote, onPhone, busy, here, places, holds)

    @Test
    fun switchListsEveryPartWithItsSizeAndTicksTheOneYouAreIn() {
        val p = plan(here = utrechtCity)
        assertEquals("netherlands", p.old.id)
        // Where you are first, then by name.
        assertEquals(listOf("netherlands-utrecht", "netherlands-drenthe", "netherlands-noord-holland"), p.parts.map { it.region.id })
        assertEquals(SwitchPart.HERE, p.parts[0].reason)
        assertEquals(setOf("netherlands-utrecht"), p.preselected)
        // Sizes: the download (gzip copies) and the space on the phone.
        assertEquals(utrecht.downloadBytesFor(PackKind.DEFAULT), p.parts[0].downloadBytes)
        // On the phone: the map, and the routing tiles kept compressed (about their copy's size).
        val onPhone = 60 * mb + CompactStorage.installedBytes(PackKind.ROUTING, utrecht.files.getValue(PackKind.ROUTING))
        assertEquals(onPhone, p.parts[0].installedBytes)
        assertEquals(utrecht.bytesFor(PackKind.DEFAULT), onPhone)
        assertEquals("1 region · ${PackDownloads.formatSize(90 * mb)} to download, ${PackDownloads.formatSize(onPhone)} on your phone", SwitchTexts.total(p, p.preselected))
    }

    @Test
    fun savedPlacesAndRecentsTickTheirPartsAndWithNoneNothingIsTicked() {
        val p = plan(places = listOf(assen, centraal))
        assertEquals(setOf("netherlands-drenthe", "netherlands-noord-holland"), p.preselected)
        assertTrue(p.parts.filter { it.reason != null }.all { it.reason == SwitchPart.PLACES })
        // Position in Groningen (no part holds it), no places: nothing ticked, the user picks.
        val none = plan(here = groningen)
        assertTrue(none.preselected.isEmpty())
        assertEquals("Pick at least one region", SwitchTexts.total(none, none.preselected))
        assertTrue(none.chosen(none.preselected).isEmpty())
        // A border finer than the box decides: Utrecht's border leaves this point out.
        val borders = RingBorders(mapOf("netherlands-utrecht" to listOf(listOf(LngLat(5.3, 51.9), LngLat(5.6, 51.9), LngLat(5.6, 52.3), LngLat(5.3, 52.3)))))
        assertTrue(plan(here = utrechtCity, holds = RegionLocator(emptyList(), borders)::holds).preselected.isEmpty())
    }

    @Test
    fun partsOnThePhoneOrDownloadingAreNotOfferedAgain() {
        val p = plan(here = utrechtCity, places = listOf(assen), onPhone = setOf("netherlands", "netherlands-utrecht"), busy = setOf("netherlands-drenthe"))
        val byId = p.parts.associateBy { it.region.id }
        assertTrue(byId.getValue("netherlands-utrecht").onPhone)
        assertTrue(byId.getValue("netherlands-drenthe").busy)
        assertTrue(p.preselected.isEmpty())
        assertTrue(p.chosen(setOf("netherlands-utrecht", "netherlands-drenthe", "netherlands-noord-holland")).map { it.id } == listOf("netherlands-noord-holland"))
    }

    @Test
    fun removingTheOldRegionIsOfferedOnlyOnceThePartsAreIn() {
        // Nothing downloaded yet.
        assertFalse(plan().canRemoveOld)
        assertNull(SwitchTexts.progress(plan()))
        // One part queued: not yet.
        val queued = plan(busy = setOf("netherlands-utrecht"))
        assertFalse(queued.canRemoveOld)
        assertEquals("Downloading its smaller regions", SwitchTexts.progress(queued))
        // One in, another still downloading (or stopped half-way): not yet.
        val half = plan(onPhone = setOf("netherlands", "netherlands-utrecht"), busy = setOf("netherlands-drenthe"))
        assertFalse(half.canRemoveOld)
        assertEquals("1 of 3 on this phone · downloading more", SwitchTexts.progress(half))
        // What was chosen is installed and verified: offered, saying what stops working offline.
        val done = plan(onPhone = setOf("netherlands", "netherlands-utrecht"))
        assertTrue(done.canRemoveOld)
        assertFalse(done.complete)
        assertEquals("Remove Netherlands", SwitchTexts.removeLabel(done))
        val body = SwitchTexts.removeBody(done, 900 * mb)
        assertTrue(body, body.startsWith("Frees 900.0 MB. On this phone: Utrecht. Elsewhere in Netherlands"))
        // Every part in: nothing is lost.
        val all = plan(onPhone = setOf("netherlands") + partIds)
        assertTrue(all.canRemoveOld && all.complete)
        assertTrue(SwitchTexts.removeBody(all, null).startsWith("All 3 regions that replace it are on this phone"))
    }

    // ---- Old and new on the phone: the new parts win --------------------------------

    @Test
    fun aPartReplacesItsOldRegionByTheMarkOrByItsParent() {
        // The manifest's mark.
        assertTrue(Supersession.replaces(utrecht.copy(parent = null), netherlands))
        // No mark on the installed copy (written before it): the part's parent says it.
        assertTrue(Supersession.replaces(utrecht, netherlandsOnPhone))
        // A part of a part (Oberbayern in a split Germany) is inside it too.
        assertTrue(Supersession.replaces(utrecht.copy(id = "netherlands-utrecht-stad", parent = "netherlands-utrecht"), netherlandsOnPhone))
        // A city pack inside the country is not a part of it; nor is a region itself or an unrelated one.
        assertFalse(Supersession.replaces(amsterdam, netherlandsOnPhone))
        assertFalse(Supersession.replaces(netherlandsOnPhone, netherlandsOnPhone))
        assertFalse(Supersession.replaces(utrecht, belgium))
        assertFalse(Supersession.replaces(utrecht.copy(parent = "netherlandsx"), netherlandsOnPhone))
        assertEquals(setOf("netherlands"), Supersession.replacedAmong(listOf(netherlandsOnPhone, utrecht, amsterdam)))
        assertTrue(Supersession.replacedAmong(listOf(netherlandsOnPhone, amsterdam)).isEmpty())
    }

    @Test
    fun whereBothHoldAPointThePartComesFirstWhateverItsSize() {
        assertEquals(listOf("amsterdam", "netherlands-noord-holland", "netherlands"), Supersession.prefer(listOf(netherlandsOnPhone, noordHolland, amsterdam)).map { it.id })
        // Made explicit, not left to box sizes: a part with a box larger than its old region still wins.
        val tinyOld = netherlandsOnPhone.copy(bbox = listOf(5.0, 52.0, 5.2, 52.2))
        assertEquals(listOf("netherlands-utrecht", "netherlands"), Supersession.prefer(listOf(tinyOld, utrecht)).map { it.id })
    }

    @Test
    fun theActiveRegionMovesToThePartTheUserIsIn() {
        val nl = netherlandsOnPhone
        // In Utrecht with both on the phone: the province takes over from the old region.
        assertEquals(utrecht, Supersession.switchActive(nl, listOf(nl, utrecht)))
        // In the province already: it stays.
        assertNull(Supersession.switchActive(utrecht, listOf(nl, utrecht)))
        // In Groningen only the old region holds the position: it stays active (and works) there.
        assertNull(Supersession.switchActive(nl, listOf(nl)))
        assertEquals(nl, Supersession.switchActive(utrecht, listOf(nl)))
        // Unrelated overlaps of extracts (none cut to its box: this Amsterdam has a continent) keep the
        // existing rule: the active region stays while it holds the position.
        assertNull(Supersession.switchActive(nl, listOf(nl, amsterdam)))
        // No active region: the best one holding the position.
        assertEquals(amsterdam, Supersession.switchActive(null, listOf(nl, noordHolland, amsterdam)))
        assertNull(Supersession.switchActive(nl, emptyList()))
    }

    // ---- A region cut to its box inside a state's box --------------------------------

    /** Delhi NCR as packs.json lists it: cut to its box (76.8–77.6 E, 28.3–28.9 N). */
    private val ncr = RegionPack(
        id = "delhi-ncr", name = "Delhi NCR", bbox = listOf(76.8, 28.3, 77.6, 28.9), center = listOf(77.2, 28.6), version = "20261212",
        files = mapOf(PackKind.MAP to PackFile("delhi-ncr.pmtiles", 200 * mb, sha)), country = "IN", clip = RegionPack.CLIP_BOX,
    )

    /** Haryana's extract: cut to the state, but its box (74.44–77.62 E) also holds Noida and East Delhi. */
    private val haryana = RegionPack(
        id = "india-northern-zone-haryana", name = "Haryana", bbox = listOf(74.44, 27.63, 77.62, 30.95), center = listOf(76.0, 29.2), version = "20261212",
        files = mapOf(PackKind.MAP to PackFile("india-northern-zone-haryana.pmtiles", 300 * mb, sha)),
        country = "IN", continent = "asia", parent = "india-northern-zone", clip = "none",
    )
    private val noida = LngLat(77.39, 28.57)
    private val panipat = LngLat(76.97, 29.39)
    private val chandigarh = LngLat(76.78, 30.73)

    private fun holding(p: LngLat, vararg r: RegionPack) = r.filter { RegionLocator.boxContains(it.bbox, p.lon, p.lat) }

    @Test
    fun inNoidaWithTheStateActiveDelhiNcrBecomesActive() {
        assertTrue(ncr.fillsBox)
        assertFalse(haryana.fillsBox)
        // The owner's phone: Haryana active (its box holds Noida), Delhi NCR installed too.
        assertEquals(listOf(haryana, ncr), holding(noida, haryana, ncr))
        assertEquals(ncr, Supersession.switchActive(haryana, holding(noida, haryana, ncr), noida))
        // Region.json written before the cut was kept (no "source"): Delhi NCR is outside the catalogue, Haryana is not.
        val ncrOld = ncr.copy(clip = null)
        val haryanaOld = haryana.copy(clip = null)
        assertEquals(ncrOld, Supersession.switchActive(haryanaOld, listOf(haryanaOld, ncrOld), noida))
        // Delhi NCR active: it stays (in Gurugram too, where Haryana has the data as well).
        assertNull(Supersession.switchActive(ncr, holding(noida, haryana, ncr), noida))
        assertNull(Supersession.switchActive(ncr, holding(LngLat(77.03, 28.46), haryana, ncr), LngLat(77.03, 28.46)))
        // No active region, or one elsewhere: Delhi NCR, cut to its box, before the state.
        assertEquals(ncr, Supersession.switchActive(null, holding(noida, haryana, ncr), noida))
        assertEquals(ncr, Supersession.switchActive(belgium, holding(noida, haryana, ncr), noida))
        assertEquals(listOf(ncr, haryana), Supersession.prefer(listOf(haryana, ncr)))
    }

    @Test
    fun inHaryanaOutsideDelhiNcrTheStateStaysOrBecomesActive() {
        // Panipat: Haryana proper, outside Delhi NCR's box.
        assertEquals(listOf(haryana), holding(panipat, haryana, ncr))
        assertNull(Supersession.switchActive(haryana, holding(panipat, haryana, ncr), panipat))
        // Driving out of Delhi NCR towards Chandigarh: the state takes over once Delhi NCR's box is left.
        assertEquals(haryana, Supersession.switchActive(ncr, holding(panipat, haryana, ncr), panipat))
        assertEquals(haryana, Supersession.switchActive(ncr, holding(chandigarh, haryana, ncr), chandigarh))
    }

    @Test
    fun alongDelhiNcrsEdgeTheActiveStateDoesNotSwitchToAndFro() {
        // 100 m inside Delhi NCR's west edge (76.8 E), in Haryana: the state stays; 1 km inside, Delhi NCR takes over.
        val metre = 1 / (111_195.0 * Math.cos(Math.toRadians(28.6)))
        val nearEdge = LngLat(76.8 + 100 * metre, 28.6)
        val wellInside = LngLat(76.8 + 1_000 * metre, 28.6)
        assertEquals(100.0, Supersession.insideBy(ncr.bbox, nearEdge), 1.0)
        assertNull(Supersession.switchActive(haryana, holding(nearEdge, haryana, ncr), nearEdge))
        assertEquals(ncr, Supersession.switchActive(haryana, holding(wellInside, haryana, ncr), wellInside))
        // Delhi NCR active at the edge stays while its box holds the position (the rule for any active region).
        assertNull(Supersession.switchActive(ncr, holding(nearEdge, haryana, ncr), nearEdge))
        assertTrue(Supersession.insideBy(ncr.bbox, panipat) < 0)
    }

    @Test
    fun aRegionTheUserMadeActiveStaysWhileItHoldsThePosition() {
        // "Show on map" on Haryana while in Noida: kept, as any region holding the position was before.
        assertNull(Supersession.switchActive(haryana, holding(noida, haryana, ncr), noida, chosen = true))
        // Picked, but its box does not hold the position: the region that does, as before.
        assertEquals(ncr, Supersession.switchActive(belgium, holding(noida, haryana, ncr), noida, chosen = true))
        // A part still replaces its old region, picked or not (unchanged).
        assertEquals(utrecht, Supersession.switchActive(netherlandsOnPhone, listOf(netherlandsOnPhone, utrecht), utrechtCity, chosen = true))
    }

    @Test
    fun splitRegionsKeepTheirRuleWithARegionCutToItsBoxAround() {
        // Amsterdam cut to its box inside Noord-Holland's box, the old Netherlands on the phone too.
        val ams = amsterdam.copy(continent = null, clip = RegionPack.CLIP_BOX)
        val nl = netherlandsOnPhone
        val all = listOf(nl, noordHolland, ams)
        // The old region gives way to its part outside Amsterdam's box, as before.
        assertEquals(utrecht, Supersession.switchActive(nl, listOf(nl, utrecht), utrechtCity))
        assertNull(Supersession.switchActive(utrecht, listOf(nl, utrecht), utrechtCity))
        // At Centraal the region cut to its box has the data: it is the one made active, from either.
        assertEquals(ams, Supersession.switchActive(nl, all, centraal))
        assertEquals(ams, Supersession.switchActive(noordHolland, all, centraal))
        assertEquals(listOf("amsterdam", "netherlands-noord-holland", "netherlands"), Supersession.prefer(all).map { it.id })
    }

    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("orbit-supersession").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    /** On the phone as the app writes it: region.json keeps the catalogue's continent and parent. */
    private fun installed(pack: RegionPack): InstalledRegion =
        RoutingFixtures.region(root, pack.id, pack.bbox, name = pack.name)
            .let { it.copy(pack = it.pack.copy(continent = pack.continent, parent = pack.parent)) }

    @Test
    fun routingUsesThePartForATripInsideItAndTheOldRegionAcrossParts() {
        val nl = installed(netherlandsOnPhone)
        val ut = installed(utrecht)
        val regions = listOf(nl, ut)
        assertEquals("netherlands-utrecht", RoutingRegions.covering(regions, listOf(utrechtCity, LngLat(5.0, 52.2)))!!.pack.id)
        // Utrecht to Assen: no part on the phone covers it, the old region still routes it.
        assertEquals("netherlands", RoutingRegions.covering(regions, listOf(utrechtCity, assen))!!.pack.id)
        // A part wins even with a box larger than the old region's.
        val tinyOld = nl.copy(pack = nl.pack.copy(bbox = listOf(5.0, 52.0, 5.2, 52.2)))
        assertEquals("netherlands-utrecht", RoutingRegions.covering(listOf(tinyOld, ut), listOf(LngLat(5.1, 52.1)))!!.pack.id)
    }

    @Test
    fun theMapDrawsThePartWhereItHoldsTheCentreAndTheOldRegionElsewhere() {
        val nl = installed(netherlandsOnPhone)
        val ut = installed(utrecht)
        val ams = installed(amsterdam)
        val regions = listOf(nl, ut, ams)
        // The old region is active (it was the only one): it gives way to its part.
        assertEquals("netherlands-utrecht", MapInputs.of(regions, nl, null, null).active)
        assertEquals(ut, (BasemapChoice.choose(utrechtCity, 12.0, regions, nl, null) as Basemap.Local).region)
        assertEquals(nl, (BasemapChoice.choose(groningen, 12.0, regions, nl, null) as Basemap.Local).region)
        // Another active region is left as it is.
        assertEquals("amsterdam", MapInputs.of(regions, ams, null, null).active)
        assertEquals("netherlands", MapInputs.of(listOf(nl, ams), nl, null, null).active)
    }
}
