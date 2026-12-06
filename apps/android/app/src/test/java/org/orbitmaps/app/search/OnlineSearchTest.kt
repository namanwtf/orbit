package org.orbitmaps.app.search

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.orbitmaps.app.OnlineTestServer
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.settings.OnlineAccess
import org.orbitmaps.app.settings.OrbitSettings
import java.io.IOException

class OnlineSearchTest {
    private val fixture = javaClass.getResource("/photon/shenzhen-futian.json")!!.readText()
    private val futian = LngLat(114.0545, 22.5213)

    @Test
    fun requestCarriesTheQueryLanguageLimitAndARoundedMapCentre() {
        val url = Photon.url(OrbitSettings.DEFAULT_SEARCH_URL, "  futian station ", LngLat(114.057_712, 22.532_918))!!
        assertEquals("https", url.scheme)
        assertEquals("photon.komoot.io", url.host)
        assertEquals("/api", url.encodedPath)
        assertEquals("futian station", url.queryParameter("q"))
        assertEquals(Photon.LIMIT.toString(), url.queryParameter("limit"))
        assertEquals("en", url.queryParameter("lang"))
        // The map centre to about 1 km: enough for "near here first", not a position.
        assertEquals("22.53", url.queryParameter("lat"))
        assertEquals("114.06", url.queryParameter("lon"))
        // Photon's documented bias settings: a metro-area focus, little weight on fame far away.
        assertEquals("10", url.queryParameter("zoom"))
        assertEquals("0.1", url.queryParameter("location_bias_scale"))
        assertEquals(setOf("q", "limit", "lang", "lat", "lon", "zoom", "location_bias_scale"), url.queryParameterNames)
    }

    @Test
    fun noBiasWithoutAMapCentreAndNoRequestForANonHttpAddress() {
        val url = Photon.url("https://photon.example.org/api/", "Delhi", null)!!
        assertNull(url.queryParameter("lat"))
        assertNull(url.queryParameter("lon"))
        assertNull(url.queryParameter("zoom"))
        assertNull(url.queryParameter("location_bias_scale"))
        assertEquals("/api/", url.encodedPath)
        assertNull(Photon.url("not a url", "Delhi", null))
        assertNull(Photon.url("", "Delhi", null))
    }

    @Test
    fun parsesPhotonFeaturesIntoLabelledOnlineHits() {
        val hits = Photon.parse(fixture, from = futian)
        assertEquals(listOf("Futian District", "Futian Railway Station", "Fuhua 3rd Road 88", "Huaqiang North"), hits.map { it.name })
        assertTrue(hits.all { it.online })
        val district = hits[0]
        assertEquals("suburb", district.kind)
        assertEquals(114.0545, district.lon, 1e-9)
        assertEquals(22.5213, district.lat, 1e-9)
        assertEquals(0.0, district.distanceM, 0.5)
        assertEquals("Shenzhen, Guangdong Province, China", district.detail)
        val station = hits[1]
        assertEquals("station", station.kind)
        assertEquals("Futian District, Shenzhen, Guangdong Province, China", station.detail)
        assertTrue(station.distanceM in 1_000.0..1_500.0)
        // An address without a name: street and number; OSM's "yes" is no kind, Photon's type is used.
        assertEquals("house", hits[2].kind)
        assertEquals("Shenzhen, China", hits[2].detail)
        assertEquals("Bus stop", Photon.label(hits[3].kind))
        // Ranked in Photon's order.
        assertEquals(hits.map { it.rank }.sorted(), hits.map { it.rank })
    }

    @Test
    fun unreadableAnswersGiveNoHits() {
        assertEquals(emptyList<PlaceHit>(), Photon.parse("""{"type":"FeatureCollection"}""", null))
        assertFalse(Photon.parse(fixture, null).any { it.distanceM.isFinite() })
    }

    @Test
    fun offlineHitsComeFirstAndTheSamePlaceIsNotListedTwice() {
        val offline = listOf(PlaceHit("Futian Railway Station", "station", 114.0579, 22.5331, 10, 100.0))
        val merged = SearchMerge.merge(offline, Photon.parse(fixture, futian))
        assertEquals(offline[0], merged[0])
        assertFalse(merged[0].online)
        assertEquals(listOf("Futian Railway Station", "Futian District", "Fuhua 3rd Road 88", "Huaqiang North"), merged.map { it.name })
        assertEquals(1, merged.count { it.name == "Futian Railway Station" })
        assertTrue(merged.drop(1).all { it.online })
        assertEquals(2, SearchMerge.merge(emptyList(), Photon.parse(fixture, futian), maxOnline = 2).size)
    }

