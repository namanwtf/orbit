package org.orbitmaps.app.packs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat

/**
 * Near you with real borders: the boxes of the live region list and the
 * outlines of the bundled world-borders.json for the regions around Noida and
 * around Kerkrade (on the Dutch–German border), as the app reads them.
 */
class NearRegionsTest {
    private val sha = "a".repeat(64)

    private fun region(id: String, name: String, bbox: List<Double>, country: String, parent: String? = null, supersededBy: List<String> = emptyList()) =
        RegionPack(
            id = id, name = name, bbox = bbox,
            center = listOf((bbox[0] + bbox[2]) / 2, (bbox[1] + bbox[3]) / 2),
            version = "20261211", files = mapOf(PackKind.MAP to PackFile("$id.pmtiles", 1_000, sha)),
            country = country, parent = parent, supersededBy = supersededBy,
        )

    private val up = "india-central-zone-uttar-pradesh"
    private val delhi = "india-northern-zone-national-capital-territory-of-delhi"
    private val haryana = "india-northern-zone-haryana"
    private val uttarakhand = "india-central-zone-uttarakhand"
    private val rajasthan = "india-northern-zone-rajasthan"

    // The boxes exactly as packs.json lists them (2026-12-11).
    private val india = listOf(
        region("delhi-ncr", "Delhi NCR", listOf(76.8, 28.3, 77.6, 28.9), "IN"),
        region(up, "Uttar Pradesh", listOf(77.06, 23.85, 84.66, 30.43), "IN", "india-central-zone"),
        region(delhi, "Delhi", listOf(76.83, 28.4, 77.35, 28.89), "IN", "india-northern-zone"),
        region(haryana, "Haryana", listOf(74.44, 27.63, 77.62, 30.95), "IN", "india-northern-zone"),
        region(uttarakhand, "Uttarakhand", listOf(77.54, 28.69, 81.07, 31.48), "IN", "india-central-zone"),
        region(rajasthan, "Rajasthan", listOf(69.46, 23.04, 78.29, 30.22), "IN", "india-northern-zone"),
        region("pakistan", "Pakistan", listOf(60.82, 23.37, 77.23, 37.11), "PK"),
        // Split into its states: never offered.
        region("india-northern-zone", "Northern Zone", listOf(69.43, 23.04, 79.49, 35.74), "IN", "india", listOf(delhi, haryana, rajasthan)),
    )

    private val europe = listOf(
        region("netherlands-limburg", "Limburg", listOf(5.56, 50.74, 6.23, 51.78), "NL", "netherlands"),
        region("germany-nordrhein-westfalen-koeln-regbez", "Regierungsbezirk Köln", listOf(5.86, 50.32, 7.8, 51.26), "DE", "germany-nordrhein-westfalen"),
        region("belgium", "Belgium", listOf(2.34, 49.49, 6.42, 51.6), "BE"),
        region("germany-nordrhein-westfalen-duesseldorf-regbez", "Regierungsbezirk Düsseldorf", listOf(5.94, 51.01, 7.32, 51.91), "DE", "germany-nordrhein-westfalen"),
        region("germany-rheinland-pfalz", "Rheinland-Pfalz", listOf(6.1, 48.96, 8.52, 50.95), "DE", "germany"),
        region("netherlands-noord-brabant", "Noord-Brabant", listOf(4.18, 51.21, 6.05, 51.84), "NL", "netherlands"),
    )

    private val worldBorders: WorldBorders =
        javaClass.getResourceAsStream("/packs/near-borders.json")!!.reader(Charsets.UTF_8).use { WorldBorders.parse(it) }
    private val borders = WorldRegionBorders(worldBorders)

    // Delhi NCR is on the phone (the owner's case): the browser leaves it out of Near you.
    private val onPhone = setOf("delhi-ncr")
    private val catalog = RegionCatalog.of(india + europe)

    private fun near(p: LngLat, limit: Int = RegionCatalog.NEAR_LIMIT) =
        catalog.near(p, among = { it.region.id !in onPhone }, limit = limit, borders = borders)

    @Test
    fun eastNoidaListsUttarPradeshThenDelhiAndHaryana() {
        val p = LngLat(77.50, 28.62)
        val near = near(p)
        assertEquals(listOf(up, delhi, haryana), near.map { it.entry.region.id })
        assertTrue(near[0].here)
        assertTrue(near.drop(1).none { it.here })
        assertEquals(15_200.0, near[1].distanceM, 1_500.0)
        assertEquals(16_200.0, near[2].distanceM, 1_500.0)
        // The boxes that misled the old list: Uttarakhand's corner is 9 km away, Pakistan's box 26 km,
        // Rajasthan's box holds the point; their borders are 111, 383 and 72 km away.
        assertTrue(RegionSuggest.distanceToBox(catalog[uttarakhand]!!.region, p) < 10_000.0)
        assertTrue(RegionSuggest.distanceToBox(catalog["pakistan"]!!.region, p) < 30_000.0)
        assertEquals(0.0, RegionSuggest.distanceToBox(catalog[rajasthan]!!.region, p), 0.0)
        assertEquals(111_000.0, borders.distanceM(uttarakhand, p)!!, 5_000.0)
        assertEquals(72_000.0, borders.distanceM(rajasthan, p)!!, 5_000.0)
        assertTrue(borders.distanceM("pakistan", p)!! > 350_000.0)
    }

