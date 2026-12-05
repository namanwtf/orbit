package org.orbitmaps.app.routing

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.routing.RoutingFixtures.region
import java.io.File
import java.nio.file.Files

class CrossRegionTest {
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("orbit-cross").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private val delhiBox = listOf(76.8, 28.3, 77.6, 28.9)
    private val rajasthanBox = listOf(69.5, 23.0, 78.3, 30.2)
    private val gujaratBox = listOf(68.1, 20.1, 74.5, 24.7)
    private val punjabBox = listOf(73.8, 29.5, 76.9, 32.5)

    private val delhi = LngLat(77.2167, 28.6315)
    private val jaipur = LngLat(75.7873, 26.9124)
    private val ahmedabad = LngLat(72.5714, 23.0225)

    /** Gateways by region id, as the packs list them. */
    private fun gates(vararg pairs: Pair<String, RegionGateways>): (InstalledRegion) -> RegionGateways {
        val m = pairs.toMap()
        return { r -> m[r.pack.id] ?: RegionGateways.UNKNOWN }
    }

    private fun g(lon: Double, lat: Double, rank: Int = 2, dir: GateDir = GateDir.BOTH, out: Double = 225.0, label: String = "NH 48") =
        Gateway(LngLat(lon, lat), rank, dir, out, label)

    private fun regions(vararg ids: String): List<InstalledRegion> = ids.map {
        when (it) {
            "delhi-ncr" -> region(root, it, delhiBox)
            "rajasthan" -> region(root, it, rajasthanBox)
            "gujarat" -> region(root, it, gujaratBox)
            "punjab" -> region(root, it, punjabBox)
            else -> error(it)
        }
    }

    @Test
    fun theBoxGapBetweenRegionsIsZeroWhenTheyOverlapAndInMetresWhenTheyDoNot() {
        assertEquals(0.0, CrossRegion.gapM(delhiBox, rajasthanBox), 0.0)
        val gap = CrossRegion.gapM(delhiBox, punjabBox)
        assertTrue(gap.toString(), gap in 60_000.0..75_000.0) // 0.6 degrees of latitude
    }

    @Test
    fun aChainOfTwoJoinsThePacksAtTheBestCrossingsByStraightLineCost() {
        val rs = regions("delhi-ncr", "rajasthan")
        val near = g(76.82, 28.31, rank = 2) // on the way to Jaipur
        val wrongWay = g(77.58, 28.89, rank = 2) // north-east of Delhi: a detour
        val plans = CrossRegion.plans(rs, delhi, jaipur, gates("delhi-ncr" to RegionGateways(true, listOf(wrongWay, near)), "rajasthan" to RegionGateways(true, emptyList())))
        val found = plans as CrossPlans.Found
        assertEquals(listOf("delhi-ncr", "rajasthan"), found.plans.first().regions.map { it.pack.id })
        assertEquals(near.at, found.plans.first().seams.single().at)
        assertTrue(found.plans.first().heuristicM < found.plans.last().heuristicM)
    }

    @Test
    fun aBigRoadBeatsASmallerOneWithAShorterStraightLine() {
        val rs = regions("delhi-ncr", "rajasthan")
        val motorway = g(76.85, 28.40, rank = 0, label = "NH 48")
        val tertiary = g(76.70, 28.50, rank = 4, label = "Village Rd")
        val gs = gates("delhi-ncr" to RegionGateways(true, listOf(tertiary, motorway)))
        val plans = (CrossRegion.plans(rs, delhi, jaipur, gs) as CrossPlans.Found).plans
        // Both are offered; the motorway is first, and the small road's cost carries its penalty.
        assertEquals(listOf("NH 48", "Village Rd"), plans.map { it.seams.single().label })
        val straight = haversine(delhi, tertiary.at) + haversine(tertiary.at, jaipur)
        assertEquals(straight + 12_000.0, plans.last().heuristicM, 1.0)
    }

