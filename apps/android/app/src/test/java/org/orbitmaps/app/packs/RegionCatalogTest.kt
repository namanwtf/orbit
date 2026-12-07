package org.orbitmaps.app.packs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import java.io.File

class RegionCatalogTest {
    private val sha = "a".repeat(64)

    private fun region(
        id: String,
        name: String,
        bbox: List<Double>,
        country: String? = null,
        continent: String? = null,
        parent: String? = null,
        path: List<String> = emptyList(),
        countries: List<String> = emptyList(),
    ) = RegionPack(
        id = id, name = name, bbox = bbox,
        center = listOf((bbox[0] + bbox[2]) / 2, (bbox[1] + bbox[3]) / 2),
        version = "20261201", files = mapOf(PackKind.MAP to PackFile("$id.pmtiles", 1_000, sha)),
        country = country, continent = continent, parent = parent, path = path, countries = countries,
    )

    // Hand-written city profiles (no continent, Tokyo without a country) next to world-catalog regions.
    private val amsterdam = region("amsterdam", "Amsterdam", listOf(4.7, 52.27, 5.1, 52.46), "NL")
    private val netherlands = region("netherlands", "Netherlands", listOf(3.3, 50.7, 7.3, 53.6), "NL", "europe")
    private val bayern = region("germany-bayern", "Bayern", listOf(8.9, 47.2, 13.9, 50.6), "DE", "europe", "germany", listOf("Germany"))
    private val oberbayern = region(
        "germany-bayern-oberbayern", "Oberbayern", listOf(10.7, 47.3, 13.1, 49.1), "DE", "europe", "germany-bayern", listOf("Germany", "Bayern"),
    )
    private val berlin = region("germany-berlin", "Berlin", listOf(13.08, 52.33, 13.77, 52.68), "DE", "europe", "germany", listOf("Germany"))
    private val delhi = region("delhi-ncr", "Delhi NCR", listOf(76.8, 28.2, 77.6, 28.9), "IN")
    private val tokyo = region("tokyo", "Tokyo", listOf(139.4, 35.5, 140.0, 35.9))
    private val saoPaulo = region("sao-paulo", "São Paulo", listOf(-47.2, -24.0, -46.2, -23.3), "BR")
    private val guangdong = region("china-guangdong", "Guangdong", listOf(109.6, 20.2, 117.3, 25.5), "CN", "asia", "china", listOf("China"))
    private val malaysia = region("malaysia-singapore-brunei", "Malaysia, Singapore and Brunei", listOf(99.6, 0.8, 119.3, 7.4), countries = listOf("MY", "SG", "BN"), continent = "asia")
    private val all = listOf(amsterdam, netherlands, bayern, oberbayern, berlin, delhi, tokyo, saoPaulo, guangdong, malaysia)
    private val catalog = RegionCatalog.of(all)

    @Test
    fun theContinentComesFromTheManifestOrElseTheCountry() {
        assertEquals("europe", catalog["amsterdam"]!!.continent)
        assertEquals("asia", catalog["delhi-ncr"]!!.continent)
        // No country in the manifest: the box table gives JP, the table gives Asia.
        assertEquals("JP", catalog["tokyo"]!!.country)
        assertEquals("asia", catalog["tokyo"]!!.continent)
        assertEquals("south-america", catalog["sao-paulo"]!!.continent)
        assertEquals("Australia and Oceania", Continents.name("australia-oceania"))
        assertEquals("Middle Earth", Continents.name("middle-earth"))
        assertNull(Continents.of("ZZ"))
        assertEquals("europe", Continents.of("ru"))
    }

    @Test
    fun everyCountryCodeOfTheBuiltInTableIsAValidIsoCode() {
        val iso = java.util.Locale.getISOCountries().toSet()
        val missing = listOf("US", "MX", "CA", "BR", "IN", "CN", "JP", "NL", "KE", "AU", "NZ", "ZA", "EG", "RU", "TR")
            .filter { Continents.of(it) == null }
        assertTrue("no continent for $missing", missing.isEmpty())
        val known = iso.filter { Continents.of(it) != null }
        // Nearly every country the platform knows has a continent.
        assertTrue("${iso.size - known.size} without a continent", known.size >= iso.size - 5)
    }

