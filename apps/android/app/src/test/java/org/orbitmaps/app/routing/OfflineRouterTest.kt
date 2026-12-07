package org.orbitmaps.app.routing

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.routing.RoutingFixtures.AMSTERDAM_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.CENTRAAL
import org.orbitmaps.app.routing.RoutingFixtures.CONNAUGHT_PLACE
import org.orbitmaps.app.routing.RoutingFixtures.DELHI_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.NETHERLANDS_BBOX
import org.orbitmaps.app.routing.RoutingFixtures.SCHIPHOL
import org.orbitmaps.app.routing.RoutingFixtures.UTRECHT
import org.orbitmaps.app.routing.RoutingFixtures.region
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class OfflineRouterTest {
    private lateinit var root: File

    /** Records what the router does with engines. */
    private inner class FakeEngine(val config: File) : RouteEngine {
        var closed = false
        val requests = mutableListOf<String>()
        override fun route(requestJson: String): String {
            check(!closed) { "closed" }
            requests += requestJson
            return """{"code":"Ok","routes":[]}"""
        }

        override fun close() {
            closed = true
        }
    }

    private val engines = mutableListOf<FakeEngine>()
    private val factory = RouteEngineFactory { config -> FakeEngine(config).also { engines += it } }

    @Before
    fun setUp() {
        root = Files.createTempDirectory("orbit-router").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun opensOneEngineAndReusesItForReroutes() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val router = OfflineRouter(factory)
        router.route(ams, "a")
        router.route(ams, "b")
        assertEquals(1, router.opened)
        assertEquals(listOf("a", "b"), engines.single().requests)
        // The engine reads the config written next to the region's tar.
        val config = engines.single().config
        assertEquals(File(ams.dir, ValhallaConfigWriter.FILE_NAME), config)
        assertTrue(config.readText().contains(ams.file(PackKind.ROUTING)!!.absolutePath))
    }

    @Test
    fun switchesEnginesBetweenRegionsAndClosesTheOldOne() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val delhi = region(root, "delhi-ncr", DELHI_BBOX)
        val router = OfflineRouter(factory)
        router.route(ams, "a")
        router.route(delhi, "d")
        assertEquals(2, engines.size)
        assertTrue("one engine (and its mapped tar) at a time", engines[0].closed)
        assertEquals(listOf("d"), engines[1].requests)
    }

    @Test
    fun reopensWhenThePackUpdateReplacedTheTar() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val router = OfflineRouter(factory)
        router.route(ams, "a")
        ams.file(PackKind.ROUTING)!!.writeBytes(ByteArray(1024))
        router.route(ams, "b")
        assertEquals(2, router.opened)
        assertTrue(engines[0].closed)
    }

    @Test
    fun releaseClosesOnlyThatRegion() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val router = OfflineRouter(factory, closer = { it.run() })
        router.route(ams, "a")
        router.release("delhi-ncr")
        assertTrue(!engines[0].closed)
        router.release("amsterdam")
        assertTrue(engines[0].closed)
        router.route(ams, "b")
        assertEquals(2, router.opened)
        router.close()
        assertTrue(engines[1].closed)
    }

    @Test
    fun closeReturnsAtOnceAndClosesAfterTheRequestInFlight() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val inRoute = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val slow = object : RouteEngine {
            override fun route(requestJson: String): String {
                inRoute.countDown()
                check(finish.await(10, TimeUnit.SECONDS))
                return "{}"
            }

            override fun close() = closed.countDown()
        }
        val router = OfflineRouter({ slow })
        val request = thread { router.route(ams, "long") }
        assertTrue(inRoute.await(5, TimeUnit.SECONDS))
        // The request holds the routing lock; close() must not wait for it (it runs on the main thread).
        val t0 = System.nanoTime()
        router.close()
        assertTrue("close() blocked", (System.nanoTime() - t0) / 1e6 < 200)
        assertFalse("closed under a running request", closed.await(100, TimeUnit.MILLISECONDS))
        finish.countDown()
        request.join(5_000)
        assertTrue("closed once the request finished", closed.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun closeLeavesAnEngineOpenedAfterItAlone() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val pending = mutableListOf<Runnable>()
        val router = OfflineRouter(factory, closer = { pending += it })
        router.route(ams, "a")
        router.close()
        // The close has not run yet when the pack is updated and a new request opens a new engine...
        ams.file(PackKind.ROUTING)!!.writeBytes(ByteArray(1024))
        router.route(ams, "b")
        assertTrue(engines[0].closed)
        pending.forEach { it.run() }
        // ...which the late close leaves open: the router is still usable after close().
        assertFalse(engines[1].closed)
        router.route(ams, "c")
        assertEquals(listOf("b", "c"), engines[1].requests)
        router.close()
        pending.drop(1).forEach { it.run() }
        assertTrue(engines[1].closed)
    }

    @Test
    fun aRegionWithoutRoutingDataIsAClearError() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX, routing = false, name = "Amsterdam")
        try {
            OfflineRouter(factory).route(ams, "a")
            fail("expected an error")
        } catch (e: OfflineRoutingException) {
            assertTrue(e.message!!.startsWith("Amsterdam has no offline routing data"))
        }
        assertTrue(engines.isEmpty())
    }

    @Test
    fun aNativeLibraryThatCannotLoadIsReportedNotThrown() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val router = OfflineRouter({ throw UnsatisfiedLinkError("dlopen failed: libvalhalla-wrapper.so") })
        try {
            router.route(ams, "a")
            fail("expected an error")
        } catch (e: OfflineRoutingException) {
            assertTrue(e.message!!.contains("could not start"))
            assertTrue(e.cause is UnsatisfiedLinkError)
        }
    }

    @Test
    fun picksTheSmallestRegionHoldingEveryPoint() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val nl = region(root, "netherlands", NETHERLANDS_BBOX)
        val delhi = region(root, "delhi-ncr", DELHI_BBOX)
        val all = listOf(nl, delhi, ams)
        assertSame(ams, RoutingRegions.covering(all, listOf(CENTRAAL, SCHIPHOL)))
        assertSame("Utrecht is outside the Amsterdam box", nl, RoutingRegions.covering(all, listOf(CENTRAAL, UTRECHT)))
        assertSame(delhi, RoutingRegions.covering(all, listOf(CONNAUGHT_PLACE, CONNAUGHT_PLACE)))
        assertNull("no pack holds both ends", RoutingRegions.covering(all, listOf(CENTRAAL, CONNAUGHT_PLACE)))
    }

    @Test
    fun choosesARegionForStartsJustOutsideAndForTripsBetweenRegions() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val utrecht = region(root, "utrecht", listOf(4.95, 51.95, 5.3, 52.25))
        val delhi = region(root, "delhi-ncr", DELHI_BBOX)
        val noRouting = region(root, "haarlem", listOf(4.5, 52.3, 4.7, 52.45), routing = false)
        val all = listOf(delhi, utrecht, ams, noRouting)

        // Inside: the exact region.
        assertEquals(RegionChoice(ams, exact = true), RoutingRegions.choose(all, listOf(CENTRAAL, SCHIPHOL)))
        // A reroute from 1 km west of the box (a ring road, GPS drift): still Amsterdam.
        val justOutside = LngLat(4.6853, 52.35)
        assertEquals(1_000.0, RoutingRegions.distanceOutside(AMSTERDAM_BBOX, justOutside), 30.0)
        assertEquals(RegionChoice(ams, exact = false), RoutingRegions.choose(all, listOf(justOutside, SCHIPHOL)))
        // 5 km out, in a region without routing data: an honest "not covered".
        val farOutside = LngLat(4.627, 52.35)
        assertNull(RoutingRegions.choose(all, listOf(farOutside, SCHIPHOL)))
        // From Amsterdam to Utrecht, two installed regions: the destination's.
        assertEquals(RegionChoice(utrecht, exact = false), RoutingRegions.choose(all, listOf(CENTRAAL, UTRECHT)))
        // From Utrecht back to Amsterdam: Amsterdam's.
        assertEquals(RegionChoice(ams, exact = false), RoutingRegions.choose(all, listOf(UTRECHT, CENTRAAL)))
        // A destination just outside Utrecht's box, starting in Amsterdam: the nearest to the destination.
        val southOfUtrecht = LngLat(5.12, 51.94)
        assertEquals(RegionChoice(utrecht, exact = false), RoutingRegions.choose(all, listOf(CENTRAAL, southOfUtrecht)))
        // A destination far from every region: not covered, whatever the start.
        assertNull(RoutingRegions.choose(all, listOf(CENTRAAL, LngLat(2.35, 48.86))))
        assertNull(RoutingRegions.choose(emptyList(), listOf(CENTRAAL, SCHIPHOL)))
        assertNull(RoutingRegions.choose(all, emptyList()))
    }

    @Test
    fun everyRegionHoldingThePointsIsACandidateWithAReplacedOneLast() {
        val nl = region(root, "netherlands", NETHERLANDS_BBOX)
        val part = region(root, "netherlands-noord-holland", AMSTERDAM_BBOX).let { it.copy(pack = it.pack.copy(parent = "netherlands")) }
        val benelux = region(root, "benelux", listOf(2.5, 49.4, 7.5, 53.7))
        val delhi = region(root, "delhi-ncr", DELHI_BBOX)
        val all = listOf(nl, delhi, benelux, part)
        assertEquals(
            listOf(part, benelux, nl).map { RegionChoice(it, exact = true) },
            RoutingRegions.candidates(all, listOf(CENTRAAL, SCHIPHOL)),
        )
        assertEquals(RegionChoice(part, exact = true), RoutingRegions.choose(all, listOf(CENTRAAL, SCHIPHOL)))
        // No exact region: only the closest fit, as before.
        val justOutside = LngLat(4.6853, 52.35)
        assertEquals(listOf(RegionChoice(part, exact = true)), RoutingRegions.candidates(listOf(part), listOf(CENTRAAL, SCHIPHOL)))
        assertEquals(listOf(RegionChoice(part, exact = false)), RoutingRegions.candidates(listOf(part, delhi), listOf(justOutside, SCHIPHOL)))
        assertTrue(RoutingRegions.candidates(all, emptyList()).isEmpty())
    }

    @Test
    fun regionsWithoutRoutingDataAreSkippedAndNamed() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX, routing = false, name = "Amsterdam")
        assertNull(RoutingRegions.covering(listOf(ams), listOf(CENTRAAL, SCHIPHOL)))
        assertTrue(RoutingRegions.missingDataMessage(listOf(ams), listOf(CENTRAAL, SCHIPHOL)).startsWith("Amsterdam has no offline routing data yet"))
        assertTrue(RoutingRegions.missingDataMessage(listOf(ams), listOf(CENTRAAL, UTRECHT)).startsWith("No offline routing data covers this route"))
        assertTrue(RoutingRegions.missingDataMessage(emptyList(), listOf(CENTRAAL)).contains("Private mode"))
    }

    @Test
    fun aRequestCancelledWhileItWaitedNeverReachesTheEngine() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        val router = OfflineRouter(factory)
        try {
            router.route(ams, "stale") { throw kotlinx.coroutines.CancellationException("a newer request") }
            fail("expected the stale request to stop")
        } catch (e: kotlinx.coroutines.CancellationException) {
            // stopped before the engine
        }
        try {
            router.traceAttributes(ams, "stale") { throw kotlinx.coroutines.CancellationException("a newer request") }
            fail("expected the stale trace to stop")
        } catch (e: kotlinx.coroutines.CancellationException) {
            // stopped before the engine
        }
        router.route(ams, "fresh")
        assertEquals(listOf("fresh"), engines.single().requests)
    }

    @Test
    fun anEngineOutOfMemoryIsAnErrorToShowNotACrash() {
        val ams = region(root, "amsterdam", AMSTERDAM_BBOX)
        var calls = 0
        val opened = mutableListOf<FakeEngine>()
        val router = OfflineRouter({ config ->
            object : RouteEngine {
                val inner = FakeEngine(config).also { opened += it }
                override fun route(requestJson: String): String {
                    calls++
                    if (calls == 1) throw OutOfMemoryError("native route")
                    return inner.route(requestJson)
                }

                override fun traceAttributes(requestJson: String): String? = throw OutOfMemoryError("native trace")
                override fun close() = inner.close()
            }
        })
        try {
            router.route(ams, "huge")
            fail("expected an error")
        } catch (e: OfflineRoutingException) {
            assertEquals(OfflineRouter.OUT_OF_MEMORY, e.message)
            assertEquals(OfflineRouter.OUT_OF_MEMORY, RouteErrorText.of(e))
        }
        // The engine was freed; the next request opens a new one.
        assertTrue(opened.single().closed)
        router.route(ams, "small")
        assertEquals(2, router.opened)
        // Lane counts are extra: out of memory there is no lane view, not an error.
        assertNull(router.traceAttributes(ams, "trace"))
    }

    @Test
    fun valhallaErrorsReadAsPlainWords() {
        fun msg(code: Int) = OfflineRoutingException.fromEngine("ValhallaError(code=$code, some text)")
        assertEquals(442, msg(442).code)
        assertTrue(msg(442).message!!.startsWith("No route found"))
        assertTrue(msg(171).message!!.startsWith("No road found near"))
        assertTrue(msg(154).message!!.contains("too long"))
        val other = OfflineRoutingException.fromEngine("ValhallaError(code=999, odd)")
        assertTrue(other.message!!.contains("code=999"))
        assertNull(OfflineRoutingException.fromEngine(null).code)
    }
}