    @Test
    fun mayurViharIsInDelhiWithUttarPradeshNextDoor() {
        val near = near(LngLat(77.30, 28.61))
        assertEquals(listOf(delhi, up, haryana), near.map { it.entry.region.id })
        assertEquals(listOf(true, false, false), near.map { it.here })
        assertTrue(near[1].distanceM < 2_000.0)
        assertEquals(9_200.0, near[2].distanceM, 1_500.0)
    }

    @Test
    fun noidaSector18() {
        val near = near(LngLat(77.32, 28.57))
        assertEquals(listOf(up, delhi, haryana), near.map { it.entry.region.id })
        assertTrue(near[0].here)
        assertTrue(near[1].distanceM < near[2].distanceM)
        assertTrue(near[2].distanceM < 10_000.0)
    }

    @Test
    fun kerkradeOnTheDutchGermanBorder() {
        val p = LngLat(6.06, 50.87)
        val near = near(p)
        assertEquals(
            listOf("netherlands-limburg", "germany-nordrhein-westfalen-koeln-regbez", "belgium", "germany-nordrhein-westfalen-duesseldorf-regbez"),
            near.map { it.entry.region.id },
        )
        assertTrue(near[0].here)
        assertTrue(near[1].distanceM < 3_000.0)
        // Belgium's box holds Kerkrade, but its border is some 13 km away; Rheinland-Pfalz's box is 3 km away, its border 58 km.
        assertEquals(13_000.0, near[2].distanceM, 2_000.0)
        assertTrue(RegionSuggest.distanceToBox(catalog["germany-rheinland-pfalz"]!!.region, p) < 5_000.0)
        assertFalse(near.any { it.entry.region.id == "germany-rheinland-pfalz" })
    }

    @Test
    fun aGroupRegionComesAfterTheRegionsInIt() {
        // A zone not (yet) split in the list: it holds Noida by its box, but goes after its own states.
        val zone = region("india-northern-zone", "Northern Zone", listOf(69.43, 23.04, 79.49, 35.74), "IN", "india")
        val withZone = RegionCatalog.of(india.filter { it.id != zone.id } + zone)
        val p = LngLat(77.50, 28.62)
        val near = withZone.near(p, among = { it.region.id !in onPhone }, borders = borders)
        assertEquals(listOf(up, delhi, haryana, "india-northern-zone"), near.map { it.entry.region.id })
        // It only takes a row the neighbours leave.
        val three = withZone.near(p, among = { it.region.id !in onPhone }, limit = 3, borders = borders)
        assertEquals(listOf(up, delhi, haryana), three.map { it.entry.region.id })
        // Without its states in the list it is the next best thing and keeps its place.
        val alone = withZone.near(p, among = { it.region.id !in onPhone + delhi + haryana }, borders = borders)
        assertEquals(listOf(up, "india-northern-zone"), alone.map { it.entry.region.id })
    }

    @Test
    fun delhiNcrIsHereWhenItIsNotOnThePhone() {
        // A hand-made region with no outline in the borders file: its box decides.
        val near = catalog.near(LngLat(77.50, 28.62), borders = borders)
        assertEquals(listOf("delhi-ncr", up, delhi, haryana), near.map { it.entry.region.id })
        assertEquals(listOf(true, true, false, false), near.map { it.here })
    }

    @Test
    fun ringBordersMeasureToTheOutline() {
        // An open ring (the last point is not repeated): the closing edge counts.
        val square = RingBorders(mapOf("sq" to listOf(listOf(LngLat(0.0, 0.0), LngLat(1.0, 0.0), LngLat(1.0, 1.0), LngLat(0.0, 1.0)))))
        assertEquals(0.0, square.distanceM("sq", LngLat(0.5, 0.5))!!, 0.0)
        assertEquals(0.5 * 111_320.0, square.distanceM("sq", LngLat(-0.5, 0.5))!!, 100.0)
        assertEquals(0.5 * 111_320.0, square.distanceM("sq", LngLat(1.5, 0.5))!!, 100.0)
        assertEquals(null, square.distanceM("other", LngLat(0.5, 0.5)))
        // A border source that cannot measure falls back to the box (0 inside it), as before.
        assertEquals(null, RegionBorders { _, _ -> false }.distanceM("sq", LngLat(0.5, 0.5)))
    }
}
