package org.orbitmaps.app.routing

import android.net.TrafficStats
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.nav.NavigationEngine
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackFile
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.RegionPack
import uniffi.ferrostar.CourseOverGround
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind
import java.io.File
import java.time.Instant

/**
 * Routes Amsterdam Centraal → Schiphol with the on-device engine (valhalla-mobile's native
 * library + Ferrostar's adapter, exactly the app's code path) and checks that no byte goes
 * over the network while doing so.
 *
 * Needs the Amsterdam routing tar from a region pack (infra/scripts/package-region.sh
 * amsterdam, or the packs-latest release) pushed to the device:
 *
 *     adb push infra/data/packs/amsterdam-valhalla.tar /data/local/tmp/
 *     ./gradlew connectedDebugAndroidTest \
 *       -Pandroid.testInstrumentationRunnerArguments.orbitRoutingTar=/data/local/tmp/amsterdam-valhalla.tar
 *
 * Skipped when the argument is missing.
 */
@RunWith(AndroidJUnit4::class)
class OfflineRoutingDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.filesDir, "routing-test/amsterdam")
    private lateinit var region: InstalledRegion
    private lateinit var router: OfflineRouter

    @Before
    fun setUp() {
        val source = InstrumentationRegistry.getArguments().getString("orbitRoutingTar")
        assumeTrue("orbitRoutingTar not given", source != null)
        val src = File(source!!)
        assumeTrue("$src is not readable", src.canRead())
        dir.mkdirs()
        val tar = File(dir, "amsterdam-valhalla.tar")
        if (tar.length() != src.length()) src.copyTo(tar, overwrite = true)
        region = InstalledRegion(
            RegionPack(
                id = "amsterdam",
                name = "Amsterdam",
                bbox = listOf(4.7, 52.27, 5.1, 52.46),
                center = listOf(4.9, 52.365),
                version = "test",
                files = mapOf(PackKind.ROUTING to PackFile(tar.name, tar.length(), "0".repeat(64))),
            ),
            dir,
        )
        router = OfflineRouter(ValhallaMobileEngine)
    }

    @After
    fun tearDown() {
        if (::router.isInitialized) router.close()
    }

    private fun at(lat: Double, lon: Double, course: Int? = null) =
        UserLocation(GeographicCoordinate(lat, lon), 10.0, course?.let { CourseOverGround(it.toUShort(), 30u) }, Instant.now(), null)

    @Test
    fun centraalToSchiphol() = runBlocking {
        val provider = OfflineRouteProvider(
            router,
            { listOf(region) },
            OfflineRouteProvider.valhallaAdapter("auto", NavigationEngine.routeOptions(UnitSystem.METRIC)),
            // On the phone only: no online fallback, whatever the app's settings are.
            online = { null },
        )
        val schiphol = listOf(Waypoint(GeographicCoordinate(52.3094, 4.7621), WaypointKind.BREAK))
        val uid = Process.myUid()
        val tx0 = TrafficStats.getUidTxBytes(uid)
        val rx0 = TrafficStats.getUidRxBytes(uid)

        val t0 = System.nanoTime()
        val routes = provider.getRoutes(at(52.3791, 4.9003), schiphol)
        val coldMs = (System.nanoTime() - t0) / 1_000_000
        // A reroute from the A10 (heading south-west): same engine, no reopen.
        val t1 = System.nanoTime()
        val reroute = provider.getRoutes(at(52.3380, 4.8520, course = 230), schiphol)
        val warmMs = (System.nanoTime() - t1) / 1_000_000

        val tx = TrafficStats.getUidTxBytes(uid) - tx0
        val rx = TrafficStats.getUidRxBytes(uid) - rx0
        println("on-device: ${routes.size} routes in $coldMs ms (cold), reroute in $warmMs ms; network tx=$tx rx=$rx")

        assertTrue(routes.size in 1..3)
        assertTrue(reroute.isNotEmpty())
        assertEquals("one engine for the request and the reroute", 1, router.opened)
        val first = routes.first()
        assertTrue(first.distance in 15_000.0..30_000.0)
        assertTrue(first.steps.all { it.instruction.isNotBlank() })
        assertTrue("banners", first.steps.dropLast(1).all { it.visualInstructions.isNotEmpty() })
        assertTrue("voice", first.steps.dropLast(1).all { it.spokenInstructions.isNotEmpty() })
        assertTrue("lanes", first.steps.any { s -> s.visualInstructions.any { !it.subContent?.laneInfo.isNullOrEmpty() || !it.primaryContent.laneInfo.isNullOrEmpty() } })
        assertTrue("speed annotations", first.steps.any { !it.annotations.isNullOrEmpty() })
        if (tx != TrafficStats.UNSUPPORTED.toLong()) assertEquals("no bytes sent", 0L, tx)
        if (rx != TrafficStats.UNSUPPORTED.toLong()) assertEquals("no bytes received", 0L, rx)
    }
}