    private val noida = LngLat(77.36, 28.57)

    private fun online(name: String, lon: Double, lat: Double, rank: Int, from: LngLat?) =
        PlaceHit(name, "coworking", lon, lat, rank, from?.let { haversine(it, LngLat(lon, lat)) } ?: Double.POSITIVE_INFINITY, online = true)

    @Test
    fun matchesFarFromTheMapCentreGoLastMarkedFarWithADistance() {
        val hits = listOf(
            online("WeWork Soho", -0.135, 51.513, 0, noida),
            online("WeWork Manhattan", -73.99, 40.74, 1, noida),
            online("Cowork Sector 18", 77.32, 28.57, 2, noida),
            online("WeWork Berlin", 13.40, 52.52, 3, noida),
            online("WeWork Mitte", 13.41, 52.53, 4, noida),
            online("Cowork Gurugram", 77.03, 28.46, 5, noida),
        )
        val arranged = OnlineNearness.arrange(hits, noida)
        // The near ones first, in Photon's order; then at most MAX_FAR far ones, in Photon's order.
        assertEquals(listOf("Cowork Sector 18", "Cowork Gurugram", "WeWork Soho", "WeWork Manhattan", "WeWork Berlin"), arranged.map { it.name })
        assertEquals(listOf(false, false, true, true, true), arranged.map { it.far })
        assertTrue(arranged.all { it.distanceM.isFinite() })
        assertEquals(OnlineNearness.FAR, OnlineNearness.heading(arranged))
    }

    @Test
    fun onlyFarMatchesSayNoMatchesNearYou() {
        val arranged = OnlineNearness.arrange(listOf(online("WeWork Soho", -0.135, 51.513, 0, from = null)), noida)
        assertTrue(arranged.single().far)
        // No position to measure from: the distance is from the map centre, so the row still says how far.
        assertEquals(6_725_000.0, arranged.single().distanceM, 10_000.0)
        assertEquals("No matches nearby online", OnlineNearness.heading(arranged))
    }

    @Test
    fun farMatchesWaitBehindARowUntilAskedFor() {
        // The owner's search: "wework" from Greater Noida, nothing near online, three offices in Mumbai.
        val greaterNoida = LngLat(77.45, 28.60)
        val mumbai = listOf(
            online("WeWork Enam Sambhav", 72.8656, 19.0657, 0, greaterNoida),
            online("WeWork Raheja Platinum", 72.8826, 19.1136, 1, greaterNoida),
            online("WeWork Vijay Diamond", 72.8697, 19.1176, 2, greaterNoida),
        )
        val onlyFar = OnlineNearness.arrange(mumbai, greaterNoida)
        val hidden = OnlineNearness.visible(onlyFar, showFar = false)
        assertTrue(hidden.shown.isEmpty())
        assertEquals(3, hidden.hiddenFar)
        assertTrue(hidden.noneNear)
        assertEquals("Show results farther away (3)", OnlineNearness.revealLabel(hidden.hiddenFar))
        assertEquals("Show 3 results more than 150 km away", OnlineNearness.revealDescription(3))
        assertEquals("Show 1 result more than 150 km away", OnlineNearness.revealDescription(1))
        val shown = OnlineNearness.visible(onlyFar, showFar = true)
        assertEquals(mumbai.map { it.name }, shown.shown.map { it.name })
        assertEquals(0, shown.hiddenFar)
        // Still said first: none of these is near.
        assertTrue(shown.noneNear)
        assertEquals(0, shown.farFrom)

        // Near matches (offline and online) are listed at once; the far ones still wait behind the row.
        val offline = PlaceHit("WeWork Berger Delhi One", "amenity", 77.3136, 28.57413, 24, 13_600.0)
        val nearOnline = online("Cowork Sector 18", 77.32, 28.57, 3, greaterNoida)
        val mixed = listOf(offline) + OnlineNearness.arrange(listOf(nearOnline) + mumbai, greaterNoida)
        val mixedHidden = OnlineNearness.visible(mixed, showFar = false)
        assertEquals(listOf("WeWork Berger Delhi One", "Cowork Sector 18"), mixedHidden.shown.map { it.name })
        assertEquals(3, mixedHidden.hiddenFar)
        assertFalse(mixedHidden.noneNear)
        assertEquals(-1, mixedHidden.farFrom)
        val mixedShown = OnlineNearness.visible(mixed, showFar = true)
        assertEquals(5, mixedShown.shown.size)
        assertEquals(2, mixedShown.farFrom)
        assertTrue(mixedShown.shown.drop(2).all { it.far })
        assertFalse(mixedShown.noneNear)
        assertEquals(OnlineNearness.FAR, OnlineNearness.heading(mixedShown.shown))

        // Nothing far: everything listed, no row, no heading.
        val plain = OnlineNearness.visible(listOf(offline, nearOnline), showFar = false)
        assertEquals(2, plain.shown.size)
        assertEquals(0, plain.hiddenFar)
        assertFalse(plain.noneNear)
    }