    @Test
    fun treeGroupsByContinentThenCountry() {
        val rows = catalog.tree { true }
        val continents = rows.filterIsInstance<BrowseRow.Continent>()
        // Alphabetical by name: Asia, Europe, South America.
        assertEquals(listOf("asia", "europe", "south-america"), continents.map { it.slug })
        val europe = continents.single { it.slug == "europe" }
        assertEquals(5, europe.regions)
        assertEquals(2, europe.countries)
        // Germany has three regions: a group, its regions inside it, Bayern before its Oberbayern.
        val germany = rows.filterIsInstance<BrowseRow.Country>().single { it.name == "Germany" }
        assertEquals(3, germany.regions)
        val afterGermany = rows.dropWhile { it != germany }.drop(1).take(3).map { (it as BrowseRow.Region).entry.region.id }
        assertEquals(listOf("germany-bayern", "germany-bayern-oberbayern", "germany-berlin"), afterGermany)
        assertTrue(rows.filterIsInstance<BrowseRow.Region>().filter { it.entry.country == "DE" }.all { it.nested })
        assertEquals("Bayern", catalog["germany-bayern-oberbayern"]!!.within)
        assertEquals("Bayern · Germany", catalog["germany-bayern-oberbayern"]!!.where)
        // A country with one region is not a group: Delhi NCR sits right under Asia, with its country.
        assertTrue(rows.none { it is BrowseRow.Country && it.name == "India" })
        val delhiRow = rows.filterIsInstance<BrowseRow.Region>().single { it.entry.region.id == "delhi-ncr" }
        assertFalse(delhiRow.nested)
        assertEquals("India", delhiRow.entry.where)
        // A region named after its country does not repeat it.
        assertEquals("", catalog["netherlands"]!!.where)
        // Keys are unique (LazyColumn keys).
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
    }

    @Test
    fun closedGroupsLeaveTheirRowsOut() {
        val closed = catalog.tree { false }
        assertTrue(closed.all { it is BrowseRow.Continent && !it.open })
        // Europe open, its countries closed: Germany and the Netherlands (Amsterdam and the country) as groups.
        val europeOnly = catalog.tree { it == "c:europe" }
        val countries = europeOnly.filterIsInstance<BrowseRow.Country>()
        assertEquals(listOf("Germany", "Netherlands"), countries.map { it.name })
        assertTrue(countries.none { it.open })
        assertTrue(europeOnly.none { it is BrowseRow.Region })
        assertEquals(listOf("c:asia", "c:europe", "g:cc:DE", "g:cc:NL", "c:south-america"), europeOnly.map { it.key })
    }

    @Test
    fun aRegionSpanningCountriesIsListedUnderItsFirstCountry() {
        val e = catalog["malaysia-singapore-brunei"]!!
        assertEquals("asia", e.continent)
        assertEquals("MY", e.country)
        assertEquals("Malaysia", e.groupName)
        // Each of its countries finds it.
        assertEquals(listOf("malaysia-singapore-brunei"), catalog.search("singapore").map { it.region.id })
        assertEquals(listOf("malaysia-singapore-brunei"), catalog.search("brunei").map { it.region.id })
    }

    @Test
    fun searchIsAccentAndCaseInsensitive() {
        assertEquals(listOf("sao-paulo"), catalog.search("sao").map { it.region.id })
        assertEquals(listOf("sao-paulo"), catalog.search("SÃO PAU").map { it.region.id })
        assertEquals(listOf("sao-paulo"), catalog.search("  São  ").map { it.region.id })
        assertEquals("munchen", RegionSearch.fold("München"))
        assertEquals("lodz", RegionSearch.fold("Łódź"))
        assertEquals("strasse", RegionSearch.fold("Straße"))
        assertTrue(catalog.search("").isEmpty())
        assertTrue(catalog.search("  -  ").isEmpty())
        assertTrue(catalog.search("atlantis").isEmpty())
    }

