package org.orbitmaps.app.ui.regions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.packs.PackFile
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionLocator
import org.orbitmaps.app.packs.RegionPack
import org.orbitmaps.app.packs.StorageCheck
import org.orbitmaps.app.packs.StorageVerdict

class RouteRegionsTest {
    private val sha = "b".repeat(64)
    private val mb = 1_000_000L

    private fun region(id: String, name: String, bbox: List<Double>, mapMb: Long = 100, gzipMb: Long? = null) = RegionPack(
        id = id, name = name, bbox = bbox,
        center = listOf((bbox[0] + bbox[2]) / 2, (bbox[1] + bbox[3]) / 2),
        version = "1",
        files = mapOf(
            PackKind.MAP to PackFile("$id.pmtiles", mapMb * mb, sha),
            PackKind.ROUTING to PackFile("$id-valhalla.tar", 2 * mapMb * mb, sha, gzipMb?.let { PackFile("$id-valhalla.tar.gz", it * mb, sha) }),
        ),
    )

    // A coast-to-coast trip: France, the Channel, England; plus a city pack inside France.
    private val france = region("france-nord", "Nord-Pas-de-Calais", listOf(1.5, 50.0, 4.3, 51.1), mapMb = 50, gzipMb = 40)
    private val lille = region("lille", "Lille", listOf(2.9, 50.5, 3.2, 50.75), mapMb = 10)
    private val kent = region("england-kent", "Kent", listOf(0.0, 51.05, 1.45, 51.5), mapMb = 40)
    private val london = region("england-greater-london", "Greater London", listOf(-0.51, 51.28, 0.34, 51.69), mapMb = 60)
    private val locator = RegionLocator(listOf(france, lille, kent, london))

    // Lille → Calais → (ferry, open sea) → Dover → London, as a sparse polyline.
    private val trip = listOf(
        LngLat(3.06, 50.63), LngLat(2.6, 50.8), LngLat(1.86, 50.95), // Lille to Calais
        LngLat(1.5, 51.03), LngLat(1.47, 51.04), // out to sea, no region's box
        LngLat(1.31, 51.12), LngLat(0.9, 51.25), LngLat(0.3, 51.4), LngLat(-0.12, 51.5), // Dover to London
    )

    @Test
    fun samplesAreAboutTenKilometresApartWithBothEnds() {
        val line = listOf(LngLat(0.0, 50.0), LngLat(0.0, 51.0)) // ~111 km
        val s = RouteRegions.samples(line)
        assertEquals(line.first(), s.first())
        assertEquals(line.last(), s.last())
        assertEquals(13, s.size) // start, 11 at 10 km steps, end
        for (i in 1 until s.size - 1) assertEquals(10_000.0, haversine(s[i - 1], s[i]), 50.0)
        assertEquals(listOf(LngLat(1.0, 1.0)), RouteRegions.samples(listOf(LngLat(1.0, 1.0))))
        assertTrue(RouteRegions.samples(emptyList()).isEmpty())
        // A short line is just its two ends.
        assertEquals(2, RouteRegions.samples(listOf(LngLat(4.9, 52.37), LngLat(4.91, 52.37))).size)
    }

    @Test
    fun theRouteCrossesRegionsInOrderSkippingTheSea() {
        val crossed = RouteRegions.crossed(trip, locator)
        assertEquals(listOf("lille", "france-nord", "england-kent", "england-greater-london"), crossed.map { it.id })
    }

    @Test
    fun regionsOnThePhoneAndTheirAreaAreLeftOut() {
        // Lille installed: its samples are covered, so France is still needed for the rest of the way.
        val s = RouteRegions.missing(trip, locator, installed = listOf(lille), busy = emptySet())
        assertEquals(listOf("france-nord", "england-kent", "england-greater-london"), s.regions.map { it.id })
        // Download sizes: the gzip copy where there is one, installed sizes in full.
        assertEquals((50 + 40) * mb + (40 + 80) * mb + (60 + 120) * mb, s.downloadBytes)
        assertEquals((50 + 100) * mb + (40 + 80) * mb + (60 + 120) * mb, s.installedBytes)
        assertEquals("Download 3 regions on this route · ${org.orbitmaps.app.packs.PackDownloads.formatSize(s.downloadBytes)}", s.label())

        // A country pack on the phone covers the city pack inside it too.
        val inFrance = RouteRegions.missing(trip.take(3), locator, installed = listOf(france), busy = emptySet())
        assertTrue(inFrance.isEmpty)
    }