    @Test
    fun nearMatchesOrNoBiasPointHaveNoFarHeading() {
        val near = listOf(online("Cowork Sector 18", 77.32, 28.57, 0, noida))
        assertEquals(near, OnlineNearness.arrange(near, noida))
        assertNull(OnlineNearness.heading(near))
        // 140 km out is still near, 166 km (Agra) is far; without a bias point nothing is called far.
        assertFalse(OnlineNearness.arrange(listOf(online("Dehradun road", 77.36, 29.83, 0, noida)), noida).single().far)
        val agra = online("Cowork Agra", 77.98, 27.18, 0, noida)
        assertTrue(OnlineNearness.arrange(listOf(agra), noida).single().far)
        assertEquals(listOf(agra), OnlineNearness.arrange(listOf(agra), null))
        // Offline hits are never far: with one above it the far match is under "Far away".
        val offline = PlaceHit("Sector 18 Metro", "station", 77.32, 28.57, 0, 4_000.0)
        assertEquals(OnlineNearness.FAR, OnlineNearness.heading(listOf(offline) + OnlineNearness.arrange(listOf(agra), noida)))
    }

    @Test
    fun sendsOneRequestWithTheAppUserAgentAndNothingElseOfTheUser() = runBlocking {
        OnlineTestServer(body = fixture).use { server ->
            val ua = OnlineAccess.userAgent("0.1.0-test")
            val hits = OnlineSearch(OkHttpClient(), ua).search("${server.baseUrl}/api", "futian", near = futian, from = futian)
            assertEquals(4, hits.size)
            val r = server.requests.single()
            assertEquals("GET", r.method)
            assertTrue(r.target, r.target.startsWith("/api?q=futian&limit=6&lang=en&lat=22.52&lon=114.0"))
            assertEquals("Orbit/0.1.0-test (+https://github.com/namanwtf/orbit)", r.headers["user-agent"])
            assertNull(r.headers["cookie"])
            assertNull(r.headers["authorization"])
        }
    }

    @Test
    fun aServerErrorIsReportedNotParsed() = runBlocking {
        OnlineTestServer(status = 503, body = "busy").use { server ->
            try {
                OnlineSearch(OkHttpClient(), "Orbit/test").search("${server.baseUrl}/api", "futian", null, null)
                fail("expected an IOException")
            } catch (e: IOException) {
                assertEquals("HTTP 503", e.message)
            }
        }
    }

    @Test
    fun aServerThatNeverAnswersFailsWithinTheTimeLimit() = runBlocking {
        // A slow network: the connection opens but no answer comes. The app's client waits up to 30 s
        // per read; the search gives up as a whole after its own limit and says it could not be reached.
        java.net.ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress()).use { silent ->
            val held = java.util.concurrent.CopyOnWriteArrayList<java.net.Socket>()
            val acceptor = Thread { runCatching { while (true) held += silent.accept() } }.apply { isDaemon = true; start() }
            val slowClient = OkHttpClient.Builder().readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build()
            val started = System.nanoTime()
            try {
                OnlineSearch(slowClient, "Orbit/test", callTimeoutMs = 500).search("http://127.0.0.1:${silent.localPort}/api", "futian", null, null)
                fail("expected an IOException")
            } catch (e: IOException) {
                val ms = (System.nanoTime() - started) / 1_000_000
                assertTrue("gave up after $ms ms", ms < 5_000)
            } finally {
                held.forEach { runCatching { it.close() } }
                acceptor.interrupt()
            }
        }
        assertTrue(OnlineSearch.CALL_TIMEOUT_MS in 5_000L..15_000L)
    }
}