    @Test
    fun searchFindsRegionsThroughTheirCountryAndRanksNamesFirst() {
        // "germany" lists Germany's regions (via the group path and the country name).
        assertEquals(setOf("germany-bayern", "germany-bayern-oberbayern", "germany-berlin"), catalog.search("germany").map { it.region.id }.toSet())
        // "bayern" finds Bayern (name) before Oberbayern (whose path has Bayern; its name only contains it).
        assertEquals(listOf("germany-bayern", "germany-bayern-oberbayern"), catalog.search("bayern").map { it.region.id })
        // Every word must start a word: "ncr" finds Delhi NCR, "elhi" does not.
        assertEquals(listOf("delhi-ncr"), catalog.search("ncr").map { it.region.id })
        assertTrue(catalog.search("elhi").isEmpty())
        // Country names and codes, continents.
        assertEquals(listOf("amsterdam", "netherlands"), catalog.search("netherlands").map { it.region.id }.sorted())
        assertEquals(listOf("netherlands"), catalog.search("nether").map { it.region.id }.take(1))
        assertTrue(catalog.search("asia").map { it.region.id }.containsAll(listOf("delhi-ncr", "tokyo", "china-guangdong")))
        assertEquals(listOf("china-guangdong"), catalog.search("china guang").map { it.region.id })
        // Japan through the offline country table, though the manifest names no country for Tokyo.
        assertEquals(listOf("tokyo"), catalog.search("japan").map { it.region.id })
        // Filtered: regions on the phone are left out of the results.
        assertTrue(catalog.search("amsterdam") { it.region.id != "amsterdam" }.isEmpty())
    }

    @Test
    fun nearYouIsComputedFromTheBoxesSmallestFirst() {
        val centraal = LngLat(4.90096, 52.37743)
        assertEquals(listOf("amsterdam", "netherlands"), catalog.near(centraal).map { it.entry.region.id })
        assertTrue(catalog.near(centraal).all { it.here })
        // Leaving out what is on the phone.
        assertEquals(listOf("netherlands"), catalog.near(centraal, among = { it.region.id != "amsterdam" }).map { it.entry.region.id })
        // Shenzhen: inside the Guangdong province pack.
        val shenzhen = catalog.near(LngLat(114.06, 22.54))
        assertEquals(listOf("china-guangdong"), shenzhen.map { it.entry.region.id })
        // Munich: Oberbayern before Bayern.
        assertEquals(listOf("germany-bayern-oberbayern", "germany-bayern"), catalog.near(LngLat(11.58, 48.14)).map { it.entry.region.id })
        // Just outside a box but within 50 km: offered as nearby, not "you are here".
        val outside = catalog.near(LngLat(76.6, 28.6)).single()
        assertEquals("delhi-ncr", outside.entry.region.id)
        assertFalse(outside.here)
        assertTrue(outside.distanceM in 10_000.0..50_000.0)
        // Far from everything.
        assertTrue(catalog.near(LngLat(-150.0, -60.0)).isEmpty())
    }

    // Three state boxes that all overlap at Noida (approximate real extents), as the world list has them.
    private val states = RegionCatalog.of(
        listOf(
            region("india-haryana", "Haryana", listOf(74.45, 27.65, 77.6, 30.95), "IN"),
            region("india-uttar-pradesh", "Uttar Pradesh", listOf(77.05, 23.85, 84.65, 30.45), "IN"),
            region("india-rajasthan", "Rajasthan", listOf(69.45, 23.05, 78.3, 30.2), "IN"),
        ),
    )
    private val noida = LngLat(77.39, 28.53)

    @Test
    fun overlappingStateBoxesGiveOneYouAreHere() {
        val near = states.near(noida)
        assertEquals(3, near.size)
        assertEquals(1, near.count { it.here })
        // The smallest box is the best guess without borders; the others are listed as nearby.
        assertEquals("india-haryana", near.first().entry.region.id)
        assertTrue(near.first().here)
    }