    @Test
    fun downloadingRegionsAreCountedNotOffered() {
        val s = RouteRegions.missing(trip, locator, installed = listOf(lille, france), busy = setOf("england-kent"))
        assertEquals(listOf("england-greater-london"), s.regions.map { it.id })
        assertEquals(1, s.busy)
        assertTrue(s.label().startsWith("Download Greater London on this route · "))
        val all = RouteRegions.missing(trip, locator, installed = listOf(lille, france), busy = setOf("england-kent", "england-greater-london"))
        assertTrue(all.isEmpty)
        assertEquals(2, all.busy)
    }

    @Test
    fun nothingWithoutALineOrARegionList() {
        assertTrue(RouteRegions.missing(emptyList(), locator, emptyList(), emptySet()).isEmpty)
        assertTrue(RouteRegions.missing(trip, RegionLocator.EMPTY, emptyList(), emptySet()).isEmpty)
        // Entirely at sea.
        assertTrue(RouteRegions.missing(listOf(LngLat(-20.0, 45.0), LngLat(-21.0, 45.5)), locator, emptyList(), emptySet()).isEmpty)
    }

    @Test
    fun theStraightLineStandsInOnlyForATripCloseBy() {
        val from = LngLat(3.06, 50.63)
        assertEquals(trip, RouteRegions.lineFor(trip, from, LngLat(-0.12, 51.5)))
        assertEquals(listOf(from, LngLat(1.86, 50.95)), RouteRegions.lineFor(null, from, LngLat(1.86, 50.95)))
        // Lille to London is about 230 km: too far for a straight line to say which regions a road crosses.
        assertTrue(RouteRegions.lineFor(emptyList(), from, LngLat(-0.12, 51.5)).isEmpty())
        assertTrue(RouteRegions.lineFor(null, from, LngLat(10.0, 48.0)).isEmpty())
        assertTrue(RouteRegions.lineFor(null, null, LngLat(1.86, 50.95)).isEmpty())
        val s = RouteRegions.missing(RouteRegions.lineFor(null, from, LngLat(1.86, 50.95)), locator, emptyList(), emptySet())
        assertTrue(s.label(onRoute = false).endsWith("for this trip · ${org.orbitmaps.app.packs.PackDownloads.formatSize(s.downloadBytes)}"))
    }

    @Test
    fun aTripWithNoOfflineRouteLooksAlongALongerStraightLine() {
        // Delhi to Jaipur is about 240 km: a region between two installed ones is offered when the route could not be made.
        val delhi = LngLat(77.22, 28.63)
        val jaipur = LngLat(75.79, 26.91)
        assertTrue(RouteRegions.lineFor(null, delhi, jaipur).isEmpty())
        assertEquals(listOf(delhi, jaipur), RouteRegions.lineFor(null, delhi, jaipur, RouteRegions.STRAIGHT_LINE_MAX_NO_ROUTE_M))
        // Still not across a continent.
        assertTrue(RouteRegions.lineFor(null, delhi, LngLat(10.0, 48.0), RouteRegions.STRAIGHT_LINE_MAX_NO_ROUTE_M).isEmpty())
        // A selected route is used whatever the limit.
        assertEquals(trip, RouteRegions.lineFor(trip, delhi, jaipur, RouteRegions.STRAIGHT_LINE_MAX_NO_ROUTE_M))
    }

    @Test
    fun oneStorageCheckForAllOfThem() {
        val s = RouteRegions.missing(trip, locator, installed = listOf(lille), busy = emptySet())
        // Every installed file, the largest gzip copy once, and the usual margin.
        assertEquals(s.installedBytes + 40 * mb + StorageCheck.MARGIN_BYTES, s.requiredBytes)
        assertEquals(StorageVerdict.Enough, s.storage(null))
        assertEquals(StorageVerdict.Enough, s.storage(s.requiredBytes))
        val short = s.storage(s.requiredBytes - 1) as StorageVerdict.NotEnough
        assertEquals(1, short.shortBy)
    }

    @Test
    fun namesForTheConfirmation() {
        assertEquals("Kent", RouteRegions.names(listOf(kent)))
        assertEquals("Kent and Greater London", RouteRegions.names(listOf(kent, london)))
        assertEquals("Lille, Kent and Greater London", RouteRegions.names(listOf(lille, kent, london)))
        assertEquals("Lille, Kent and 2 more", RouteRegions.names(listOf(lille, kent, london, france), max = 2))
    }
}
