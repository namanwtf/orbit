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
        assertEquals(setOf("q", "limit", "lang", "lat", "lon"), url.queryParameterNames)
    }

    @Test
    fun noBiasWithoutAMapCentreAndNoRequestForANonHttpAddress() {
        val url = Photon.url("https://photon.example.org/api/", "Delhi", null)!!
        assertNull(url.queryParameter("lat"))
        assertNull(url.queryParameter("lon"))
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
}