    @Test
    fun bordersDecideWhichStateYouAreIn() {
        // Uttar Pradesh holds Noida; Haryana's and Rajasthan's borders leave it out.
        val borders = RegionBorders { id, _ -> id == "india-uttar-pradesh" }
        val near = states.near(noida, borders = borders)
        assertEquals(listOf("india-uttar-pradesh"), near.filter { it.here }.map { it.entry.region.id })
        assertEquals("india-uttar-pradesh", near.first().entry.region.id)
        assertEquals(setOf("india-haryana", "india-rajasthan"), near.drop(1).map { it.entry.region.id }.toSet())
        assertTrue(near.drop(1).none { it.here })
        // A border the list does not know (null) falls back to the box; a city inside its state is here too.
        val city = RegionCatalog.of(states.entries.map { it.region } + region("noida", "Noida", listOf(77.3, 28.4, 77.5, 28.65), "IN"))
        val partial = RegionBorders { id, _ -> if (id == "noida") null else id == "india-uttar-pradesh" }
        assertEquals(listOf("noida", "india-uttar-pradesh"), city.near(noida, borders = partial).filter { it.here }.map { it.entry.region.id })
    }

    @Test
    fun nearYouIsCappedForAWorldList() {
        val nested = (1..20).map { i -> region("box-$i", "Box $i", listOf(4.9 - i * 0.1, 52.37 - i * 0.1, 4.91 + i * 0.1, 52.38 + i * 0.1), "NL") }
        val near = RegionCatalog.of(nested).near(LngLat(4.905, 52.375))
        assertEquals(RegionCatalog.NEAR_LIMIT, near.size)
        assertEquals((1..RegionCatalog.NEAR_LIMIT).map { "box-$it" }, near.map { it.entry.region.id })
    }

    @Test
    fun browseOpensEverythingForAShortListAndNothingForAWorldList() {
        val short = RegionBrowse.build(catalog, hidden = emptySet(), query = "", position = null, toggled = emptySet())
        assertTrue(short.rows.filterIsInstance<BrowseRow.Continent>().all { it.open })
        assertTrue(short.rows.filterIsInstance<BrowseRow.Country>().all { it.open })
        assertEquals(all.size, short.rows.count { it is BrowseRow.Region })
        // The user closes Europe: its rows go; opening it again brings them back.
        val closedEurope = RegionBrowse.build(catalog, emptySet(), "", null, RegionBrowse.toggle(emptySet(), "c:europe"))
        assertEquals(all.size - 5, closedEurope.rows.count { it is BrowseRow.Region })
        assertEquals(emptySet<String>(), RegionBrowse.toggle(setOf("c:europe"), "c:europe"))

        val world = RegionCatalog.of((1..1_200).map { i -> region("r-$i", "Region $i", listOf(4.0, 52.0, 5.0, 53.0), "NL") } + all)
        val started = System.nanoTime()
        val closed = RegionBrowse.build(world, emptySet(), "", LngLat(4.90096, 52.37743), emptySet())
        val searched = RegionBrowse.build(world, emptySet(), "region 11", null, emptySet())
        val ms = (System.nanoTime() - started) / 1e6
        assertTrue(closed.rows.all { it is BrowseRow.Continent && !it.open })
        assertEquals(RegionCatalog.NEAR_LIMIT, closed.near.size)
        assertEquals("amsterdam", closed.near.first().entry.region.id)
        assertTrue(searched.searching)
        assertEquals("r-11", searched.results.first().region.id)
        assertTrue(searched.results.all { it.region.name.startsWith("Region 11") })
        assertEquals(111, searched.results.size) // 11, 110..119, 1100..1199
        assertTrue("took $ms ms", ms < 2_000)
        // Opening Europe and the Netherlands lists the 1 200 regions there.
        val open = RegionBrowse.build(world, emptySet(), "", null, setOf("c:europe", "g:cc:NL"))
        assertEquals(1_202, open.rows.count { it is BrowseRow.Region && it.entry.country == "NL" })
        assertEquals(open.rows.size, open.visibleKeys().toSet().size)
    }

