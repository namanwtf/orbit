package org.orbitmaps.app.routing

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.routing.RoutingFixtures.featuresWith
import org.orbitmaps.app.routing.RoutingFixtures.region
import java.io.File
import java.nio.file.Files

class GatewaysTest {
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("orbit-gateways").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun rowsBecomeGatewaysWithRoadClassDirectionAndBearing() {
        val json = featuresWith(
            listOf(76.82, 28.31, "NH 48", "primary", "out", 225),
            listOf(76.9, 28.36, "", "motorway", "in", 45),
            listOf(77.0, 28.4, "Ring", "tertiary", "both", 0),
        )
        val g = Gateways.parse(json)
        assertTrue(g.known)
        assertEquals(3, g.items.size)
        assertEquals(Gateway(LngLat(76.82, 28.31), 2, GateDir.OUT, 225.0, "NH 48"), g.items[0])
        assertEquals(0, g.items[1].roadRank)
        assertEquals(GateDir.IN, g.items[1].dir)
        assertEquals(4, g.items[2].roadRank)
        assertEquals(GateDir.BOTH, g.items[2].dir)
    }

    @Test
    fun theBearingOutIsReversedForATripGoingIn() {
        val g = Gateway(LngLat(1.0, 1.0), 2, GateDir.BOTH, 225.0, "")
        assertEquals(225.0, g.leavingBearing, 0.0)
        assertEquals(45.0, g.enteringBearing, 0.0)
        assertEquals(180.0, Gateway(LngLat(1.0, 1.0), 2, GateDir.BOTH, 0.0, "").enteringBearing, 0.0)
    }

    @Test
    fun anIndexFromBeforeTheFeatureIsUnknownNotEmpty() {
        val old = """{"v":1,"kinds":["camera","toll"],"items":[["camera",1.0,2.0,"","maxspeed=60"]]}"""
        val g = Gateways.parse(old)
        assertFalse(g.known)
        assertTrue(g.items.isEmpty())
        assertSame(RegionGateways.UNKNOWN, g)
    }

    @Test
    fun aListedKindWithNoRowsMeansNoRoadCrossesTheBoundary() {
        val g = Gateways.parse(featuresWith())
        assertTrue(g.known)
        assertTrue(g.items.isEmpty())
    }

    @Test
    fun rowsWithoutWhatTheRoutingNeedsAreSkipped() {
        val json = """{"v":1,"kinds":["gateway"],"items":[
            ["gateway",1.0,2.0,"a","hw=primary;d=out;b=10"],
            ["gateway",1.0,2.0,"b","hw=footway;d=out;b=10"],
            ["gateway",1.0,2.0,"c","hw=primary;d=sideways;b=10"],
            ["gateway",1.0,2.0,"d","hw=primary;d=out"],
            ["gateway",1.0],
            ["camera",1.0,2.0,"e","hw=primary;d=out;b=10"]
        ]}"""
        assertEquals(listOf("a"), Gateways.parse(json).items.map { it.label })
    }

    @Test
    fun aBrokenFileIsUnknown() {
        assertFalse(Gateways.parse("""{"gateway": """).known)
        assertFalse(Gateways.parse("").known)
    }

    @Test
    fun theStoreReadsAFeaturesFileOnceUntilItChanges() {
        val r = region(root, "delhi-ncr", listOf(76.8, 28.3, 77.6, 28.9), features = featuresWith(listOf(76.82, 28.31, "NH 48", "primary", "both", 225)))
        var reads = 0
        val store = GatewayStore { f -> reads++; f.readText() }
        assertEquals(1, store.of(r).items.size)
        assertEquals(1, store.of(r).items.size)
        assertEquals(1, reads)
        // The pack was updated: the file's size or time changed.
        File(r.dir, "delhi-ncr-features.json").writeText(
            featuresWith(listOf(76.82, 28.31, "NH 48", "primary", "both", 225), listOf(76.9, 28.36, "NH 52", "primary", "both", 225)),
        )
        assertEquals(2, store.of(r).items.size)
        assertEquals(2, reads)
    }

    @Test
    fun aRegionWithoutAFeaturesFileHasUnknownGateways() {
        val r = region(root, "tokyo", listOf(139.0, 35.0, 140.0, 36.0))
        assertFalse(GatewayStore().of(r).known)
    }
}