    @Test
    fun crossingsOfOneRoadAreOneCandidateAndCandidatesAreSpacedApart() {
        val rs = regions("delhi-ncr", "rajasthan")
        val road = listOf(g(76.82, 28.31), g(76.8201, 28.3102), g(76.83, 28.33, label = "Other"), g(76.90, 28.36, label = "Third"))
        val plans = (CrossRegion.plans(rs, delhi, jaipur, gates("delhi-ncr" to RegionGateways(true, road))) as CrossPlans.Found).plans
        for (i in plans.indices) for (j in i + 1 until plans.size) {
            assertTrue(haversine(plans[i].seams[0].at, plans[j].seams[0].at) >= CrossRegion.SPACING_M)
        }
        assertTrue(plans.size <= CrossRegion.CROSSINGS_PER_CHAIN)
    }

    @Test
    fun oneWayRoadsCountOnlyInTheirDirectionOfTravel() {
        val rs = regions("delhi-ncr", "rajasthan")
        // Delhi's list: a road that may only be driven INTO Delhi is no way out of it.
        val into = g(76.82, 28.31, dir = GateDir.IN)
        val out = g(76.9, 28.36, dir = GateDir.OUT)
        // Rajasthan's list: out of Rajasthan is no way into it; into Rajasthan is one (seen from Rajasthan's side).
        val rajOut = g(77.0, 28.33, dir = GateDir.OUT, out = 45.0, label = "leaving Rajasthan")
        val rajIn = g(76.84, 28.32, dir = GateDir.IN, out = 45.0, label = "entering Rajasthan")
        val plans = (CrossRegion.plans(rs, delhi, jaipur, gates("delhi-ncr" to RegionGateways(true, listOf(into, out)), "rajasthan" to RegionGateways(true, listOf(rajOut, rajIn)))) as CrossPlans.Found).plans
        val labels = plans.map { it.seams.single().label }.toSet()
        assertTrue(labels.toString(), "leaving Rajasthan" !in labels)
        assertTrue(labels.toString(), "entering Rajasthan" in labels)
        assertTrue(plans.none { it.seams.single().at == into.at })
        // The direction of travel at a crossing seen from the entered region is the opposite of the way out of it.
        val entering = plans.first { it.seams.single().label == "entering Rajasthan" }.seams.single()
        assertEquals(225.0, entering.bearing, 1e-9)
        val leaving = plans.first { it.seams.single().at == out.at }.seams.single()
        assertEquals(225.0, leaving.bearing, 1e-9)
    }

    @Test
    fun aGatewayOutsideTheOtherRegionIsNotACrossing() {
        val rs = regions("delhi-ncr", "rajasthan")
        // 78.0 E is east of Delhi's box and Rajasthan's box ends at 78.3: inside; 79.0 is out of both.
        val outside = g(79.0, 28.5)
        val none = CrossRegion.plans(rs, delhi, jaipur, gates("delhi-ncr" to RegionGateways(true, listOf(outside)), "rajasthan" to RegionGateways(true, emptyList())))
        assertEquals(CrossGap.NO_CROSSING, (none as CrossPlans.None).gap)
    }

    @Test
    fun threeRegionsAreChainedAndEachSeamHasACrossing() {
        val rs = regions("delhi-ncr", "rajasthan", "gujarat")
        val ab = g(76.82, 28.31, label = "A-B")
        val bc = g(73.0, 24.6, label = "B-C")
        val gs = gates("delhi-ncr" to RegionGateways(true, listOf(ab)), "rajasthan" to RegionGateways(true, listOf(bc)), "gujarat" to RegionGateways(true, emptyList()))
        val plans = (CrossRegion.plans(rs, delhi, ahmedabad, gs) as CrossPlans.Found).plans
        // Ahmedabad is inside Rajasthan's box too (it is just south of the Gujarat line): the two-part trip is offered next to it.
        assertTrue(plans.any { it.regions.size == 2 })
        val best = plans.first { it.regions.size == 3 }
        assertEquals(listOf("delhi-ncr", "rajasthan", "gujarat"), best.regions.map { it.pack.id })
        assertEquals(listOf("A-B", "B-C"), best.seams.map { it.label })
    }

