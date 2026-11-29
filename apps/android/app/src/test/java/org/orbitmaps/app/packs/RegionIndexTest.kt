package org.orbitmaps.app.packs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.RegionList
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.ui.regions.MapRest
import org.orbitmaps.app.ui.regions.RegionBanner

/**
 * The bundled offline region index: it parses into usable regions, and the
 * catalogue, "Near you", the locator and the download banner resolve against
 * it with no network. The live manifest wins whenever it is loaded.
 */
class RegionIndexTest {
    // A compact index like infra/scripts/packs_manifest.py writes: short keys, download size in "dl",
    // a superseded parent (netherlands) and its part, and a city whose box sits inside the country.
    private val json = """
        {"v":1,"generated":"2026-11-29T18:01:55Z","regions":[
        {"id":"amsterdam","name":"Amsterdam","bbox":[4.7,52.27,5.1,52.46],"center":[4.9,52.365],"dl":30279292,"c":"NL","k":"europe"},
        {"id":"netherlands","name":"Netherlands","bbox":[3.3,50.7,7.3,53.6],"center":[5.3,52.15],"dl":900000000,"c":"NL","k":"europe","sup":["netherlands-overijssel"]},
        {"id":"netherlands-overijssel","name":"Overijssel","bbox":[5.7,52.0,7.1,52.9],"center":[6.4,52.45],"dl":123000000,"c":"NL","k":"europe","p":"netherlands","path":["Netherlands"]},
        {"id":"berlin","name":"Berlin","bbox":[13.0,52.3,13.8,52.7],"center":[13.4,52.5],"dl":40000000,"c":"DE","k":"europe"}
        ]}
    """.trimIndent()

    private val regions = RegionIndex.parse(json)

    @Test
    fun parsesEveryRegionWithItsFieldsAndDownloadSize() {
        assertEquals(listOf("amsterdam", "netherlands", "netherlands-overijssel", "berlin"), regions.map { it.id })
        val ov = regions.first { it.id == "netherlands-overijssel" }
        assertEquals("Overijssel", ov.name)
        assertEquals("NL", ov.country)
        assertEquals("europe", ov.continent)
        assertEquals("netherlands", ov.parent)
        assertEquals(listOf("Netherlands"), ov.path)
        assertEquals(listOf(5.7, 52.0, 7.1, 52.9), ov.bbox)
        // "dl" is the figure the banner and the list show as the download size.
        assertEquals(123_000_000L, ov.downloadBytesFor(PackKind.DEFAULT))
        // The superseded parent carries its replacements.
        assertEquals(listOf("netherlands-overijssel"), regions.first { it.id == "netherlands" }.supersededBy)
    }

    @Test
    fun ignoresAWrongVersionOrMalformedEntry() {
        assertTrue(RegionIndex.parse("""{"v":2,"regions":[]}""").isEmpty())
        assertTrue(RegionIndex.parse("not json").isEmpty())
        // A bad id is dropped; the rest survive.
        val mixed = RegionIndex.parse(
            """{"v":1,"regions":[{"id":"Bad Id","name":"x","bbox":[0,0,1,1],"center":[0.5,0.5],"dl":1},
               {"id":"ok","name":"Ok","bbox":[0,0,1,1],"center":[0.5,0.5],"dl":5}]}""",
        )
        assertEquals(listOf("ok"), mixed.map { it.id })
    }

    @Test
    fun catalogueAndNearYouWorkOffThisIndex() {
        val catalog = RegionCatalog.of(regions)
        // Superseded parent is never listed; its part is.
        val ids = catalog.entries.map { it.region.id }.toSet()
        assertTrue("netherlands-overijssel" in ids)
        assertFalse("netherlands" in ids)
        // Search by name and by country, accent/case-insensitive.
        assertEquals("amsterdam", catalog.search("amster").first().region.id)
        assertTrue(catalog.search("germany").any { it.region.id == "berlin" })
        // Near you: a point in Overijssel lists Overijssel (its box holds it; the country is superseded).
        val near = catalog.near(LngLat(6.4, 52.45))
        assertEquals("netherlands-overijssel", near.first().entry.region.id)
    }

    @Test
    fun locatorAndBannerResolveOfflineWithTheDownloadSize() {
        val locator = RegionLocator(regions)
        // The smallest non-superseded region holding the point.
        assertEquals("netherlands-overijssel", locator.at(LngLat(6.4, 52.45)).first { !it.superseded }.id)
        // The banner offers that region with its download size, with nothing installed and no network.
        val decision = RegionBanner.decide(
            MapRest(LngLat(6.4, 52.45), 11.0), navigating = false, panelOpen = false,
            locator = locator, installed = emptyList(), busy = emptySet(), dismissed = emptySet(),
        )
        val show = decision as RegionBanner.Decision.Show
        assertEquals("netherlands-overijssel", show.offer.region.id)
        assertEquals(123_000_000L, show.offer.downloadBytes)
        // Amsterdam already on the phone: no banner there.
        val amsterdam = regions.first { it.id == "amsterdam" }
        assertNull(
            RegionBanner.offer(
                MapRest(LngLat(4.9, 52.37), 11.0), false, false, RegionLocator(regions),
                installed = listOf(amsterdam), busy = emptySet(), dismissed = emptySet(),
            ),
        )
    }

    @Test
    fun liveManifestWinsOverTheBundledIndex() {
        val manifest = PackManifest.parse(
            """{"v":2,"generated":"2026-11-29T00:00:00Z","regions":[
               {"id":"paris","name":"Paris","bbox":[2.0,48.7,2.6,49.0],"center":[2.3,48.85],"version":"20261129",
                "files":{"map":{"name":"paris.pmtiles","bytes":1,"sha256":"${"a".repeat(64)}"},
                         "search":{"name":"paris-search.json","bytes":1,"sha256":"${"a".repeat(64)}"},
                         "features":{"name":"paris-features.json","bytes":1,"sha256":"${"a".repeat(64)}"},
                         "routing":{"name":"paris-valhalla.tar","bytes":1,"sha256":"${"a".repeat(64)}"}}}]}""",
        )
        // Offline (no manifest): the bundled index stands in and is marked offline.
        val offline = RegionList.of(manifest = null, bundled = regions)
        assertTrue(offline.offline)
        assertEquals(regions.map { it.id }, offline.regions.map { it.id })
        // Online (manifest loaded): it wins, not marked offline, even with a bundled index present.
        val online = RegionList.of(manifest = manifest, bundled = regions)
        assertFalse(online.offline)
        assertEquals(listOf("paris"), online.regions.map { it.id })
        // Nothing read yet: empty, not marked offline.
        assertFalse(RegionList.of(manifest = null, bundled = null).offline)
        assertTrue(RegionList.of(manifest = null, bundled = null).isEmpty)
    }
}