    @Test
    fun aShortListNeverShowsANearYouRegionTwice() {
        // In Amsterdam: Amsterdam and the Netherlands are Near you, so All regions does not list them again.
        val m = RegionBrowse.build(catalog, hidden = emptySet(), query = "", position = LngLat(4.90096, 52.37743), toggled = emptySet())
        val near = m.near.map { it.entry.region.id }.toSet()
        assertTrue(near.containsAll(listOf("amsterdam", "netherlands")))
        val listed = m.rows.filterIsInstance<BrowseRow.Region>().map { it.entry.region.id }
        assertTrue(listed.toString(), listed.none { it in near })
        // Every region still appears exactly once on the screen.
        assertEquals(all.map { it.id }.toSet(), near + listed)
        assertEquals(all.size, near.size + listed.size)
        assertEquals(m.visibleKeys().size, m.visibleKeys().toSet().size)

        // One region in the list, and you are in it: Near you holds it and All regions is empty (not shown).
        val one = RegionBrowse.build(RegionCatalog.of(listOf(amsterdam)), emptySet(), "", LngLat(4.90096, 52.37743), emptySet())
        assertEquals(listOf("amsterdam"), one.near.map { it.entry.region.id })
        assertTrue(one.rows.isEmpty())
        // Without a position nothing is Near you, so the list is complete.
        val nowhere = RegionBrowse.build(RegionCatalog.of(listOf(amsterdam)), emptySet(), "", null, emptySet())
        assertEquals(listOf("amsterdam"), nowhere.rows.filterIsInstance<BrowseRow.Region>().map { it.entry.region.id })
    }

    @Test
    fun aLongListKeepsTheOpenedCountryComplete() {
        // A world list starts closed; a country the user opens lists all its regions, Near you or not.
        val world = RegionCatalog.of((1..40).map { i -> region("r-$i", "Region $i", listOf(10.0, 10.0, 11.0, 11.0), "NL") } + all)
        val open = RegionBrowse.build(world, emptySet(), "", LngLat(4.90096, 52.37743), setOf("c:europe", "g:cc:NL"))
        assertTrue(open.near.any { it.entry.region.id == "amsterdam" })
        assertTrue(open.rows.any { it is BrowseRow.Region && it.entry.region.id == "amsterdam" })
    }

    @Test
    fun browseLeavesOutRegionsOnThePhoneAndSearchesInsteadOfGrouping() {
        val m = RegionBrowse.build(catalog, hidden = setOf("amsterdam"), query = "", position = LngLat(4.90096, 52.37743), toggled = emptySet())
        assertEquals(listOf("netherlands"), m.near.map { it.entry.region.id })
        assertTrue(m.rows.none { it is BrowseRow.Region && it.entry.region.id == "amsterdam" })
        // The Netherlands is Near you, so this short list does not repeat it under All regions.
        assertTrue(m.rows.none { it is BrowseRow.Region && it.entry.region.id == "netherlands" })
        val s = RegionBrowse.build(catalog, hidden = setOf("amsterdam"), query = "amst", position = LngLat(4.90096, 52.37743), toggled = emptySet())
        assertTrue(s.searching)
        assertTrue(s.near.isEmpty() && s.rows.isEmpty() && s.results.isEmpty())
    }

    @Test
    fun updateAllListsInstalledRegionsWithChangedFiles() {
        val dir = File("unused")
        val installed = listOf(amsterdam, delhi, tokyo, saoPaulo).map { InstalledRegion(it, dir) }
        val remote = listOf(amsterdam, delhi, tokyo).associateBy { it.id } // São Paulo is no longer listed
        val file = PackFile("x.pmtiles", 10, sha)
        fun need(bytes: Long) = SpaceNeed(mapOf(PackKind.MAP to file), bytes, bytes, bytes)
        val needs = mapOf(
            "amsterdam" to need(5_000_000),
            "delhi-ncr" to SpaceNeed(emptyMap(), 0, 0, 0), // up to date
            "tokyo" to need(7_000_000),
            "sao-paulo" to need(1),
        )
        val u = UpdateSummary.of(installed, remote, needs, busy = emptySet())
        assertEquals(listOf("amsterdam", "tokyo"), u.regions.map { it.id })
        assertEquals(12_000_000, u.downloadBytes)
        // A region already downloading is not queued twice.
        assertEquals(listOf("amsterdam"), UpdateSummary.of(installed, remote, needs, busy = setOf("tokyo")).regions.map { it.id })
        assertTrue(UpdateSummary.of(installed, remote, emptyMap(), emptySet()).isEmpty)
        // Offline with only the built-in list: no update is offered, whatever the sizes say.
        assertTrue(UpdateSummary.of(installed, remote, UpdateSummary.updateNeeds(needs, builtInList = true), emptySet()).isEmpty)
        assertEquals(needs, UpdateSummary.updateNeeds(needs, builtInList = false))
    }
}