    @Test
    fun aChainNeverRepeatsARegionOrGoesPastThree() {
        val rs = regions("delhi-ncr", "rajasthan", "gujarat", "punjab")
        val starts = rs.filter { RoutingRegions.distanceOutside(it.pack.bbox, delhi) == 0.0 }
        val chains = CrossRegion.chains(rs, starts, setOf("gujarat"))
        assertTrue(chains.isNotEmpty())
        for (c in chains) {
            assertTrue(c.size in 2..CrossRegion.MAX_REGIONS)
            assertEquals(c.map { it.pack.id }.distinct(), c.map { it.pack.id })
            assertEquals("gujarat", c.last().pack.id)
        }
        // Delhi -> Rajasthan -> Gujarat, and Delhi -> Punjab is not a neighbour of Delhi.
        assertTrue(chains.any { it.map { r -> r.pack.id } == listOf("delhi-ncr", "rajasthan", "gujarat") })
        assertTrue(chains.none { "punjab" == it[1].pack.id && it[0].pack.id == "delhi-ncr" })
    }

    @Test
    fun withoutAChainOfNeighboursTheMissingRegionIsTheGap() {
        // Delhi and Gujarat installed, Rajasthan between them is not.
        val rs = regions("delhi-ncr", "gujarat")
        val none = CrossRegion.plans(rs, delhi, ahmedabad, gates()) as CrossPlans.None
        assertEquals(CrossGap.NOT_CONNECTED, none.gap)
        assertTrue(CrossRegion.message(none.gap, none.regions)!!.contains("regions between them"))
    }

    @Test
    fun anEndNoRegionHoldsIsReportedWithoutAMessage() {
        val rs = regions("delhi-ncr", "rajasthan")
        assertEquals(CrossGap.NO_END, (CrossRegion.plans(rs, delhi, LngLat(88.0, 22.0), gates()) as CrossPlans.None).gap)
        assertEquals(CrossGap.NO_START, (CrossRegion.plans(rs, LngLat(88.0, 22.0), delhi, gates()) as CrossPlans.None).gap)
        assertEquals(null, CrossRegion.message(CrossGap.NO_END, emptyList()))
    }

    @Test
    fun packsBuiltBeforeGatewaysAskForAnUpdate() {
        val rs = regions("delhi-ncr", "rajasthan")
        val none = CrossRegion.plans(rs, delhi, jaipur, gates()) as CrossPlans.None
        assertEquals(CrossGap.NEEDS_UPDATE, none.gap)
        assertEquals(setOf("delhi-ncr", "rajasthan"), none.regions.map { it.pack.id }.toSet())
        val text = CrossRegion.message(none.gap, none.regions)!!
        assertTrue(text, text.contains("update Delhi-ncr, Rajasthan in Offline regions"))
    }

    @Test
    fun aTripInsideOneRegionIsNotAcrossRegions() {
        val rs = regions("rajasthan")
        val none = CrossRegion.plans(rs, jaipur, LngLat(73.0, 26.0), gates()) as CrossPlans.None
        assertEquals(CrossGap.SAME_REGION, none.gap)
        assertEquals(null, CrossRegion.message(none.gap, none.regions))
    }

    @Test
    fun aRegionWithoutRoutingDataIsNotUsed() {
        val noRouting = region(root, "rajasthan", rajasthanBox, routing = false)
        val rs = listOf(region(root, "delhi-ncr", delhiBox), noRouting)
        assertEquals(CrossGap.NO_END, (CrossRegion.plans(rs, delhi, jaipur, gates()) as CrossPlans.None).gap)
    }

    @Test
    fun anOldRegionAndThePartThatReplacesItAreNotNeighboursOfEachOther() {
        val old = region(root, "netherlands", listOf(3.3, 50.7, 7.3, 53.6))
        val partRegion = region(root, "netherlands-utrecht", listOf(4.8, 51.9, 5.6, 52.3), name = "Utrecht")
        val part = InstalledRegion(partRegion.pack.copy(parent = "netherlands"), partRegion.dir)
        val rs = listOf(old, part)
        // A trip from the far north of the old region into Utrecht is one region's trip, not a seam between the two.
        val start = RoutingRegions.coveringAll(rs, listOf(LngLat(5.2, 52.1)))
        assertEquals(2, start.size)
        val chains = CrossRegion.chains(rs, listOf(old), setOf("netherlands-utrecht"))
        assertTrue(chains.isEmpty())
    }
}
