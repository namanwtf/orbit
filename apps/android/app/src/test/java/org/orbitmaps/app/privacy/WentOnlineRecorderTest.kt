package org.orbitmaps.app.privacy

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.AppHttp
import org.orbitmaps.app.OnlineTestServer
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

class WentOnlineRecorderTest {
    data class Rec(val host: String?, val purpose: OnlinePurpose, val bytes: Long, val ok: Boolean)

    private val recs = CopyOnWriteArrayList<Rec>()
    private val sink = OnlineSink { h, p, b, ok -> recs += Rec(h, p, b, ok) }

    private fun client(source: OnlineSource = OnlineSource.APP) =
        OkHttpClient.Builder().eventListenerFactory(WentOnlineRecorder.factory(source, sink)).build()

    @Test
    fun aRequestIsRecordedWithItsHostOnlyItsBytesAndItsPurposeTag() {
        OnlineTestServer(body = "x".repeat(321)).use { server ->
            val req = Request.Builder().url("${server.baseUrl}/api?q=Baker+Street&lat=51.5&lon=-0.1")
                .tag(OnlinePurpose::class.java, OnlinePurpose.SEARCH).build()
            client().newCall(req).execute().use { it.body.string() }
            assertEquals(listOf(Rec("127.0.0.1", OnlinePurpose.SEARCH, 321, true)), recs)
            assertFalse(recs.toString().contains("Baker"))
        }
    }

    @Test
    fun withoutATagThePurposeComesFromTheSourceAndPath() {
        OnlineTestServer().use { server ->
            client(OnlineSource.MAP).newCall(Request.Builder().url("${server.baseUrl}/fonts/Noto%20Sans/0-255.pbf").build()).execute().close()
            client().newCall(Request.Builder().url("${server.baseUrl}/packs.json").build()).execute().close()
            assertEquals(listOf(OnlinePurpose.MAP_LABELS, OnlinePurpose.REGION_LIST), recs.map { it.purpose })
        }
    }

    @Test
    fun anHttpErrorIsRecordedAsFailed() {
        OnlineTestServer(status = 503, body = "busy").use { server ->
            client().newCall(Request.Builder().url("${server.baseUrl}/route").build()).execute().use { it.body.string() }
            assertEquals(listOf(Rec("127.0.0.1", OnlinePurpose.ROUTE, 4, false)), recs)
        }
    }

    @Test
    fun aConnectionThatFailsIsRecordedAsFailed() {
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        val ok = runCatching { client().newCall(Request.Builder().url("http://127.0.0.1:$port/packs.json").build()).execute().close() }.isSuccess
        assertFalse(ok)
        assertEquals(listOf(Rec("127.0.0.1", OnlinePurpose.REGION_LIST, 0, false)), recs)
    }

    @Test
    fun aRequestAnsweredOnThePhoneIsNotRecorded() {
        // As MapLibre's bundled glyph ranges, or Ferrostar's on-device client that refuses every request.
        val local = client().newBuilder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(ByteArray(10).toResponseBody()).build()
        }.build()
        local.newCall(Request.Builder().url("https://tiles.openfreemap.org/fonts/Noto%20Sans%20Regular/0-255.pbf").build()).execute().close()
        val refusing = client().newBuilder().addInterceptor { throw IOException("Route requests make their own calls") }.build()
        assertFalse(runCatching { refusing.newCall(Request.Builder().url("https://valhalla.example/route").build()).execute() }.isSuccess)
        assertTrue(recs.isEmpty())
    }

    @Test
    fun eachRedirectHopIsRecordedWithItsOwnHost() {
        val call = client().newCall(Request.Builder().url("https://github.com/o/r/releases/download/packs-latest/packs.json").build())
        val r = WentOnlineRecorder(OnlineSource.APP, sink)
        val first = Request.Builder().url("https://github.com/o/r/releases/download/packs-latest/packs.json").build()
        val second = Request.Builder().url("https://release-assets.githubusercontent.com/asset/123?sp=r&rscd=attachment%3Bfilename%3Dpacks.json").build()
        fun response(req: Request, code: Int) = Response.Builder().request(req).protocol(Protocol.HTTP_2).code(code).message("").build()
        r.callStart(call)
        r.dnsStart(call, "github.com")
        r.requestHeadersEnd(call, first)
        r.responseHeadersEnd(call, response(first, 302))
        r.responseBodyEnd(call, 0)
        r.dnsStart(call, "release-assets.githubusercontent.com")
        r.requestHeadersEnd(call, second)
        r.responseHeadersEnd(call, response(second, 200))
        r.responseBodyEnd(call, 2048)
        r.callEnd(call)
        assertEquals(
            listOf(
                Rec("github.com", OnlinePurpose.REGION_LIST, 0, true),
                Rec("release-assets.githubusercontent.com", OnlinePurpose.REGION_LIST, 2048, true),
            ),
            recs,
        )
    }

    @Test
    fun aRedirectToAHostThatCannotBeReachedRecordsThatHostAsFailed() {
        val call = client().newCall(Request.Builder().url("https://github.com/packs.json").build())
        val r = WentOnlineRecorder(OnlineSource.APP, sink)
        val first = call.request()
        r.callStart(call)
        r.requestHeadersEnd(call, first)
        r.responseHeadersEnd(call, Response.Builder().request(first).protocol(Protocol.HTTP_2).code(302).message("").build())
        r.dnsStart(call, "release-assets.githubusercontent.com")
        r.callFailed(call, IOException("Unable to resolve host"))
        assertEquals(
            listOf(
                Rec("github.com", OnlinePurpose.REGION_LIST, 0, true),
                Rec("release-assets.githubusercontent.com", OnlinePurpose.REGION_LIST, 0, false),
            ),
            recs,
        )
    }

    @Test
    fun theAppClientAndItsCopiesCarryTheRecorder() {
        val app = AppHttp.client()
        assertTrue(app.eventListenerFactory.create(app.newCall(Request.Builder().url("https://x.org/").build())) is WentOnlineRecorder)
        val copy = app.newBuilder().build()
        assertTrue(copy.eventListenerFactory.create(copy.newCall(Request.Builder().url("https://x.org/").build())) is WentOnlineRecorder)
    }
}
